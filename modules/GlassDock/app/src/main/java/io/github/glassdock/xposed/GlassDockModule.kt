package io.github.glassdock.xposed

import io.github.glassdock.model.PrefKeys
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed API 102 entry point for GlassDock (毛玻璃美学).
 *
 * Scoped to:
 * - com.android.launcher (ColorOS 16 OplusLauncher)
 * - com.android.systemui (ColorOS 16 SystemUI)
 */
class GlassDockModule : XposedModule() {

    private val launcherInstalled = AtomicBoolean(false)
    private val systemUiInstalled = AtomicBoolean(false)

    // Strong references retain RemoteConfigStore & hook engines for the lifetime of the hooked process.
    @Volatile
    private var configStore: RemoteConfigStore? = null

    @Volatile
    private var launcherEngine: LauncherHookEngine? = null

    @Volatile
    private var systemUiEngine: SystemUiHookEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        GlassLog.attach(this)
        GlassLog.i(
            "GlassDock loaded in process=${param.processName} " +
                "(framework=${getFrameworkName()} ${getFrameworkVersion()}, API ${getApiVersion()})"
        )
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage) return

        when (param.packageName) {
            PrefKeys.SCOPE_LAUNCHER -> {
                if (!launcherInstalled.compareAndSet(false, true)) return
                val store = RemoteConfigStore(this, "Launcher").also { it.attach() }
                configStore = store
                val engine = LauncherHookEngine(this, param.classLoader, store)
                launcherEngine = engine
                engine.install()
            }
            PrefKeys.SCOPE_SYSTEMUI -> {
                if (!systemUiInstalled.compareAndSet(false, true)) return
                val store = RemoteConfigStore(this, "SystemUI").also { it.attach() }
                configStore = store
                val engine = SystemUiHookEngine(this, param.classLoader, store)
                systemUiEngine = engine
                engine.install()
            }
            else -> {
                GlassLog.d("Ignoring out-of-scope package: ${param.packageName}")
            }
        }
    }
}
