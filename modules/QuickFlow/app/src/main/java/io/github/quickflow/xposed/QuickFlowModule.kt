package io.github.quickflow.xposed

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Executable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * QuickFlow (灵犀效率) LSPosed API 102 entry point.
 *
 * Scopes:
 *  - `system` (`system_server`): Volume key blind control, Window freedom (FLAG_SECURE + MultiWindow),
 *    Clipboard silence, Zen notification filtering, No-wake on charge, 180° upside-down rotation.
 *  - `com.android.systemui`: Status bar double-tap sleep, horizontal slide brightness with frosted pill HUD,
 *    and customizable status bar long-press shortcut.
 */
class QuickFlowModule : XposedModule() {

    companion object {
        private const val TAG = "QuickFlow"
        private const val PKG_SYSTEMUI = "com.android.systemui"
    }

    private val systemHooksInstalled = AtomicBoolean(false)
    private val systemUiHooksInstalled = AtomicBoolean(false)

    // Keep strong references to active engine components for process lifetime
    private var workerThread: HandlerThread? = null
    private var configHolder: QuickFlowConfigHolder? = null
    private var logger: QuickFlowLogger? = null

    private var volumeHook: VolumeKeyConvenienceHook? = null
    private var windowHook: WindowFreedomHook? = null
    private var clipboardHook: ClipboardFreedomHook? = null
    private var zenHook: ZenConvenienceHook? = null
    private var statusBarHook: StatusBarGestureHook? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer && param.processName != PKG_SYSTEMUI) {
            detach()
            return
        }
        log(
            Log.INFO,
            TAG,
            "QuickFlow loaded in ${param.processName} (systemServer=${param.isSystemServer}, " +
                "framework=${getFrameworkName()} ${getFrameworkVersion()} API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (!systemHooksInstalled.compareAndSet(false, true)) return

        val thread = HandlerThread("QuickFlowWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)

        val logSink = QuickFlowLogger(this, worker, "system_server", canWriteSystemDir = true)
        logger = logSink
        logSink.info("Initializing QuickFlow system_server pillars (API ${getApiVersion()})")

        val cfg = QuickFlowConfigHolder(this, worker, logSink)
        configHolder = cfg
        cfg.initAsync()

        val cl = param.classLoader

        volumeHook = VolumeKeyConvenienceHook(this, cfg, logSink, worker).also {
            it.install(cl)
        }
        windowHook = WindowFreedomHook(this, cfg, logSink).also {
            it.install(cl)
        }
        clipboardHook = ClipboardFreedomHook(this, cfg, logSink).also {
            it.install(cl)
        }
        zenHook = ZenConvenienceHook(this, cfg, logSink).also {
            it.install(cl)
        }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PKG_SYSTEMUI) return
        if (!systemUiHooksInstalled.compareAndSet(false, true)) return

        val thread = HandlerThread("QuickFlowWorker").apply { start() }
        workerThread = thread
        val worker = Handler(thread.looper)

        val logSink = QuickFlowLogger(this, worker, "systemui", canWriteSystemDir = false)
        logger = logSink
        logSink.info("Initializing QuickFlow SystemUI gesture pillar (API ${getApiVersion()})")

        val cfg = QuickFlowConfigHolder(this, worker, logSink)
        configHolder = cfg
        cfg.initAsync()

        statusBarHook = StatusBarGestureHook(this, cfg, logSink, worker).also {
            it.install(param.classLoader)
        }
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
