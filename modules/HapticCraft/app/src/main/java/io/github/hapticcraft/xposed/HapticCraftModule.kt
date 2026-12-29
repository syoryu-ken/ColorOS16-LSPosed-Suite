package io.github.hapticcraft.xposed

import android.util.Log
import io.github.hapticcraft.model.PrefKeys
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * Official LSPosed API 102 module entry point for HapticCraft (马达手感工坊).
 *
 * Dual-scoped strictly to:
 * - `system` (`system_server`): Global Tactile Curve Engine ([VibratorServiceHook])
 * - `com.android.systemui`: System Event Haptic Signatures ([EventHapticHook])
 */
class HapticCraftModule : XposedModule() {

    companion object {
        private const val TAG = "HapticCraftModule"
    }

    @Volatile
    private var systemConfigStore: RemoteConfigStore? = null

    @Volatile
    private var vibratorHook: VibratorServiceHook? = null

    @Volatile
    private var sysUiConfigStore: RemoteConfigStore? = null

    @Volatile
    private var eventHook: EventHapticHook? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        val isTarget = param.isSystemServer || param.processName == PrefKeys.SCOPE_SYSTEMUI
        if (!isTarget) {
            detach()
            return
        }
        log(
            Log.INFO,
            TAG,
            "Loaded in ${param.processName} (systemServer=${param.isSystemServer}): " +
                "${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val store = RemoteConfigStore(this, "system_server")
        val hook = VibratorServiceHook(this, store)
        systemConfigStore = store
        vibratorHook = hook
        hook.install(param.classLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage || param.packageName != PrefKeys.SCOPE_SYSTEMUI) {
            return
        }
        val store = RemoteConfigStore(this, "systemui")
        val hook = EventHapticHook(this, store)
        sysUiConfigStore = store
        eventHook = hook
        hook.install(param.classLoader)
    }
}
