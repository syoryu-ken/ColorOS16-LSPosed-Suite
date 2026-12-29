package io.github.volumepro.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Executable

/**
 * LSPosed API 102 entry point for VolumePro (灵动音量大师).
 *
 * Scoped strictly to:
 *  - system (system_server): AudioService fine media steps, force media default, safe-volume bypass,
 *    and per-app automatic volume profiles.
 *  - com.android.systemui: VolumeDialogImpl / OplusVolumeDialogImpl auto-dismiss timeout & warning suppression.
 */
class VolumeProModule : XposedModule() {

    companion object {
        private const val TAG = "VolumeProModule"
        private const val PKG_SYSTEMUI = "com.android.systemui"
    }

    // Strong references prevent GC of ConfigStore (and its RemotePreferences listener) and hooks
    @Volatile
    private var systemConfigStore: ConfigStore? = null

    @Volatile
    private var audioServiceHook: AudioServiceHook? = null

    @Volatile
    private var appVolumeTracker: AppVolumeTracker? = null

    @Volatile
    private var systemUiConfigStore: ConfigStore? = null

    @Volatile
    private var volumeDialogHook: VolumeDialogHook? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer && param.processName != PKG_SYSTEMUI) {
            detach()
            return
        }
        val msg = "Loaded in ${param.processName} (systemServer=${param.isSystemServer}): " +
            "${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        log(Log.INFO, TAG, msg)
        Log.i(TAG, msg)
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val cl = param.classLoader
        val store = ConfigStore(this, "system_server")
        systemConfigStore = store
        store.attach()

        val tracker = AppVolumeTracker(this, store)
        appVolumeTracker = tracker

        val audioHook = AudioServiceHook(
            module = this,
            configStore = store,
            onContextCaptured = { ctx -> tracker.setSystemContext(ctx) },
            onManualVolumeKey = { tracker.onManualVolumeAdjustment() }
        )
        audioServiceHook = audioHook

        audioHook.install(cl)
        tracker.install(cl)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PKG_SYSTEMUI || !param.isFirstPackage) {
            return
        }
        val store = ConfigStore(this, PKG_SYSTEMUI)
        systemUiConfigStore = store
        store.attach()

        val dialogHook = VolumeDialogHook(this, store)
        volumeDialogHook = dialogHook
        dialogHook.install(param.classLoader)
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
            true
        } catch (t: Throwable) {
            val msg = "Hook skipped for $label: ${t.message}"
            log(Log.WARN, TAG, msg)
            Log.w(TAG, msg)
            false
        }
    }
}
