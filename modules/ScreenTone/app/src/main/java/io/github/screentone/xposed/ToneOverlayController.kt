package io.github.screentone.xposed

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import io.github.libxposed.api.XposedInterface
import io.github.screentone.model.ConfigPrefCodec
import io.github.screentone.model.DisplayStateResolver
import io.github.screentone.model.EffectiveDisplayState
import io.github.screentone.model.NightScheduleEvaluator
import io.github.screentone.model.PolicyStore
import io.github.screentone.model.PrefKeys
import io.github.screentone.model.ScreenToneConfig
import io.github.screentone.model.ToneFilterMath
import io.github.screentone.model.TonePreset
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-friendly non-touchable full-screen translucent tint & Extra Dim overlay running inside
 * com.android.systemui.
 *
 * Anti-blackout safety:
 *  - Every rendered ARGB color passes through ToneFilterMath.clampOverlayArgbSafety() capping alpha <= 191/255 (75%).
 *  - WindowManager View is removed when inactive (alpha == 0) so GPU composition stays at 0 overhead.
 */
internal class ToneOverlayController(private val xposed: XposedInterface) {

    companion object {
        private const val TAG = "ToneOverlay"

        // Hidden WindowManager.LayoutParams constants on Android 9-16
        private const val TYPE_SECURE_SYSTEM_OVERLAY = 2015
        private const val TYPE_STATUS_BAR_SUB_PANEL = 2017
        private const val TYPE_SYSTEM_OVERLAY = 2006
        private const val TYPE_APPLICATION_OVERLAY = 2038

        private const val PRIVATE_FLAG_NO_MOVE_ANIMATION = 0x00000040
        private const val PRIVATE_FLAG_TRUSTED_OVERLAY = 0x20000000

        private const val ANIM_DURATION_TRANSITION_MS = 220L
        private const val ANIM_DURATION_SLIDER_MS = 45L
        private const val SCHEDULE_TICK_INTERVAL_MS = 60_000L
    }

    private val attached = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var windowManager: WindowManager? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    // Strong reference is mandatory: LSPosed RemotePreferences holds listeners in a WeakHashMap.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        mainHandler.post {
            if (currentConfig.debugLog) {
                xposed.log(Log.DEBUG, TAG, "RemotePreferences changed: key=$key")
            }
            reloadConfigAndApply(animated = key == PrefKeys.MASTER_ENABLED || key == PrefKeys.ACTIVE_PRESET)
        }
    }

    private var currentConfig: ScreenToneConfig = ScreenToneConfig()
    private var currentForegroundPkg: String? = null
    private var currentDisplayedArgb: Int = 0
    private var targetArgb: Int = 0
    private var overlayView: View? = null
    private var overlayAdded: Boolean = false
    private var activeAnimator: ValueAnimator? = null
    private var lastAppliedState: EffectiveDisplayState? = null

    private val scheduleTickRunnable = object : Runnable {
        override fun run() {
            evaluateAndApply(animated = true, reason = "schedule_tick")
            mainHandler.postDelayed(this, SCHEDULE_TICK_INTERVAL_MS)
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                PrefKeys.ACTION_FOREGROUND_APP -> {
                    val pkg = intent.getStringExtra(PrefKeys.EXTRA_PACKAGE)
                    if (!PolicyStore.isTransientOverlayPackage(pkg) && pkg != currentForegroundPkg) {
                        currentForegroundPkg = pkg
                        if (currentConfig.debugLog) {
                            xposed.log(Log.INFO, TAG, "Foreground app -> $pkg")
                        }
                        evaluateAndApply(animated = true, reason = "fg:$pkg")
                    }
                }

                PrefKeys.ACTION_REFRESH_CONFIG -> {
                    // Reload authoritative RemotePreferences first, with optional fast-path fallback
                    val loaded = readRemoteConfigOrNull()
                    if (loaded != null) {
                        currentConfig = loaded
                    } else if (intent.hasExtra(PrefKeys.EXTRA_MASTER_ENABLED)) {
                        currentConfig = currentConfig.copy(
                            masterEnabled = intent.getBooleanExtra(
                                PrefKeys.EXTRA_MASTER_ENABLED,
                                currentConfig.masterEnabled
                            ),
                            activePreset = TonePreset.fromKey(
                                intent.getStringExtra(PrefKeys.EXTRA_PRESET)
                                    ?: currentConfig.activePreset.key
                            ),
                            dimIntensity = intent.getIntExtra(
                                PrefKeys.EXTRA_DIM_INTENSITY,
                                currentConfig.dimIntensity
                            ),
                            warmthIntensity = intent.getIntExtra(
                                PrefKeys.EXTRA_WARMTH_INTENSITY,
                                currentConfig.warmthIntensity
                            )
                        ).sanitized()
                    }
                    evaluateAndApply(animated = true, reason = "refresh_broadcast")
                }

                Intent.ACTION_TIME_TICK,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_SCREEN_ON,
                Intent.ACTION_USER_PRESENT -> {
                    evaluateAndApply(animated = true, reason = action)
                }

                Intent.ACTION_CONFIGURATION_CHANGED -> {
                    reapplyLayoutIfAttached()
                }
            }
        }
    }

    fun attachIfNeeded(context: Context) {
        if (!attached.compareAndSet(false, true)) return
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        windowManager = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager

        xposed.log(Log.INFO, TAG, "ToneOverlayController attaching in com.android.systemui")

        mainHandler.post {
            initRemotePreferences()
            registerBroadcasts(appCtx)
            reloadConfigAndApply(animated = false)
            mainHandler.removeCallbacks(scheduleTickRunnable)
            mainHandler.postDelayed(scheduleTickRunnable, SCHEDULE_TICK_INTERVAL_MS)
        }
    }

    private fun initRemotePreferences() {
        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            currentConfig = ConfigPrefCodec.read(prefs)
            xposed.log(
                Log.INFO,
                TAG,
                "RemotePreferences bound: master=${currentConfig.masterEnabled}, " +
                    "preset=${currentConfig.activePreset.key}, dim=${currentConfig.dimIntensity}%, " +
                    "warmth=${currentConfig.warmthIntensity}%, night=${currentConfig.nightScheduleEnabled}"
            )
        } catch (t: Throwable) {
            xposed.log(Log.ERROR, TAG, "Failed to open RemotePreferences(${PrefKeys.PREF_GROUP})", t)
        }
    }

    private fun readRemoteConfigOrNull(): ScreenToneConfig? {
        val prefs = remotePrefs ?: run {
            return try {
                val p = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
                remotePrefs = p
                p.registerOnSharedPreferenceChangeListener(prefListener)
                ConfigPrefCodec.read(p)
            } catch (_: Throwable) {
                null
            }
        }
        return runCatching { ConfigPrefCodec.read(prefs) }.getOrNull()
    }

    private fun registerBroadcasts(context: Context) {
        val filter = IntentFilter().apply {
            addAction(PrefKeys.ACTION_FOREGROUND_APP)
            addAction(PrefKeys.ACTION_REFRESH_CONFIG)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(systemReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(systemReceiver, filter)
            }
            xposed.log(Log.INFO, TAG, "SystemUI BroadcastReceiver registered")
        } catch (t: Throwable) {
            xposed.log(Log.WARN, TAG, "Failed to register BroadcastReceiver: ${t.message}")
        }
    }

    private fun reloadConfigAndApply(animated: Boolean) {
        readRemoteConfigOrNull()?.let { currentConfig = it }
        evaluateAndApply(animated = animated, reason = "pref_update")
    }

    private fun evaluateAndApply(animated: Boolean, reason: String) {
        val nowMinute = currentMinuteOfDay()
        val resolved = DisplayStateResolver.resolve(
            config = currentConfig,
            currentMinuteOfDay = nowMinute,
            foregroundPackage = currentForegroundPkg
        )

        // Defense-in-depth 75% max safety cap
        val safeTargetArgb = if (resolved.overlayActive) {
            ToneFilterMath.clampOverlayArgbSafety(resolved.overlayArgb)
        } else {
            0
        }

        val stateChanged = lastAppliedState?.source != resolved.source ||
            lastAppliedState?.foregroundPackage != resolved.foregroundPackage ||
            targetArgb != safeTargetArgb

        lastAppliedState = resolved
        if (!stateChanged && (safeTargetArgb == 0) == !overlayAdded) {
            return
        }

        if (currentConfig.debugLog) {
            val alphaPct = (Color.alpha(safeTargetArgb) * 100) / 255
            xposed.log(
                Log.INFO,
                TAG,
                "Apply [$reason] -> source=${resolved.source}, fg=${resolved.foregroundPackage}, " +
                    "active=${resolved.overlayActive}, argb=#${Integer.toHexString(safeTargetArgb)}, alpha=${alphaPct}%"
            )
        }

        animateOverlayTo(safeTargetArgb, animated)
    }

    private fun animateOverlayTo(newTargetArgb: Int, longTransition: Boolean) {
        val clampedTarget = ToneFilterMath.clampOverlayArgbSafety(newTargetArgb)
        targetArgb = clampedTarget

        activeAnimator?.cancel()
        activeAnimator = null

        if (clampedTarget != 0) {
            ensureOverlayAdded()
        }

        if (!overlayAdded) {
            currentDisplayedArgb = 0
            return
        }

        val startArgb = currentDisplayedArgb
        if (startArgb == clampedTarget) {
            if (clampedTarget == 0) removeOverlaySafely()
            return
        }

        val duration = if (longTransition) ANIM_DURATION_TRANSITION_MS else ANIM_DURATION_SLIDER_MS
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val frac = anim.animatedValue as Float
                val blended = ToneFilterMath.lerpArgb(startArgb, clampedTarget, frac)
                applyArgbDirect(blended)
                if (frac >= 1f && clampedTarget == 0) {
                    removeOverlaySafely()
                }
            }
        }
        activeAnimator = animator
        animator.start()
    }

    private fun applyArgbDirect(rawArgb: Int) {
        // Hard anti-blackout safety cap at render boundary (never > 75% alpha)
        val safeArgb = ToneFilterMath.clampOverlayArgbSafety(rawArgb)
        currentDisplayedArgb = safeArgb
        overlayView?.setBackgroundColor(safeArgb)
    }

    private fun ensureOverlayAdded() {
        if (overlayAdded && overlayView != null) return
        val ctx = appContext ?: return
        val wm = windowManager ?: (ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.also {
            windowManager = it
        } ?: return

        val view = overlayView ?: View(ctx).apply {
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setBackgroundColor(0)
        }.also { overlayView = it }

        val candidateTypes = intArrayOf(
            TYPE_SECURE_SYSTEM_OVERLAY,
            TYPE_STATUS_BAR_SUB_PANEL,
            TYPE_SYSTEM_OVERLAY,
            TYPE_APPLICATION_OVERLAY
        )

        for (type in candidateTypes) {
            val lp = buildOverlayLayoutParams(type)
            try {
                wm.addView(view, lp)
                overlayAdded = true
                xposed.log(Log.INFO, TAG, "Attached full-screen ScreenTone overlay (windowType=$type)")
                return
            } catch (t: Throwable) {
                xposed.log(Log.WARN, TAG, "addView failed for type=$type: ${t.message}")
            }
        }
        xposed.log(Log.ERROR, TAG, "Unable to attach ScreenTone overlay with any WindowManager type")
    }

    private fun removeOverlaySafely() {
        if (!overlayAdded) return
        val wm = windowManager
        val view = overlayView
        if (wm != null && view != null) {
            try {
                wm.removeViewImmediate(view)
            } catch (_: Throwable) {
                runCatching { wm.removeView(view) }
            }
        }
        overlayAdded = false
        currentDisplayedArgb = 0
    }

    private fun reapplyLayoutIfAttached() {
        if (!overlayAdded) return
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val lp = view.layoutParams as? WindowManager.LayoutParams ?: return
        runCatching { wm.updateViewLayout(view, lp) }
    }

    private fun buildOverlayLayoutParams(windowType: Int): WindowManager.LayoutParams {
        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            title = "ScreenToneOverlay"
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }

        // Mark as trusted SystemUI overlay so Android 12-16 InputDispatcher never blocks touches underneath
        val currentPrivate = ReflectionUtil.getIntField(lp, "privateFlags", 0)
        ReflectionUtil.setIntField(
            lp,
            "privateFlags",
            currentPrivate or PRIVATE_FLAG_TRUSTED_OVERLAY or PRIVATE_FLAG_NO_MOVE_ANIMATION
        )

        return lp
    }

    private fun currentMinuteOfDay(): Int {
        val cal = Calendar.getInstance()
        return NightScheduleEvaluator.toMinuteOfDay(
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }
}
