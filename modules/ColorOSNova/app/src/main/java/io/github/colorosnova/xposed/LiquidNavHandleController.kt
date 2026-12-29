package io.github.colorosnova.xposed

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.liquidnav.LiquidNavConfig
import io.github.colorosnova.model.liquidnav.OledBurnInCalculator
import io.github.colorosnova.render.LiquidPillDrawable
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class LiquidNavHandleController(
    view: View,
    initialConfig: LiquidNavConfig
) {

    companion object {
        private const val FRAME_INTERVAL_MS = 33L // ~30 FPS cap to preserve LTPO battery
        private const val IDLE_DIM_CHECK_DELAY_MS = 20_500L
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
        enablePowerSavingPolicies = true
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
    private var audioCallbackRegistered = false
    private var oledTickScheduled = false
    private var attachListenerInstalled = false

    private var originalFixedWidthPx: Int = -1
    private var lastTranslationX: Float = view.translationX
    private var lastTranslationY: Float = view.translationY
    private var lastMotionGlowMs: Long = 0L

    private val audioPlaybackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            val v = viewRef.get() ?: return
            if (!shouldListenAudio(v)) {
                if (drawable.isMusicActive) {
                    drawable.isMusicActive = false
                    v.invalidate()
                }
                return
            }
            val playing = hasActiveMediaPlayback(configs)
            if (drawable.isMusicActive != playing) {
                drawable.isMusicActive = playing
                v.invalidate()
                if (playing || drawable.needsContinuousAnimation(screenInteractive)) {
                    scheduleNextFrame(v)
                } else {
                    scheduleIdleDimCheck()
                }
            }
        }
    }

    private val attachStateListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            screenInteractive = queryPowerInteractive()
            drawable.isPowerSaveMode = queryPowerSaveMode()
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
            } else {
                scheduleIdleDimCheck()
            }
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

    private val idleDimCheckRunnable = Runnable {
        val v = viewRef.get() ?: return@Runnable
        if (!isRenderableActive(v)) return@Runnable
        v.invalidate()
    }

    init {
        drawable.isPowerSaveMode = queryPowerSaveMode()
        val initialIntensity = NovaReflectionUtil.getFloatField(view, DARK_INTENSITY_FIELD_CANDIDATES, -1f)
        if (initialIntensity in 0f..1f) {
            drawable.darkIntensity = initialIntensity
        }
        installAttachListener(view)
        if (view.isAttachedToWindow) {
            syncLayoutWidthIfNeeded(view)
            updateSchedulers()
        }
    }

    fun onAttachedToWindow(view: View) {
        installAttachListener(view)
        screenInteractive = queryPowerInteractive()
        drawable.isPowerSaveMode = queryPowerSaveMode()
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
            viewRef.get()?.let { v ->
                v.invalidate()
                if (isRenderableActive(v) && drawable.needsContinuousAnimation(screenInteractive)) {
                    scheduleNextFrame(v)
                }
                scheduleIdleDimCheck()
            }
        }
    }

    fun onScreenInteractiveChanged(interactive: Boolean) {
        screenInteractive = interactive
        drawable.isPowerSaveMode = queryPowerSaveMode()
        if (!interactive) {
            stopAllSchedulers()
        } else {
            drawable.resetAnimationClock()
            updateSchedulers()
            viewRef.get()?.invalidate()
        }
    }

    fun onPowerSaveModeChanged(powerSave: Boolean) {
        drawable.isPowerSaveMode = powerSave
        updateSchedulers()
        viewRef.get()?.invalidate()
    }

    fun triggerTouchGlow(normalizedX: Float = 0.5f) {
        val v = viewRef.get() ?: return
        drawable.markActive()
        if (!config.enabled || !isRenderableActive(v)) return
        if (config.touchGlowEnabled) {
            drawable.triggerTouchGlow(normalizedX)
        }
        v.invalidate()
        if (drawable.needsContinuousAnimation(screenInteractive)) {
            scheduleNextFrame(v)
        }
        scheduleIdleDimCheck()
    }

    fun onDraw(view: View, canvas: Canvas) {
        installAttachListener(view)

        if (isHiddenInLandscape(view)) {
            stopAllSchedulers()
            return
        }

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
            if (shouldListenAudio(view) && !audioCallbackRegistered) {
                registerAudioCallback()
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

        if (shouldListenAudio(v)) {
            registerAudioCallback()
        } else {
            unregisterAudioCallback()
            if (drawable.isMusicActive) {
                drawable.isMusicActive = false
            }
        }

        if (shouldScheduleOledTick(v)) {
            if (!oledTickScheduled) {
                scheduleOledTick()
            }
            scheduleIdleDimCheck()
        } else {
            mainHandler.removeCallbacks(oledTickRunnable)
            mainHandler.removeCallbacks(idleDimCheckRunnable)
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
        unregisterAudioCallback()
        mainHandler.removeCallbacks(oledTickRunnable)
        mainHandler.removeCallbacks(idleDimCheckRunnable)
        oledTickScheduled = false
    }

    private fun registerAudioCallback() {
        if (audioCallbackRegistered) return
        val am = audioManager ?: return
        runCatching {
            am.registerAudioPlaybackCallback(audioPlaybackCallback, mainHandler)
            audioCallbackRegistered = true
            drawable.isMusicActive = hasActiveMediaPlayback(am.activePlaybackConfigurations)
        }
    }

    private fun unregisterAudioCallback() {
        if (!audioCallbackRegistered) return
        audioCallbackRegistered = false
        runCatching {
            audioManager?.unregisterAudioPlaybackCallback(audioPlaybackCallback)
        }
    }

    private fun hasActiveMediaPlayback(configs: List<AudioPlaybackConfiguration>?): Boolean {
        if (configs.isNullOrEmpty()) return false
        for (cfg in configs) {
            val usage = cfg.audioAttributes.usage
            if (usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME) {
                return true
            }
        }
        return false
    }

    private fun scheduleNextFrame(view: View) {
        if (frameScheduled) return
        frameScheduled = true
        view.postDelayed(frameRunnable, FRAME_INTERVAL_MS)
    }

    private fun scheduleOledTick() {
        if (oledTickScheduled) return
        oledTickScheduled = true
        mainHandler.postDelayed(oledTickRunnable, OledBurnInCalculator.SHIFT_INTERVAL_MS)
    }

    private fun scheduleIdleDimCheck() {
        mainHandler.removeCallbacks(idleDimCheckRunnable)
        val v = viewRef.get() ?: return
        if (shouldScheduleOledTick(v)) {
            mainHandler.postDelayed(idleDimCheckRunnable, IDLE_DIM_CHECK_DELAY_MS)
        }
    }

    private fun isHiddenInLandscape(view: View): Boolean {
        return config.hideInLandscape &&
            view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    private fun isRenderableActive(view: View): Boolean {
        return config.enabled &&
            screenInteractive &&
            !isHiddenInLandscape(view) &&
            view.isAttachedToWindow &&
            view.windowVisibility == View.VISIBLE &&
            view.visibility == View.VISIBLE
    }

    private fun shouldListenAudio(view: View): Boolean {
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

    private fun queryPowerSaveMode(): Boolean {
        return runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
    }
}
