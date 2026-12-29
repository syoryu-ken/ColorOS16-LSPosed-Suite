package io.github.snapboost.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.snapboost.model.PrefKeys
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Modern LSPosed API 102 entry point declared in `META-INF/xposed/java_init.list`.
 * Dual-scope module targeting:
 * - `system` (system_server): Share Sheet Blacklist & Favorite Pinning
 * - `com.android.systemui`: Instant Screenshot Auto-Copy, Shutter Silence, Haptic Tick & Auto-Clean
 */
class SnapBoostModule : XposedModule() {

    private lateinit var configHolder: RemoteConfigHolder
    private var shareSheetFilterHook: ShareSheetFilterHook? = null
    private var screenshotHook: ScreenshotHook? = null
    private val activeHandles = ArrayList<XposedInterface.HookHandle>()

    private val systemServerHooked = AtomicBoolean(false)
    private val systemUiHooked = AtomicBoolean(false)

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        configHolder = RemoteConfigHolder(this)
        configHolder.attach()

        log(
            Log.INFO,
            TAG,
            "Loaded in process=${param.processName} (systemServer=${param.isSystemServer}), " +
                "framework=$frameworkName $frameworkVersion (API $apiVersion)"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (!systemServerHooked.compareAndSet(false, true)) return

        runCatching {
            val hook = ShareSheetFilterHook(this, configHolder)
            shareSheetFilterHook = hook
            activeHandles.addAll(hook.install(param.classLoader))
        }.onFailure { err ->
            log(Log.ERROR, TAG, "Failed to install ShareSheetFilterHook in system_server", err)
        }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PrefKeys.SCOPE_SYSTEMUI || !param.isFirstPackage) return
        if (!systemUiHooked.compareAndSet(false, true)) return

        runCatching {
            val hook = ScreenshotHook(this, configHolder)
            screenshotHook = hook
            activeHandles.addAll(hook.install(param.classLoader))
        }.onFailure { err ->
            log(Log.ERROR, TAG, "Failed to install ScreenshotHook in SystemUI", err)
        }
    }

    companion object {
        private const val TAG = "SnapBoost"
    }
}
