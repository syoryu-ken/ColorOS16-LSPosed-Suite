package io.github.liquidnav.xposed

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import io.github.liquidnav.model.LiquidNavConfig
import io.github.liquidnav.model.OledBurnInCalculator
import io.github.liquidnav.render.LiquidPillDrawable
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Per-NavigationHandle view controller inside SystemUI.
 *
 * Manages:
 * - Shared [LiquidPillDrawable] rendering with live config & darkIntensity synchronization
 * - Battery-safe AudioManager.isMusicActive polling (1.5s interval, strictly ONLY when screen is on
 *   and handle is attached & visible)
 * - Smooth animation loop that immediately halts when idle, music stops, or screen turns off
 * - 3-minute periodic OLED burn-in protection invalidate tick
 * - Safe layout width accommodation when ColorOS gives NavigationHandle a fixed narrow width
 */
internal class HandleController(
    view: View,
    initialConfig: LiquidNavConfig
) {

    companion object {
        private const val AUDIO_POLL_INTERVAL_MS = 1500L
        private const val SWIPE_GLOW_THRESHOLD_PX = 6f
        private const val SWIPE_GLOW_COOLDOWN_MS = 220L
        private val DARK_INTENSITY_FIELD_CANDIDATES = listOf(
            "mDarkIntensity",
            "darkIntensity",
            "mCurrentDarkIntensity",
            "mLastDarkIntensity"
        )
    }

    private val viewRef = WeakReference(view)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density: Float = view.resources.displayMetrics.density.coerceAtLeast(1f)

    private val drawable = LiquidPillDrawable(density).apply {
        showStealthPreviewGuide = false
        config = initialConfig
    }

    private val audioManager: AudioManager? = runCatching {
        view.context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }.getOrNull()

    private val powerManager: PowerManager? = runCatching {
        view.context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }.getOrNull()

    @Volatile
    private var config: LiquidNavConfig = initialConfig.sanitized()

    @Volatile
    private var screenInteractive: Boolean = queryPowerInteractive()

    private var frameScheduled = false
    private var audioPollScheduled = false
    private var oledTickScheduled = false
    private var attachListenerInstalled = false

    private var originalFixedWidthPx: Int = -1
    private var lastTranslationX: Float = view.translationX
    private var lastTranslationY: Float = view.translationY
    private var lastMotionGlowMs: Long = 0L

    private val attachStateListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            screenInteractive = queryPowerInteractive()
            drawable.resetAnimationClock()
            syncLayoutWidthIfNeeded(v)
            updateSchedulers()
            v.invalidate()
        }

        override fun onViewDetachedFromWindow(v: View) {
            stopAllSchedulers()
        }
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            frameScheduled = false
            val v = viewRef.get() ?: return
            if (!isRenderableActive(v)) return
            val keepGoing = drawable.stepAnimation()
            v.invalidate()
            if (keepGoing) {
                scheduleNextFrame(v)
            }
        }
    }

    private val audioPollRunnable = object : Runnable {
        override fun run() {
            audioPollScheduled = false
            val v = viewRef.get() ?: return
            if (!shouldPollAudio(v)) {
                if (drawable.isMusicActive) {
                    drawable.isMusicActive = false
                    v.invalidate()
                }
                return
            }

            val playing = runCatching { audioManager?.isMusicActive == true }.getOrDefault(false)
            if (drawable.isMusicActive != playing) {
                drawable.isMusicActive = playing
                v.invalidate()
                if (playing || drawable.needsContinuousAnimation(screenInteractive)) {
                    scheduleNextFrame(v)
                }
            }
            scheduleAudioPoll()
        }
    }

    private val oledTickRunnable = object : Runnable {
        override fun run() {
            oledTickScheduled = false
            val v = viewRef.get() ?: return
            if (!shouldScheduleOledTick(v)) return
            v.invalidate()
            scheduleOledTick()
        }
    }

    init {
        val initialIntensity = ReflectionUtil.getFloatField(view, DARK_INTENSITY_FIELD_CANDIDATES, -1f)
        if (initialIntensity in 0f..1f) {
            drawable.darkIntensity = initialIntensity
        }
        installAttachListener(view)
        if (view.isAttachedToWindow) {
            syncLayoutWidthIfNeeded(view)
            updateSchedulers()
        }
    }

    fun getView(): View? = viewRef.get()

    fun onAttachedToWindow(view: View) {
        installAttachListener(view)
        screenInteractive = queryPowerInteractive()
        drawable.resetAnimationClock()
        syncLayoutWidthIfNeeded(view)
        updateSchedulers()
        view.invalidate()
    }

    fun applyConfig(newConfig: LiquidNavConfig) {
        val clean = newConfig.sanitized()
        config = clean
        drawable.config = clean
        if (!clean.musicRhythmEnabled || !clean.enabled) {
            drawable.isMusicActive = false
        }
        val v = viewRef.get() ?: return
        mainHandler.post {
            syncLayoutWidthIfNeeded(v)
            updateSchedulers()
            v.invalidate()
        }
    }

    fun setDarkIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        if (abs(drawable.darkIntensity - clamped) > 0.002f) {
            drawable.darkIntensity = clamped
            viewRef.get()?.invalidate()
        }
    }

    fun onScreenInteractiveChanged(interactive: Boolean) {
        screenInteractive = interactive
        if (!interactive) {
            stopAllSchedulers()
        } else {
            drawable.resetAnimationClock()
            updateSchedulers()
            viewRef.get()?.invalidate()
        }
    }

    fun triggerTouchGlow(normalizedX: Float = 0.5f) {
        val v = viewRef.get() ?: return
        if (!config.enabled || !config.touchGlowEnabled || !isRenderableActive(v)) return
        drawable.triggerTouchGlow(normalizedX)
        v.invalidate()
        scheduleNextFrame(v)
    }

    /**
     * Draws the customized pill directly onto SystemUI's NavigationHandle canvas.
     */
    fun onDraw(view: View, canvas: Canvas) {
        installAttachListener(view)

        // Respect landscape auto-hide while keeping gesture handling intact
        if (config.hideInLandscape &&
            view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        ) {
            return
        }

        // Detect QuickSwitch / gesture-swipe translation impulses so Touch Glow illuminates
        // even when Launcher InputMonitor intercepts touches outside NavigationBarView.
        val tx = view.translationX
        val ty = view.translationY
        if (config.touchGlowEnabled &&
            (abs(tx - lastTranslationX) >= SWIPE_GLOW_THRESHOLD_PX ||
                abs(ty - lastTranslationY) >= SWIPE_GLOW_THRESHOLD_PX)
        ) {
            val now = SystemClock.uptimeMillis()
            if (now - lastMotionGlowMs >= SWIPE_GLOW_COOLDOWN_MS) {
                lastMotionGlowMs = now
                val normX = (0.5f + (tx / max(view.width.toFloat(), 1f)) * 2.5f).coerceIn(0.15f, 0.85f)
                drawable.triggerTouchGlow(normX)
            }
        }
        lastTranslationX = tx
        lastTranslationY = ty

        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return

        drawable.setDensity(view.resources.displayMetrics.density)
        drawable.setBounds(0, 0, w, h)
        if (drawable.needsContinuousAnimation(screenInteractive)) {
            drawable.stepAnimation()
        }
        drawable.draw(canvas)

        if (isRenderableActive(view)) {
            if (drawable.needsContinuousAnimation(screenInteractive)) {
                scheduleNextFrame(view)
            }
            if (shouldPollAudio(view) && !audioPollScheduled) {
                scheduleAudioPoll(initialDelayMs = 300L)
            }
            if (shouldScheduleOledTick(view) && !oledTickScheduled) {
                scheduleOledTick()
            }
        }
    }

    private fun installAttachListener(view: View) {
        if (attachListenerInstalled) return
        attachListenerInstalled = true
        runCatching { view.addOnAttachStateChangeListener(attachStateListener) }
    }

    /**
     * Some ColorOS builds size NavigationHandle to a fixed dp width rather than match_parent.
     * When enabled and user selects a wider pill (up to 220dp), safely widen fixed-width LayoutParams
     * (never exceeding parent width) and restore original width when disabled.
     */
    private fun syncLayoutWidthIfNeeded(view: View) {
        runCatching {
            val lp = view.layoutParams ?: return
            val parentWidth = (view.parent as? ViewGroup)?.width ?: 0
            if (!config.enabled) {
                if (originalFixedWidthPx > 0 && lp.width != originalFixedWidthPx) {
                    lp.width = originalFixedWidthPx
                    view.layoutParams = lp
                }
                return
            }
            if (lp.width > 0) {
                if (originalFixedWidthPx <= 0) {
                    originalFixedWidthPx = lp.width
                }
                val desiredWithGlowPx = ((config.widthDp + 36f) * density).roundToInt()
                val targetWidth = if (parentWidth > 0) {
                    min(max(originalFixedWidthPx, desiredWithGlowPx), parentWidth)
                } else {
                    max(originalFixedWidthPx, desiredWithGlowPx)
                }
                if (lp.width != targetWidth) {
                    lp.width = targetWidth
                    view.layoutParams = lp
                }
            }
        }
    }

    private fun updateSchedulers() {
        val v = viewRef.get()
        if (v == null || !isRenderableActive(v)) {
            stopAllSchedulers()
            return
        }

        if (shouldPollAudio(v)) {
            if (!audioPollScheduled) {
                scheduleAudioPoll(initialDelayMs = 250L)
            }
        } else {
            mainHandler.removeCallbacks(audioPollRunnable)
            audioPollScheduled = false
            if (drawable.isMusicActive) {
                drawable.isMusicActive = false
            }
        }

        if (shouldScheduleOledTick(v)) {
            if (!oledTickScheduled) {
                scheduleOledTick()
            }
        } else {
            mainHandler.removeCallbacks(oledTickRunnable)
            oledTickScheduled = false
        }

        if (drawable.needsContinuousAnimation(screenInteractive)) {
            scheduleNextFrame(v)
        } else {
            v.removeCallbacks(frameRunnable)
            frameScheduled = false
        }
    }

    private fun stopAllSchedulers() {
        viewRef.get()?.removeCallbacks(frameRunnable)
        frameScheduled = false
        mainHandler.removeCallbacks(audioPollRunnable)
        audioPollScheduled = false
        mainHandler.removeCallbacks(oledTickRunnable)
        oledTickScheduled = false
    }

    private fun scheduleNextFrame(view: View) {
        if (frameScheduled) return
        frameScheduled = true
        view.postOnAnimation(frameRunnable)
    }

    private fun scheduleAudioPoll(initialDelayMs: Long = AUDIO_POLL_INTERVAL_MS) {
        if (audioPollScheduled) return
        audioPollScheduled = true
        mainHandler.postDelayed(audioPollRunnable, initialDelayMs)
    }

    private fun scheduleOledTick() {
        if (oledTickScheduled) return
        oledTickScheduled = true
        mainHandler.postDelayed(oledTickRunnable, OledBurnInCalculator.SHIFT_INTERVAL_MS)
    }

    private fun isRenderableActive(view: View): Boolean {
        return config.enabled &&
            screenInteractive &&
            view.isAttachedToWindow &&
            view.windowVisibility == View.VISIBLE &&
            view.visibility == View.VISIBLE
    }

    private fun shouldPollAudio(view: View): Boolean {
        return isRenderableActive(view) &&
            config.musicRhythmEnabled &&
            !config.isEffectivelyInvisible() &&
            audioManager != null
    }

    private fun shouldScheduleOledTick(view: View): Boolean {
        return isRenderableActive(view) &&
            config.oledBurnInProtection &&
            !config.isEffectivelyInvisible()
    }

    private fun queryPowerInteractive(): Boolean {
        return runCatching { powerManager?.isInteractive != false }.getOrDefault(true)
    }
}
