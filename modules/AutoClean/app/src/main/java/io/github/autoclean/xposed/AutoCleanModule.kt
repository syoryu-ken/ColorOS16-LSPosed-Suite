package io.github.autoclean.xposed

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Executable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AutoClean (通知降噪黑匣子) — LSPosed API 102 entry point.
 *
 * Scopes (`META-INF/xposed/scope.list`):
 *  - `system` (`system_server`): NotificationCleanHook + NotificationHistoryStore (250-entry JSONL blackbox)
 *  - `com.android.systemui`: SystemUiNotificationHook (defense-in-depth guard + VPN status bar icon cleaner)
 */
class AutoCleanModule : XposedModule() {

    companion object {
        private const val TAG = "AutoClean"
        private const val PKG_SYSTEMUI = "com.android.systemui"
    }

    private val systemHooksInstalled = AtomicBoolean(false)
    private val systemUiHooksInstalled = AtomicBoolean(false)

    // Strong references held for the lifetime of the hooked process
    private var workerThread: HandlerThread? = null
    private var logger: AutoCleanLogger? = null
    private var configHolder: AutoCleanConfigHolder? = null
    private var historyStore: NotificationHistoryStore? = null
    private var notificationCleanHook: NotificationCleanHook? = null
    private var systemUiHook: SystemUiNotificationHook? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer && param.processName != PKG_SYSTEMUI) {
            detach()
            return
        }
        log(
            Log.INFO,
            TAG,
            "AutoClean loaded in ${param.processName} (systemServer=${param.isSystemServer}, " +
                "framework=${getFrameworkName()} ${getFrameworkVersion()} API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (!systemHooksInstalled.compareAndSet(false, true)) return

        val thread = HandlerThread("AutoCleanWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)

        val frameworkInfo = "${getFrameworkName()} ${getFrameworkVersion()}"
        val logSink = AutoCleanLogger(this, worker, "system_server", canWriteSystemDir = true)
        logger = logSink
        logSink.info("Initializing AutoClean in system_server ($frameworkInfo, API ${getApiVersion()})")

        val store = NotificationHistoryStore(worker, logSink, getApiVersion(), frameworkInfo)
        historyStore = store

        val cfg = AutoCleanConfigHolder(
            xposed = this,
            worker = worker,
            logger = logSink,
            onClearHistoryCommand = { store.clearHistoryAsync() }
        )
        configHolder = cfg
        cfg.initAsync()

        val hook = NotificationCleanHook(this, cfg, store, logSink, worker)
        notificationCleanHook = hook
        hook.install(param.classLoader)
        store.flushStatusSoon()
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PKG_SYSTEMUI) return
        if (!systemUiHooksInstalled.compareAndSet(false, true)) return

        val thread = HandlerThread("AutoCleanSysUiWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)

        val logSink = AutoCleanLogger(this, worker, "systemui", canWriteSystemDir = false)
        logger = logSink
        logSink.info("Initializing AutoClean companion in com.android.systemui (API ${getApiVersion()})")

        val cfg = AutoCleanConfigHolder(
            xposed = this,
            worker = worker,
            logger = logSink
        )
        configHolder = cfg
        cfg.initAsync()

        val hook = SystemUiNotificationHook(this, cfg, logSink)
        systemUiHook = hook
        hook.install(param.classLoader)
    }

    internal fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ): Boolean {
        return try {
            hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            logger?.info("Hooked: $label")
            true
        } catch (t: Throwable) {
            logger?.warn("Hook skipped for $label", t)
            false
        }
    }
}
