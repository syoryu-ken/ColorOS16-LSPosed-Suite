package io.github.quickflow.xposed

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import io.github.quickflow.model.VolumeKeyStateMachine
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pillar 1 (system_server): Screen-off Volume Key Blind Control.
 *
 * Defensively hooks PhoneWindowManager.interceptKeyBeforeQueueing(KeyEvent, int)
 * and ColorOS subclass overrides (OplusPhoneWindowManager / OppoPhoneWindowManager if present).
 *
 * - Screen OFF + Music Active: Long-press Vol+/Vol- skips to Next/Previous track (swappable) with crisp haptic buzz
 *   without changing media volume; short press still adjusts volume cleanly.
 * - Screen OFF + No Music Active: Optional long-press toggles rear camera flashlight via CameraManager.setTorchMode
 *   with live TorchCallback state tracking and double-pulse vibration feedback.
 */
internal class VolumeKeyConvenienceHook(
    private val module: QuickFlowModule,
    private val configHolder: QuickFlowConfigHolder,
    private val logger: QuickFlowLogger,
    private val worker: Handler
) {
    companion object {
        private const val CLASS_PWM = "com.android.server.policy.PhoneWindowManager"
        private val COLOROS_PWM_SUBCLASSES = listOf(
            "com.android.server.policy.OplusPhoneWindowManager",
            "com.android.server.policy.OppoPhoneWindowManager"
        )
        // WindowManagerPolicy.FLAG_INTERACTIVE = 0x20000000
        private const val FLAG_INTERACTIVE = 0x20000000
    }

    private val stateMachine = VolumeKeyStateMachine()
    private val inIntercept = ThreadLocal.withInitial { false }

    @Volatile
    private var systemContext: Context? = null

    @Volatile
    private var torchEnabledState: Boolean = false

    @Volatile
    private var backCameraId: String? = null

    private val torchCallbackRegistered = AtomicBoolean(false)

    // Keep strong reference to TorchCallback
    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (backCameraId == null || backCameraId == cameraId) {
                torchEnabledState = enabled
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (backCameraId == cameraId) {
                torchEnabledState = false
            }
        }
    }

    @Volatile
    private var pendingTimerRunnable: Runnable? = null

    fun install(cl: ClassLoader) {
        var hookedAny = false

        val pwmCls = ReflectionUtil.loadClassOrNull(cl, CLASS_PWM)
        if (pwmCls != null) {
            hookedAny = hookInterceptOnClass(pwmCls, "PhoneWindowManager", declaredOnly = true) || hookedAny
            // Also passively capture Context during PhoneWindowManager.init if available
            for (m in ReflectionUtil.findMethodsByName(pwmCls, "init", declaredOnly = true)) {
                module.safeHook(m, "PhoneWindowManager.init") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val ctx = chain.args.firstOrNull { it is Context } as? Context
                            ?: (ReflectionUtil.getFieldValue(chain.thisObject, "mContext") as? Context)
                        if (ctx != null) captureContext(ctx)
                    }
                    res
                }
            }
        } else {
            logger.warn("Class not found: $CLASS_PWM")
        }

        // Defensively hook ColorOS PhoneWindowManager subclasses if they override interceptKeyBeforeQueueing
        for (subName in COLOROS_PWM_SUBCLASSES) {
            val subCls = ReflectionUtil.loadClassOrNull(cl, subName) ?: continue
            val shortName = subName.substringAfterLast('.')
            hookedAny = hookInterceptOnClass(subCls, shortName, declaredOnly = true) || hookedAny
        }

        if (!hookedAny) {
            logger.warn("No interceptKeyBeforeQueueing hook was installed for VolumeKeyConvenienceHook")
        }
    }

    private fun hookInterceptOnClass(clazz: Class<*>, label: String, declaredOnly: Boolean): Boolean {
        val methods = ReflectionUtil.findMethodsByName(clazz, "interceptKeyBeforeQueueing", declaredOnly)
            .filter { m ->
                m.returnType == Int::class.javaPrimitiveType &&
                    m.parameterTypes.size == 2 &&
                    m.parameterTypes[0] == KeyEvent::class.java &&
                    m.parameterTypes[1] == Int::class.javaPrimitiveType
            }

        var count = 0
        for (method in methods) {
            val ok = module.safeHook(method, "$label.interceptKeyBeforeQueueing") { chain ->
                if (inIntercept.get() == true) {
                    return@safeHook chain.proceed()
                }
                inIntercept.set(true)
                try {
                    val event = chain.getArg(0) as? KeyEvent ?: return@safeHook chain.proceed()
                    val policyFlags = (chain.getArg(1) as? Int) ?: 0

                    val key = when (event.keyCode) {
                        KeyEvent.KEYCODE_VOLUME_UP -> VolumeKeyStateMachine.VolumeKey.UP
                        KeyEvent.KEYCODE_VOLUME_DOWN -> VolumeKeyStateMachine.VolumeKey.DOWN
                        else -> return@safeHook chain.proceed()
                    }

                    val settings = configHolder.settings
                    if (!settings.masterEnabled || (!settings.volMusicSkipEnabled && !settings.volTorchEnabled)) {
                        return@safeHook chain.proceed()
                    }

                    // Use policyFlags directly on the input thread to avoid blocking on PowerManagerService lock
                    val screenOff = (policyFlags and FLAG_INTERACTIVE) == 0
                    if (!screenOff) {
                        cancelPendingTimer()
                        stateMachine.reset()
                        return@safeHook chain.proceed()
                    }

                    val ctx = resolveContext(chain.thisObject)
                    val callActive = isCallActive(ctx)
                    val musicActive = if (callActive) false else isMusicActive(ctx)

                    val action = when (event.action) {
                        KeyEvent.ACTION_DOWN -> stateMachine.onKeyDown(
                            key = key,
                            repeatCount = event.repeatCount,
                            isScreenOff = true,
                            isMusicActive = musicActive,
                            settings = settings,
                            isCallActive = callActive
                        )
                        KeyEvent.ACTION_UP -> {
                            cancelPendingTimer()
                            stateMachine.onKeyUp(
                                key = key,
                                isScreenOff = true,
                                settings = settings
                            )
                        }
                        else -> VolumeKeyStateMachine.Action.PassthroughSystem
                    }

                    when (action) {
                        is VolumeKeyStateMachine.Action.PassthroughSystem -> chain.proceed()
                        is VolumeKeyStateMachine.Action.ConsumeSilent -> 0
                        is VolumeKeyStateMachine.Action.ScheduleLongPress -> {
                            scheduleLongPressTimer(action.token, action.delayMs, ctx)
                            0
                        }
                        is VolumeKeyStateMachine.Action.ShortPressAdjustVolume -> {
                            worker.post { adjustVolumeShortPress(ctx, action.key) }
                            0
                        }
                        is VolumeKeyStateMachine.Action.TriggerMediaSkip -> {
                            worker.post { dispatchMediaSkip(ctx, action.nextTrack, action.haptic) }
                            0
                        }
                        is VolumeKeyStateMachine.Action.TriggerTorchToggle -> {
                            worker.post { toggleRearTorch(ctx, action.haptic) }
                            0
                        }
                    }
                } finally {
                    inIntercept.set(false)
                }
            }
            if (ok) count++
        }
        return count > 0
    }

    private fun scheduleLongPressTimer(token: Long, delayMs: Long, ctx: Context?) {
        cancelPendingTimer()
        val task = Runnable {
            val currentSettings = configHolder.settings
            val screenOff = isScreenOffFromPowerManager(ctx)
            val callActive = isCallActive(ctx)
            val musicActive = if (callActive) false else isMusicActive(ctx)
            val action = stateMachine.onLongPressTimeout(
                token = token,
                isScreenOff = screenOff,
                isMusicActive = musicActive,
                settings = currentSettings,
                isCallActive = callActive
            )
            when (action) {
                is VolumeKeyStateMachine.Action.TriggerMediaSkip ->
                    dispatchMediaSkip(ctx, action.nextTrack, action.haptic)
                is VolumeKeyStateMachine.Action.TriggerTorchToggle ->
                    toggleRearTorch(ctx, action.haptic)
                is VolumeKeyStateMachine.Action.ShortPressAdjustVolume ->
                    adjustVolumeShortPress(ctx, action.key)
                else -> Unit
            }
        }
        pendingTimerRunnable = task
        worker.postDelayed(task, delayMs)
    }

    private fun cancelPendingTimer() {
        pendingTimerRunnable?.let { worker.removeCallbacks(it) }
        pendingTimerRunnable = null
    }

    private fun captureContext(ctx: Context) {
        if (systemContext == null) {
            systemContext = ctx
            worker.post { ensureTorchCallback(ctx) }
        }
    }

    private fun resolveContext(pwmInstance: Any?): Context? {
        systemContext?.let { return it }
        val ctx = ReflectionUtil.getFieldValue(pwmInstance, "mContext") as? Context
        if (ctx != null) {
            captureContext(ctx)
        }
        return ctx
    }

    private fun isScreenOffFromPowerManager(ctx: Context?): Boolean {
        val pm = runCatching { ctx?.getSystemService(PowerManager::class.java) }.getOrNull() ?: return true
        return runCatching { !pm.isInteractive }.getOrDefault(false)
    }

    private fun isCallActive(ctx: Context?): Boolean {
        val am = runCatching { ctx?.getSystemService(AudioManager::class.java) }.getOrNull() ?: return false
        return runCatching {
            val mode = am.mode
            mode == AudioManager.MODE_RINGTONE ||
                mode == AudioManager.MODE_IN_CALL ||
                mode == AudioManager.MODE_IN_COMMUNICATION
        }.getOrDefault(false)
    }

    private fun isMusicActive(ctx: Context?): Boolean {
        val am = runCatching { ctx?.getSystemService(AudioManager::class.java) }.getOrNull() ?: return false
        return runCatching { am.isMusicActive }.getOrDefault(false)
    }

    private fun adjustVolumeShortPress(ctx: Context?, key: VolumeKeyStateMachine.VolumeKey) {
        val am = runCatching { ctx?.getSystemService(AudioManager::class.java) }.getOrNull() ?: return
        val dir = if (key == VolumeKeyStateMachine.VolumeKey.UP) {
            AudioManager.ADJUST_RAISE
        } else {
            AudioManager.ADJUST_LOWER
        }
        val ident = Binder.clearCallingIdentity()
        try {
            am.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, 0)
        } catch (t: Throwable) {
            logger.warn("Short-press volume adjust failed", t)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun dispatchMediaSkip(ctx: Context?, nextTrack: Boolean, haptic: Boolean) {
        val am = runCatching { ctx?.getSystemService(AudioManager::class.java) }.getOrNull() ?: return
        val mediaKey = if (nextTrack) KeyEvent.KEYCODE_MEDIA_NEXT else KeyEvent.KEYCODE_MEDIA_PREVIOUS
        val ident = Binder.clearCallingIdentity()
        try {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, mediaKey, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now + 15L, KeyEvent.ACTION_UP, mediaKey, 0))
            if (haptic) {
                vibrateSingle(ctx)
            }
            logger.info("Screen-off volume long-press dispatched ${if (nextTrack) "MEDIA_NEXT" else "MEDIA_PREVIOUS"}")
        } catch (t: Throwable) {
            logger.warn("Media skip dispatch failed", t)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun toggleRearTorch(ctx: Context?, haptic: Boolean) {
        if (ctx == null) return
        ensureTorchCallback(ctx)
        val cm = runCatching { ctx.getSystemService(CameraManager::class.java) }.getOrNull() ?: return
        val camId = resolveBackCameraId(cm) ?: run {
            logger.warn("No rear flash camera found for torch toggle")
            return
        }
        val targetOn = !torchEnabledState
        val ident = Binder.clearCallingIdentity()
        try {
            cm.setTorchMode(camId, targetOn)
            torchEnabledState = targetOn
            if (haptic) {
                vibrateDoublePulse(ctx)
            }
            logger.info("Screen-off volume long-press toggled torch -> ${if (targetOn) "ON" else "OFF"} (cam=$camId)")
        } catch (t: Throwable) {
            logger.warn("Torch toggle failed (cam=$camId)", t)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun ensureTorchCallback(ctx: Context) {
        if (!torchCallbackRegistered.compareAndSet(false, true)) return
        val ident = Binder.clearCallingIdentity()
        try {
            val cm = ctx.getSystemService(CameraManager::class.java) ?: return
            resolveBackCameraId(cm)
            cm.registerTorchCallback(torchCallback, worker)
        } catch (t: Throwable) {
            torchCallbackRegistered.set(false)
            logger.warn("TorchCallback registration deferred", t)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun resolveBackCameraId(cm: CameraManager): String? {
        backCameraId?.let { return it }
        return runCatching {
            var fallbackWithFlash: String? = null
            for (id in cm.cameraIdList) {
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                if (fallbackWithFlash == null) fallbackWithFlash = id
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    backCameraId = id
                    return@runCatching id
                }
            }
            backCameraId = fallbackWithFlash
            fallbackWithFlash
        }.getOrNull()
    }

    private fun resolveVibrator(ctx: Context?): Vibrator? {
        if (ctx == null) return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }

    private fun vibrateSingle(ctx: Context?) {
        val vib = resolveVibrator(ctx) ?: return
        runCatching {
            val effect = VibrationEffect.createOneShot(28L, 190)
            vibrateEffect(vib, effect)
        }
    }

    private fun vibrateDoublePulse(ctx: Context?) {
        val vib = resolveVibrator(ctx) ?: return
        runCatching {
            val effect = VibrationEffect.createWaveform(
                longArrayOf(0L, 22L, 55L, 28L),
                intArrayOf(0, 185, 0, 225),
                -1
            )
            vibrateEffect(vib, effect)
        }
    }

    private fun vibrateEffect(vib: Vibrator, effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val attrs = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK)
                .build()
            vib.vibrate(effect, attrs)
        } else {
            vib.vibrate(effect)
        }
    }
}
