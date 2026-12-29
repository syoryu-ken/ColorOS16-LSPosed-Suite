package io.github.keyforge.xposed

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import io.github.keyforge.model.PrefKeys
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * KeyForge (物理按键大师) LSPosed API 102 entry point.
 *
 * Scopes (`META-INF/xposed/scope.list`):
 *  - `system`: `PhoneWindowManager` / `OplusPhoneWindowManager` hardware key multi-tap & chord engine.
 *  - `com.android.systemui`: Lightweight floating HUD capsule confirmation overlay.
 */
class KeyForgeModule : XposedModule() {

    companion object {
        private const val TAG = "KeyForgeModule"
    }

    private val systemHooksInstalled = AtomicBoolean(false)
    private val systemUiHooksInstalled = AtomicBoolean(false)

    // Strong references for process lifetime
    private var workerThread: HandlerThread? = null
    private var configHolder: KeyForgeConfigHolder? = null
    private var logger: KeyForgeLogger? = null
    private var hardwareKeyHook: HardwareKeyHook? = null
    private var systemUiFeedbackHook: SystemUiFeedbackHook? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer && param.processName != PrefKeys.SCOPE_SYSTEMUI) {
            detach()
            return
        }
        log(
            Log.INFO,
            TAG,
            "KeyForge loaded in ${param.processName} " +
                "(systemServer=${param.isSystemServer}, framework=${getFrameworkName()} ${getFrameworkVersion()} API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (!systemHooksInstalled.compareAndSet(false, true)) return

        val thread = HandlerThread("KeyForgeWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)

        val logSink = KeyForgeLogger(this, worker, "system_server", canWriteSystemDir = true)
        logger = logSink
        logSink.info("Starting KeyForge system_server engine (API ${getApiVersion()})")

        val cfg = KeyForgeConfigHolder(this, worker, logSink)
        configHolder = cfg
        cfg.initAsync()

        hardwareKeyHook = HardwareKeyHook(this, cfg, logSink, worker).also {
            it.install(param.classLoader)
        }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PrefKeys.SCOPE_SYSTEMUI) return
        if (!systemUiHooksInstalled.compareAndSet(false, true)) return

        val thread = HandlerThread("KeyForgeSystemUiWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)

        val logSink = KeyForgeLogger(this, worker, PrefKeys.SCOPE_SYSTEMUI, canWriteSystemDir = false)
        logger = logSink
        logSink.info("Starting KeyForge SystemUI companion (API ${getApiVersion()})")

        val cfg = KeyForgeConfigHolder(this, worker, logSink)
        configHolder = cfg
        cfg.initAsync()

        systemUiFeedbackHook = SystemUiFeedbackHook(this, cfg, logSink).also {
            it.install(param.classLoader)
        }
    }
}
