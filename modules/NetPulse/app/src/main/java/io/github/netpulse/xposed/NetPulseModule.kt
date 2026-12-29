package io.github.netpulse.xposed

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed API 102 entry point for NetPulse (灵动双行网速).
 *
 * Declared in `META-INF/xposed/java_init.list` and scoped exclusively to `com.android.systemui`.
 */
class NetPulseModule : XposedModule() {

    companion object {
        private const val TAG = "NetPulse"
        const val TARGET_PACKAGE = "com.android.systemui"
    }

    private val installed = AtomicBoolean(false)

    // Strong reference kept on module instance so RemotePreferences listener & hooks live for process lifetime
    @Volatile
    private var engine: NetPulseEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        log(
            Log.INFO,
            TAG,
            "Module loaded in process=${param.processName} via $frameworkName $frameworkVersion (API $apiVersion)"
        )
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != TARGET_PACKAGE) return
        if (!installed.compareAndSet(false, true)) return

        runCatching {
            val newEngine = NetPulseEngine(this, param.classLoader)
            engine = newEngine
            newEngine.install()
            log(Log.INFO, TAG, "NetPulseEngine installed in $TARGET_PACKAGE")
        }.onFailure { error ->
            installed.set(false)
            log(Log.ERROR, TAG, "Failed to install NetPulseEngine in $TARGET_PACKAGE", error)
        }
    }
}
