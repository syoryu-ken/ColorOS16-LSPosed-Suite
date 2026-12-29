package io.github.liquidnav.xposed

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.liquidnav.model.PrefKeys
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed API 102 entry point for LiquidNav (灵动小白条).
 * Scoped strictly to com.android.systemui main process.
 */
class LiquidNavModule : XposedModule() {

    companion object {
        private const val TAG = "LiquidNav"
    }

    private val packageHooked = AtomicBoolean(false)

    @Volatile
    private var engine: LiquidNavEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (param.isSystemServer) {
            detach()
            return
        }
        val proc = param.processName
        if (proc.isNotEmpty() && proc != PrefKeys.TARGET_PACKAGE) {
            detach()
            return
        }
        val msg = "Loaded in $proc: framework=${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        runCatching { Log.i(TAG, msg) }
        runCatching { log(Log.INFO, TAG, msg) }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PrefKeys.TARGET_PACKAGE) return
        if (!param.isFirstPackage) return
        if (!packageHooked.compareAndSet(false, true)) return

        val eng = LiquidNavEngine(this)
        engine = eng
        eng.initRemotePreferences()
        eng.installHooks(param.classLoader)
    }
}
