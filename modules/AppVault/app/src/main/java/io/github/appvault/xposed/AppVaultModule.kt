package io.github.appvault.xposed

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * LSPosed API 102 entry point for **AppVault (应用瞬启与隐私沙盒)**.
 *
 * Scoped strictly to `system` and `com.android.systemui` (`META-INF/xposed/scope.list`).
 * Uses no-arg `XposedModule()` constructor, `ExceptionMode.PROTECTIVE` on all hooks,
 * and strong-referenced listeners on `RemotePreferences("appvault_config")`.
 */
class AppVaultModule : XposedModule() {

    companion object {
        private const val TAG = "AppVaultModule"
        private const val PKG_SYSTEMUI = "com.android.systemui"
    }

    // Hold strong references for the lifetime of the hooked process so RemotePreferences listeners stay alive.
    @Volatile
    private var configStore: RemoteConfigStore? = null

    @Volatile
    private var recentsHook: RecentsPrivacyHook? = null

    @Volatile
    private var keepAwakeHook: PerAppKeepAwakeHook? = null

    @Volatile
    private var refreshRateHook: RefreshRateHook? = null

    @Volatile
    private var systemUiBlurHook: SystemUiRecentsBlurHook? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        val isTarget = param.isSystemServer || param.processName == PKG_SYSTEMUI
        if (!isTarget) {
            detach()
            return
        }
        log(
            Log.INFO,
            TAG,
            "AppVault loaded in ${param.processName}: framework=${getFrameworkName()} " +
                "${getFrameworkVersion()} (API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val cl = param.classLoader
        val store = RemoteConfigStore(this, "system_server").also {
            it.init()
            configStore = it
        }

        val recents = RecentsPrivacyHook(this, store).also { recentsHook = it }
        val keepAwake = PerAppKeepAwakeHook(this, store).also { keepAwakeHook = it }
        val refreshRate = RefreshRateHook(this, store).also { refreshRateHook = it }

        val recentsCount = recents.install(cl)
        val keepAwakeCount = keepAwake.install(cl)
        val refreshCount = refreshRate.install(cl)

        store.logInfo(
            "system_server hooks ready: total=${store.installedHookCount()} " +
                "(recents=$recentsCount, keepAwake=$keepAwakeCount, refreshRate=$refreshCount) " +
                "[${store.installedHookSummary()}]"
        )
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PKG_SYSTEMUI || !param.isFirstPackage) return

        val store = RemoteConfigStore(this, PKG_SYSTEMUI).also {
            it.init()
            configStore = it
        }
        val blurHook = SystemUiRecentsBlurHook(this, store).also { systemUiBlurHook = it }
        val installed = blurHook.install(param.classLoader)

        store.logInfo(
            "com.android.systemui hooks ready: installed=$installed [${store.installedHookSummary()}]"
        )
    }
}
