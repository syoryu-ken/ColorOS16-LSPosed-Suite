package io.github.quickflow.xposed

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.quickflow.model.StatusBarGestureRecognizer
import io.github.quickflow.model.StatusBarLongPressAction
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Pillar 2 (com.android.systemui): Status Bar One-Handed Gestures.
 *
 * Defensively hooks PhoneStatusBarView / OplusPhoneStatusBarView `onTouchEvent(MotionEvent)` and
 * `onAttachedToWindow()`, plus `PhoneStatusBarViewController.onTouch(MotionEvent)` when present.
 *
 * Features:
 *  - Double-tap status bar -> smooth screen lock (`PowerManager.goToSleep`)
 *  - Horizontal slide along status bar -> silky brightness adjustment with live frosted percentage
 *    pill HUD (`☀️ 68%`) right below the status bar + subtle haptic ticks at 0% / 50% / 100%
 *  - Long-press status bar -> user-selected shortcut (Torch / Toggle Ringer / Lock Screen / Off)
 */
internal class StatusBarGestureHook(
    private val module: QuickFlowModule,
    private val configHolder: QuickFlowConfigHolder,
    private val logger: QuickFlowLogger,
    private val worker: Handler
) {
    companion object {
        private val STATUS_BAR_VIEW_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.PhoneStatusBarView",
            "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
            "com.android.systemui.statusbar.phone.OplusPhoneStatusBarView"
        )
        private val STATUS_BAR_CONTROLLER_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.PhoneStatusBarViewController",
            "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarViewController"
        )
        private const val HUD_AUTO_HIDE_MS = 1150L
    }

    private val recognizer = StatusBarGestureRecognizer()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val torchCallbackRegistered = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var statusBarHeightPx: Int = 96

    @Volatile
    private var statusBarWidthPx: Float = 1080f

    @Volatile
    private var torchEnabledState: Boolean = false

    @Volatile
    private var backCameraId: String? = null

    @Volatile
    private var maxSystemBrightness: Int = 255

    @Volatile
    private var pendingTempBrightness: Float = -1f
    private val tempBrightnessDispatchScheduled = AtomicBoolean(false)

    private val dmGetBrightnessMethod: java.lang.reflect.Method? by lazy {
        ReflectionUtil.findMethodExact(
            DisplayManager::class.java,
            "getBrightness",
            Int::class.javaPrimitiveType!!
        )
    }
    private val dmSetTempBrightness2Method: java.lang.reflect.Method? by lazy {
        ReflectionUtil.findMethodExact(
            DisplayManager::class.java,
            "setTemporaryBrightness",
            Int::class.javaPrimitiveType!!,
            Float::class.javaPrimitiveType!!
        )
    }
    private val dmSetTempBrightness1Method: java.lang.reflect.Method? by lazy {
        ReflectionUtil.findMethodExact(
            DisplayManager::class.java,
            "setTemporaryBrightness",
            Float::class.javaPrimitiveType!!
        )
    }
    private val dmSetBrightness2Method: java.lang.reflect.Method? by lazy {
        ReflectionUtil.findMethodExact(
            DisplayManager::class.java,
            "setBrightness",
            Int::class.javaPrimitiveType!!,
            Float::class.javaPrimitiveType!!
        )
    }

    private var lastProcessedEventKey: Long = Long.MIN_VALUE
    private var lastProcessedConsumeResult: Boolean = false
    private var pendingLongPressTask: Runnable? = null

    // Frosted Pill HUD views (created and mutated strictly on MainLooper)
    private var hudContainer: LinearLayout? = null
    private var hudLabelView: TextView? = null
    private var hudProgressTrack: FrameLayout? = null
    private var hudProgressFill: View? = null
    private var hudAttached = false
    private val hudHideRunnable = Runnable { hideHudAnimated() }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (backCameraId == null || backCameraId == cameraId) {
                torchEnabledState = enabled
            }
        }
    }

    fun install(cl: ClassLoader) {
        var hookedCount = 0

        for (className in STATUS_BAR_VIEW_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = className.substringAfterLast('.')

            // Hook onAttachedToWindow to capture Context and dimensions for the frosted HUD pill
            for (m in ReflectionUtil.findMethodsByName(cls, "onAttachedToWindow", declaredOnly = true)) {
                if (m.parameterTypes.isEmpty()) {
                    module.safeHook(m, "$shortName.onAttachedToWindow") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            captureStatusBarView(view)
                        }
                        res
                    }
                }
            }

            // Hook onTouchEvent(MotionEvent)
            for (m in ReflectionUtil.findMethodsByName(cls, "onTouchEvent", declaredOnly = true)) {
                if (m.returnType == Boolean::class.javaPrimitiveType &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == MotionEvent::class.java
                ) {
                    val ok = module.safeHook(m, "$shortName.onTouchEvent") { chain ->
                        val view = chain.thisObject as? View
                        val event = chain.getArg(0) as? MotionEvent
                        if (view == null || event == null) {
                            return@safeHook chain.proceed()
                        }
                        captureStatusBarView(view)
                        val consume = handleTouchEvent(view.context, view.width.toFloat(), event)
                        if (consume) {
                            java.lang.Boolean.TRUE
                        } else {
                            chain.proceed()
                        }
                    }
                    if (ok) hookedCount++
                }
            }
        }

        // Defensively hook PhoneStatusBarViewController.onTouch(MotionEvent) for ColorOS/Android 14-16
        for (className in STATUS_BAR_CONTROLLER_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = className.substringAfterLast('.')
            for (m in ReflectionUtil.findMethodsByName(cls, "onTouch", declaredOnly = true)) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == MotionEvent::class.java) {
                    val ok = module.safeHook(m, "$shortName.onTouch") { chain ->
                        val event = chain.getArg(0) as? MotionEvent ?: return@safeHook chain.proceed()
                        val view = ReflectionUtil.getFieldValue(chain.thisObject, "mView") as? View
                        if (view != null) {
                            captureStatusBarView(view)
                        }
                        val ctx = view?.context ?: appContext
                        val width = view?.width?.toFloat()?.takeIf { it > 10f } ?: statusBarWidthPx
                        if (ctx != null) {
                            handleTouchEvent(ctx, width, event)
                        }
                        chain.proceed()
                    }
                    if (ok) hookedCount++
                }
            }
        }

        logger.info("StatusBarGestureHook installed ($hookedCount touch hooks active)")
    }

    private fun captureStatusBarView(view: View) {
        val ctx = view.context ?: return
        if (appContext == null) {
            appContext = ctx.applicationContext ?: ctx
            maxSystemBrightness = detectMaxSystemBrightness(ctx)
            worker.post { ensureTorchCallback(ctx) }
        }
        if (view.width > 100) {
            statusBarWidthPx = view.width.toFloat()
        }
        if (view.height > 20) {
            statusBarHeightPx = view.height
        }
    }

    /**
     * Returns true if this hook fully consumed the event (e.g., active horizontal brightness slide),
     * false to let SystemUI handle it normally (e.g., notification shade pull-down).
     */
    private fun handleTouchEvent(ctx: Context, viewWidthPx: Float, event: MotionEvent): Boolean {
        val settings = configHolder.settings
        if (!settings.masterEnabled) return false

        // Deduplicate when both subclass and superclass / controller see the exact same MotionEvent
        val eventKey = (event.eventTime shl 8) xor (event.actionMasked.toLong() and 0xFFL) xor
            (event.rawX.toBits().toLong() shl 20)
        if (eventKey == lastProcessedEventKey) {
            return lastProcessedConsumeResult
        }
        lastProcessedEventKey = eventKey

        val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        val width = if (viewWidthPx > 50f) viewWidthPx else ctx.resources.displayMetrics.widthPixels.toFloat()

        val gestureEvent = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val curBri = readCurrentBrightness01(ctx)
                recognizer.onTouchDown(
                    xPx = event.rawX,
                    yPx = event.rawY,
                    eventTimeMs = event.eventTime,
                    currentBrightness01 = curBri,
                    settings = settings
                )
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) {
                    cancelLongPressTimer()
                    recognizer.onTouchCancel()
                } else {
                    recognizer.onTouchMove(
                        xPx = event.rawX,
                        yPx = event.rawY,
                        barWidthPx = width,
                        density = density,
                        settings = settings
                    )
                }
            }
            MotionEvent.ACTION_UP -> {
                cancelLongPressTimer()
                recognizer.onTouchUp(
                    xPx = event.rawX,
                    yPx = event.rawY,
                    eventTimeMs = event.eventTime,
                    barWidthPx = width,
                    density = density,
                    settings = settings
                )
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelLongPressTimer()
                recognizer.onTouchCancel()
            }
            else -> StatusBarGestureRecognizer.Event.None
        }

        val consume = when (gestureEvent) {
            is StatusBarGestureRecognizer.Event.ScheduleLongPress -> {
                scheduleLongPressTimer(ctx, gestureEvent.token, gestureEvent.delayMs)
                recognizer.isSlidingBrightness()
            }
            is StatusBarGestureRecognizer.Event.CancelLongPress -> {
                cancelLongPressTimer()
                recognizer.isSlidingBrightness()
            }
            is StatusBarGestureRecognizer.Event.DoubleTapSleep -> {
                cancelLongPressTimer()
                logger.info("StatusBar double-tap -> locking screen")
                vibrateLight(ctx, 18L)
                worker.post { lockScreen(ctx) }
                true
            }
            is StatusBarGestureRecognizer.Event.BrightnessUpdate -> {
                cancelLongPressTimer()
                applyTemporaryBrightness(ctx, gestureEvent.brightness01)
                showBrightnessHud(ctx, gestureEvent.percent)
                if (gestureEvent.hapticMilestone != null) {
                    vibrateLight(ctx, 16L)
                }
                true
            }
            is StatusBarGestureRecognizer.Event.BrightnessCommit -> {
                applyFinalBrightness(ctx, gestureEvent.brightness01)
                showBrightnessHud(ctx, gestureEvent.percent)
                scheduleHudHide()
                true
            }
            is StatusBarGestureRecognizer.Event.LongPressTriggered -> {
                executeLongPressAction(ctx, gestureEvent.action)
                true
            }
            is StatusBarGestureRecognizer.Event.None -> recognizer.isSlidingBrightness()
        }

        lastProcessedConsumeResult = consume
        return consume
    }

    private fun scheduleLongPressTimer(ctx: Context, token: Long, delayMs: Long) {
        cancelLongPressTimer()
        val task = Runnable {
            val ev = recognizer.onLongPressTimeout(token, configHolder.settings)
            if (ev is StatusBarGestureRecognizer.Event.LongPressTriggered) {
                executeLongPressAction(ctx, ev.action)
            }
        }
        pendingLongPressTask = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelLongPressTimer() {
        pendingLongPressTask?.let { mainHandler.removeCallbacks(it) }
        pendingLongPressTask = null
    }

    private fun executeLongPressAction(ctx: Context, action: StatusBarLongPressAction) {
        when (action) {
            StatusBarLongPressAction.NONE -> Unit
            StatusBarLongPressAction.LOCK_SCREEN -> {
                vibrateLight(ctx, 22L)
                logger.info("StatusBar long-press -> lock screen")
                worker.post { lockScreen(ctx) }
            }
            StatusBarLongPressAction.TORCH -> {
                vibrateLight(ctx, 26L)
                worker.post {
                    val newState = toggleRearTorch(ctx)
                    if (newState != null) {
                        val text = if (newState) "🔦 手电筒已开启" else "🔦 手电筒已关闭"
                        mainHandler.post {
                            showStatusPillHud(ctx, text)
                            scheduleHudHide()
                        }
                    }
                }
            }
            StatusBarLongPressAction.TOGGLE_RINGER -> {
                vibrateLight(ctx, 22L)
                worker.post {
                    val label = toggleRingerMode(ctx)
                    if (label != null) {
                        mainHandler.post {
                            showStatusPillHud(ctx, label)
                            scheduleHudHide()
                        }
                    }
                }
            }
        }
    }

    private fun lockScreen(ctx: Context) {
        val pm = runCatching { ctx.getSystemService(PowerManager::class.java) }.getOrNull() ?: return
        val ident = Binder.clearCallingIdentity()
        try {
            val now = SystemClock.uptimeMillis()
            val m1 = ReflectionUtil.findMethodExact(PowerManager::class.java, "goToSleep", Long::class.javaPrimitiveType!!)
            if (m1 != null) {
                m1.invoke(pm, now)
                return
            }
            val m3 = ReflectionUtil.findMethodExact(
                PowerManager::class.java,
                "goToSleep",
                Long::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            )
            if (m3 != null) {
                // GO_TO_SLEEP_REASON_POWER_BUTTON = 4
                m3.invoke(pm, now, 4, 0)
            }
        } catch (t: Throwable) {
            logger.warn("PowerManager.goToSleep failed", t)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun readCurrentBrightness01(ctx: Context): Float {
        // Prefer DisplayManager.getBrightness(DEFAULT_DISPLAY) on Android 12-16 (float 0..1)
        runCatching {
            val dm = ctx.getSystemService(DisplayManager::class.java)
            if (dm != null) {
                val v = dmGetBrightnessMethod?.invoke(dm, Display.DEFAULT_DISPLAY) as? Float
                if (v != null && v.isFinite() && v in 0f..1f) {
                    return v.coerceIn(StatusBarGestureRecognizer.MIN_BRIGHTNESS_FLOAT, 1f)
                }
            }
        }

        // Fallback to Settings.System.SCREEN_BRIGHTNESS normalized against panel maximum
        return runCatching {
            val raw = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val maxVal = maxSystemBrightness.coerceAtLeast(255)
            (raw.toFloat() / maxVal.toFloat()).coerceIn(StatusBarGestureRecognizer.MIN_BRIGHTNESS_FLOAT, 1f)
        }.getOrDefault(0.5f)
    }

    private fun applyTemporaryBrightness(ctx: Context, brightness01: Float) {
        val clamped = brightness01.coerceIn(StatusBarGestureRecognizer.MIN_BRIGHTNESS_FLOAT, 1f)
        pendingTempBrightness = clamped
        if (!tempBrightnessDispatchScheduled.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext ?: ctx
        worker.post {
            tempBrightnessDispatchScheduled.set(false)
            val value = pendingTempBrightness
            if (value < 0f) return@post
            applyTemporaryBrightnessOnWorker(appCtx, value)
        }
    }

    private fun applyTemporaryBrightnessOnWorker(ctx: Context, clamped: Float) {
        val ident = Binder.clearCallingIdentity()
        try {
            val dm = runCatching { ctx.getSystemService(DisplayManager::class.java) }.getOrNull()
            if (dm != null) {
                val applied = runCatching {
                    val m2 = dmSetTempBrightness2Method
                    if (m2 != null) {
                        m2.invoke(dm, Display.DEFAULT_DISPLAY, clamped)
                        true
                    } else {
                        val m1 = dmSetTempBrightness1Method
                        if (m1 != null) {
                            m1.invoke(dm, clamped)
                            true
                        } else {
                            false
                        }
                    }
                }.getOrDefault(false)
                if (applied) return
            }

            // Fallback: direct Settings.System write
            writeSettingsBrightness(ctx, clamped)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun applyFinalBrightness(ctx: Context, brightness01: Float) {
        val clamped = brightness01.coerceIn(StatusBarGestureRecognizer.MIN_BRIGHTNESS_FLOAT, 1f)
        // Supersede any coalesced temporary brightness update
        pendingTempBrightness = -1f
        val appCtx = ctx.applicationContext ?: ctx
        worker.post {
            val ident = Binder.clearCallingIdentity()
            try {
                val dm = runCatching { appCtx.getSystemService(DisplayManager::class.java) }.getOrNull()
                var committedViaDm = false
                if (dm != null) {
                    committedViaDm = runCatching {
                        val setBri = dmSetBrightness2Method
                        if (setBri != null) {
                            setBri.invoke(dm, Display.DEFAULT_DISPLAY, clamped)
                            true
                        } else {
                            false
                        }
                    }.getOrDefault(false)
                }
                if (!committedViaDm) {
                    writeSettingsBrightness(appCtx, clamped)
                }
            } catch (t: Throwable) {
                logger.warn("Commit brightness failed", t)
            } finally {
                Binder.restoreCallingIdentity(ident)
            }
        }
    }

    private fun writeSettingsBrightness(ctx: Context, brightness01: Float) {
        runCatching {
            val maxVal = maxSystemBrightness.coerceAtLeast(255)
            val intVal = (brightness01 * maxVal).roundToInt().coerceIn(1, maxVal)
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, intVal)
        }
    }

    private fun detectMaxSystemBrightness(ctx: Context): Int {
        return runCatching {
            val res = ctx.resources
            val id = res.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
            if (id != 0) {
                val v = res.getInteger(id)
                if (v >= 255) return@runCatching v
            }
            255
        }.getOrDefault(255)
    }

    private fun toggleRearTorch(ctx: Context): Boolean? {
        ensureTorchCallback(ctx)
        val cm = runCatching { ctx.getSystemService(CameraManager::class.java) }.getOrNull() ?: return null
        val camId = resolveBackCameraId(cm) ?: return null
        val targetOn = !torchEnabledState
        val ident = Binder.clearCallingIdentity()
        return try {
            cm.setTorchMode(camId, targetOn)
            torchEnabledState = targetOn
            logger.info("StatusBar long-press toggled torch -> ${if (targetOn) "ON" else "OFF"}")
            targetOn
        } catch (t: Throwable) {
            logger.warn("StatusBar torch toggle failed", t)
            null
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun toggleRingerMode(ctx: Context): String? {
        val am = runCatching { ctx.getSystemService(AudioManager::class.java) }.getOrNull() ?: return null
        val ident = Binder.clearCallingIdentity()
        return try {
            val cur = am.ringerMode
            if (cur == AudioManager.RINGER_MODE_NORMAL) {
                try {
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                    "🔇 已切换静音"
                } catch (_: SecurityException) {
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    "📳 已切换震动"
                }
            } else {
                am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                "🔔 已恢复响铃"
            }
        } catch (t: Throwable) {
            logger.warn("StatusBar toggle ringer failed", t)
            null
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun ensureTorchCallback(ctx: Context) {
        if (!torchCallbackRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = ctx.getSystemService(CameraManager::class.java) ?: return
            resolveBackCameraId(cm)
            cm.registerTorchCallback(torchCallback, worker)
        }.onFailure {
            torchCallbackRegistered.set(false)
        }
    }

    private fun resolveBackCameraId(cm: CameraManager): String? {
        backCameraId?.let { return it }
        return runCatching {
            var fallback: String? = null
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) continue
                if (fallback == null) fallback = id
                if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                    backCameraId = id
                    return@runCatching id
                }
            }
            backCameraId = fallback
            fallback
        }.getOrNull()
    }

    private fun vibrateLight(ctx: Context, durationMs: Long) {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            vib.vibrate(VibrationEffect.createOneShot(durationMs, 150))
        }
    }

    // --- Sleek Frosted Brightness / Status Pill HUD ---

    private fun ensureHudView(ctx: Context): Boolean {
        if (hudContainer != null && hudAttached) return true
        val wm = runCatching { ctx.getSystemService(WindowManager::class.java) }.getOrNull() ?: return false
        val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Float): Int = (v * density).roundToInt()

        val root = hudContainer ?: LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(9f), dp(16f), dp(9f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24f).toFloat()
                setColor(Color.parseColor("#D9141923"))
                setStroke(dp(1f), Color.parseColor("#38FFFFFF"))
            }
            elevation = dp(8f).toFloat()

            val label = TextView(ctx).apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                text = "☀️ 50%"
            }
            hudLabelView = label
            addView(label)

            val track = FrameLayout(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(4f).toFloat()
                    setColor(Color.parseColor("#38FFFFFF"))
                }
            }
            val fill = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(4f).toFloat()
                    setColor(Color.parseColor("#66C2FF"))
                }
            }
            track.addView(fill, FrameLayout.LayoutParams(dp(44f), FrameLayout.LayoutParams.MATCH_PARENT))
            hudProgressTrack = track
            hudProgressFill = fill

            val trackLp = LinearLayout.LayoutParams(dp(88f), dp(6f)).apply {
                marginStart = dp(10f)
            }
            addView(track, trackLp)
            alpha = 0f
            hudContainer = this
        }

        if (!hudAttached) {
            val yOffset = statusBarHeightPx + dp(10f)
            val candidateTypes = intArrayOf(
                2041, // WindowManager.LayoutParams.TYPE_STATUS_BAR_ADDITIONAL (privileged in SystemUI, tokenless)
                2020, // WindowManager.LayoutParams.TYPE_VOLUME_OVERLAY (privileged in SystemUI)
                2017, // WindowManager.LayoutParams.TYPE_STATUS_BAR_SUB_PANEL
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            )
            for (winType in candidateTypes) {
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    winType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = yOffset
                    title = "QuickFlowHudPill"
                }
                val added = runCatching {
                    wm.addView(root, lp)
                    true
                }.getOrDefault(false)
                if (added) {
                    hudAttached = true
                    break
                }
            }
        }
        return hudAttached
    }

    private fun showBrightnessHud(ctx: Context, percent: Int) {
        mainHandler.removeCallbacks(hudHideRunnable)
        if (!ensureHudView(ctx)) return
        val container = hudContainer ?: return
        val label = hudLabelView ?: return
        val track = hudProgressTrack ?: return
        val fill = hudProgressFill ?: return

        label.text = "☀️ ${percent}%"
        track.visibility = View.VISIBLE
        val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        val totalPx = (88f * density).roundToInt()
        val fillPx = ((totalPx * percent) / 100f).roundToInt().coerceIn((4f * density).roundToInt(), totalPx)
        val flp = fill.layoutParams
        if (flp != null && flp.width != fillPx) {
            flp.width = fillPx
            fill.layoutParams = flp
        }

        container.visibility = View.VISIBLE
        container.animate().cancel()
        if (container.alpha < 0.99f) {
            container.animate().alpha(1f).setDuration(110L).start()
        }
    }

    private fun showStatusPillHud(ctx: Context, text: String) {
        mainHandler.removeCallbacks(hudHideRunnable)
        if (!ensureHudView(ctx)) return
        val container = hudContainer ?: return
        val label = hudLabelView ?: return
        val track = hudProgressTrack

        label.text = text
        track?.visibility = View.GONE
        container.visibility = View.VISIBLE
        container.animate().cancel()
        container.animate().alpha(1f).setDuration(110L).start()
    }

    private fun scheduleHudHide() {
        mainHandler.removeCallbacks(hudHideRunnable)
        mainHandler.postDelayed(hudHideRunnable, HUD_AUTO_HIDE_MS)
    }

    private fun hideHudAnimated() {
        val container = hudContainer ?: return
        container.animate().cancel()
        container.animate()
            .alpha(0f)
            .setDuration(240L)
            .withEndAction {
                container.visibility = View.GONE
            }
            .start()
    }
}
