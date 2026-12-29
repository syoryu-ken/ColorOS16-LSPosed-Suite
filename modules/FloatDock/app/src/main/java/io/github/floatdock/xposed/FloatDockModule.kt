package io.github.floatdock.xposed

import android.app.Application
import android.content.ComponentCallbacks
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.floatdock.model.FloatDockConfig
import io.github.floatdock.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Executable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed API 102 entry point for FloatDock (单手快捷轮盘).
 *
 * Strictly scoped to the `com.android.systemui` main process (`META-INF/xposed/scope.list`).
 * Uses no-arg `XposedModule()`, `ExceptionMode.PROTECTIVE`, and holds a strong reference to the
 * `RemotePreferences("floatdock_config")` listener.
 */
class FloatDockModule : XposedModule() {

    companion object {
        private const val TAG = "FloatDockModule"
        private const val SYSTEMUI_PKG = PrefKeys.TARGET_PACKAGE
        private const val CLASS_SYSTEMUI_APP = "com.android.systemui.SystemUIApplication"
    }

    private val bootstrapped = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var overlayManager: EdgeOverlayManager? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    // Strong reference is mandatory: LSPosed RemotePreferences stores listeners in a WeakHashMap.
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        runCatching {
            val updated = FloatDockConfig.readFrom(prefs)
            overlayManager?.applyConfig(updated)
        }.onFailure { err ->
            logMsg(Log.WARN, "Failed to sync updated RemotePreferences: ${err.message}")
        }
    }

    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            overlayManager?.onConfigurationChanged()
        }

        override fun onLowMemory() {}
    }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (param.isSystemServer || param.processName != SYSTEMUI_PKG) {
            detach()
            return
        }
        logMsg(
            Log.INFO,
            "Loaded in $SYSTEMUI_PKG: framework=${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        )
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != SYSTEMUI_PKG || !param.isFirstPackage) {
            return
        }

        val cl = param.classLoader
        var hooked = false

        // Primary hook: SystemUIApplication.onCreate / startServicesIfNeeded
        val sysUiAppCls = ReflectionUtil.loadClassOrNull(cl, CLASS_SYSTEMUI_APP)
        if (sysUiAppCls != null) {
            ReflectionUtil.findMethodExact(sysUiAppCls, "onCreate")?.let { m ->
                if (safeHook(m, "SystemUIApplication.onCreate") { chain ->
                        val res = chain.proceed()
                        (chain.thisObject as? Application)?.let { bootstrap(it, "SystemUIApplication.onCreate") }
                        res
                    }
                ) {
                    hooked = true
                }
            }

            for (m in ReflectionUtil.findMethodsByName(sysUiAppCls, "startServicesIfNeeded")) {
                safeHook(m, "SystemUIApplication.startServicesIfNeeded") { chain ->
                    val res = chain.proceed()
                    (chain.thisObject as? Application)?.let {
                        bootstrap(it, "SystemUIApplication.startServicesIfNeeded")
                    }
                    res
                }
            }
        }

        // Resilient fallback hook: android.app.Application.onCreate (covers ColorOS custom subclasses)
        ReflectionUtil.findMethodExact(Application::class.java, "onCreate")?.let { m ->
            safeHook(m, "Application.onCreate") { chain ->
                val res = chain.proceed()
                val app = chain.thisObject as? Application
                if (app != null && app.packageName == SYSTEMUI_PKG) {
                    bootstrap(app, "Application.onCreate")
                }
                res
            }
            hooked = true
        }

        if (!hooked) {
            logMsg(Log.ERROR, "Unable to install any SystemUI bootstrap hook")
        }
    }

    private fun bootstrap(app: Application, source: String) {
        if (!bootstrapped.compareAndSet(false, true)) return

        val appCtx: Context = app.applicationContext ?: app
        logMsg(Log.INFO, "Bootstrapping FloatDock overlay from $source")

        mainHandler.postDelayed({
            runCatching {
                val prefs = getRemotePreferences(PrefKeys.PREF_GROUP)
                remotePrefs = prefs
                prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)

                val initialConfig = FloatDockConfig.readFrom(prefs)
                val executor = SystemActionExecutor(appCtx) { level, msg -> logMsg(level, msg) }
                val manager = EdgeOverlayManager(appCtx, executor) { level, msg -> logMsg(level, msg) }
                overlayManager = manager

                appCtx.registerComponentCallbacks(componentCallbacks)
                manager.start(initialConfig)
            }.onFailure { err ->
                bootstrapped.set(false)
                logMsg(Log.ERROR, "Bootstrap failed: ${err.message}", err)
            }
        }, 650L)
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ): Boolean {
        return try {
            hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            logMsg(Log.INFO, "Installed protective hook: $label")
            true
        } catch (t: Throwable) {
            logMsg(Log.WARN, "Hook skipped for $label: ${t.message}")
            false
        }
    }

    private fun logMsg(priority: Int, msg: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.println(priority, TAG, "$msg\n${Log.getStackTraceString(throwable)}")
            runCatching { log(priority, TAG, msg, throwable) }
        } else {
            Log.println(priority, TAG, msg)
            runCatching { log(priority, TAG, msg) }
        }
    }
}
