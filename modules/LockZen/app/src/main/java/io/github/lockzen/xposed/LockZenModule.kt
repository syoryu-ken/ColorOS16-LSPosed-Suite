package io.github.lockzen.xposed

import android.util.Log
import io.github.lockzen.model.PrefKeys
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * LSPosed API 102 entry point for LockZen (禅意锁屏).
 * Strictly scoped to `com.android.systemui` main process.
 */
class LockZenModule : XposedModule() {

    companion object {
        const val LOG_TAG = "LockZen"
    }

    @Volatile
    private var processName: String = ""

    // Keep strong reference to engine (and its RemotePreferences listener) for process lifetime
    @Volatile
    private var engine: LockZenEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        processName = param.processName
        if (param.isSystemServer || param.processName != PrefKeys.SCOPE_SYSTEMUI) {
            detach()
            return
        }
        val msg = "Loaded in ${param.processName}: framework=${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        log(Log.INFO, LOG_TAG, msg)
        Log.i(LOG_TAG, msg)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PrefKeys.SCOPE_SYSTEMUI || !param.isFirstPackage) {
            return
        }
        if (processName.isNotEmpty() && processName != PrefKeys.SCOPE_SYSTEMUI) {
            return
        }
        if (engine != null) {
            return
        }

        val eng = LockZenEngine(this, param.classLoader)
        engine = eng
        eng.installAllHooks()
    }
}
