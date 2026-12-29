package io.github.keyforge.xposed

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.view.KeyEvent
import io.github.keyforge.model.HardwareKeyCodes
import io.github.keyforge.model.KeyActionStateMachine
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable

/**
 * Defensively hooks `PhoneWindowManager.interceptKeyBeforeQueueing` (and ColorOS's
 * `OplusPhoneWindowManager.interceptKeyBeforeQueueing` when present) using LSPosed API 102
 * protective mode, delegating all tap/chord evaluation to [KeyActionStateMachine] and all
 * side effects asynchronously to [KeyActionExecutor] on the dedicated worker thread.
 */
internal class HardwareKeyHook(
    private val xposed: XposedInterface,
    private val configHolder: KeyForgeConfigHolder,
    private val logger: KeyForgeLogger,
    private val worker: Handler
) {
    companion object {
        private const val CLASS_PWM = "com.android.server.policy.PhoneWindowManager"
        private const val CLASS_OPLUS_PWM = "com.android.server.policy.OplusPhoneWindowManager"
    }

    private val stateMachine = KeyActionStateMachine()
    private val stateLock = Any()
    private val executor = KeyActionExecutor(worker, logger)

    // Prevents double-counting if OplusPhoneWindowManager.interceptKeyBeforeQueueing invokes super
    private val reentrantGuard = ThreadLocal.withInitial { false }

    @Volatile
    private var pendingDeferredRunnable: Runnable? = null

    fun install(cl: ClassLoader) {
        val pwmClass = ReflectionUtil.loadClassOrNull(cl, CLASS_PWM)
        if (pwmClass != null) {
            hookContextCapture(pwmClass, "PhoneWindowManager")
            hookInterceptMethod(pwmClass, "PhoneWindowManager")
        } else {
            logger.error("Class not found in system_server: $CLASS_PWM")
        }

        val oplusPwmClass = ReflectionUtil.loadClassOrNull(cl, CLASS_OPLUS_PWM)
        if (oplusPwmClass != null) {
            hookContextCapture(oplusPwmClass, "OplusPhoneWindowManager")
            hookInterceptMethod(oplusPwmClass, "OplusPhoneWindowManager")
        } else {
            logger.info("Optional OEM subclass not present: $CLASS_OPLUS_PWM (using AOSP PhoneWindowManager)")
        }
    }

    private fun hookContextCapture(clazz: Class<*>, label: String) {
        for (methodName in listOf("init", "systemReady")) {
            for (method in ReflectionUtil.findDeclaredMethodsByName(clazz, methodName)) {
                safeHook(method, "$label.$methodName") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val ctx = chain.args.firstOrNull { it is Context } as? Context
                            ?: (ReflectionUtil.getFieldValue(chain.thisObject, "mContext") as? Context)
                        if (ctx != null) {
                            executor.attachContext(ctx)
                        }
                    }
                    res
                }
            }
        }
    }

    private fun hookInterceptMethod(clazz: Class<*>, label: String) {
        val methods = ReflectionUtil.findDeclaredMethodsByName(clazz, "interceptKeyBeforeQueueing")
        for (method in methods) {
            val params = method.parameterTypes
            if (params.size < 2 || params[0] != KeyEvent::class.java) continue
            safeHook(method, "$label.interceptKeyBeforeQueueing") { chain ->
                if (reentrantGuard.get() == true) {
                    return@safeHook chain.proceed()
                }
                val event = chain.getArg(0) as? KeyEvent ?: return@safeHook chain.proceed()

                // Lazily capture PhoneWindowManager.mContext if init/systemReady fired earlier
                runCatching {
                    val ctx = ReflectionUtil.getFieldValue(chain.thisObject, "mContext") as? Context
                    if (ctx != null) {
                        executor.attachContext(ctx)
                    }
                }

                val keyCode = event.keyCode
                if (keyCode != HardwareKeyCodes.KEYCODE_POWER &&
                    keyCode != HardwareKeyCodes.KEYCODE_VOLUME_UP &&
                    keyCode != HardwareKeyCodes.KEYCODE_VOLUME_DOWN
                ) {
                    return@safeHook chain.proceed()
                }

                val config = configHolder.current
                if (!config.enabled) {
                    return@safeHook chain.proceed()
                }

                val isDown = event.action == KeyEvent.ACTION_DOWN
                val isUp = event.action == KeyEvent.ACTION_UP
                if (!isDown && !isUp) {
                    return@safeHook chain.proceed()
                }

                // Capture pre-chord volume level before first volume key adjusts stream volume
                if (isDown && event.repeatCount == 0 &&
                    (keyCode == HardwareKeyCodes.KEYCODE_VOLUME_UP || keyCode == HardwareKeyCodes.KEYCODE_VOLUME_DOWN) &&
                    config.isVolumeChordActive() && config.volumeAntiMistouchEnabled
                ) {
                    executor.capturePreVolumeSnapshot()
                }

                val nowMs = if (event.eventTime > 0L) event.eventTime else SystemClock.uptimeMillis()
                val decision = synchronized(stateLock) {
                    stateMachine.onKeyEvent(
                        keyCode = keyCode,
                        isDown = isDown,
                        repeatCount = event.repeatCount,
                        nowMs = nowMs,
                        config = config
                    )
                }

                if (decision.cancelDeferredTimeout) {
                    cancelDeferredTimeout()
                }
                if (decision.deferTimeoutMs > 0L) {
                    scheduleDeferredTimeout(decision.deferTimeoutMs)
                }
                decision.trigger?.let { trigger ->
                    worker.post { executor.execute(trigger, configHolder.current) }
                }

                if (decision.consume) {
                    // Return 0 (neither ACTION_PASS_TO_USER nor ACTION_WAKE_UP)
                    return@safeHook 0
                }

                reentrantGuard.set(true)
                try {
                    chain.proceed()
                } finally {
                    reentrantGuard.set(false)
                }
            }
        }
    }

    private fun cancelDeferredTimeout() {
        val old = pendingDeferredRunnable
        if (old != null) {
            worker.removeCallbacks(old)
            pendingDeferredRunnable = null
        }
    }

    private fun scheduleDeferredTimeout(delayMs: Long) {
        cancelDeferredTimeout()
        val task = Runnable {
            pendingDeferredRunnable = null
            val cfg = configHolder.current
            val trigger = synchronized(stateLock) {
                stateMachine.onTimeoutTick(SystemClock.uptimeMillis(), cfg)
            }
            if (trigger != null) {
                executor.execute(trigger, cfg)
            }
        }
        pendingDeferredRunnable = task
        worker.postDelayed(task, delayMs + 8L)
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ) {
        try {
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            logger.recordHookInstalled(label)
        } catch (t: Throwable) {
            logger.warn("Hook skipped for $label", t)
        }
    }
}
