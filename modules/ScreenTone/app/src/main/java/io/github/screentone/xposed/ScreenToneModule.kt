package io.github.screentone.xposed

import android.app.Application
import android.content.Context
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.screentone.model.PrefKeys
import java.lang.reflect.Executable

/**
 * LSPosed API 102 entry point for ScreenTone (护眼色温与显示策略).
 *
 * Dual scopes (META-INF/xposed/scope.list):
 *  - system: PerAppDisplayHook (top-resumed app detection + high-brightness boost/restore)
 *  - com.android.systemui: ToneOverlayController (hardware-friendly non-touchable full-screen tint/dim overlay)
 */
class ScreenToneModule : XposedModule() {

    companion object {
        private const val TAG = "ScreenToneModule"
        private const val CLASS_SYSTEMUI_APP = "com.android.systemui.SystemUIApplication"
    }

    @Volatile
    private var perAppHook: PerAppDisplayHook? = null

    @Volatile
    private var overlayController: ToneOverlayController? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        val isTarget = param.isSystemServer || param.processName == PrefKeys.SCOPE_SYSTEMUI
        if (!isTarget) {
            detach()
            return
        }
        log(
            Log.INFO,
            TAG,
            "ScreenTone loaded in process=${param.processName} (systemServer=${param.isSystemServer}) " +
                "on ${getFrameworkName()} ${getFrameworkVersion()} API ${getApiVersion()}"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val hook = PerAppDisplayHook(this)
        perAppHook = hook
        hook.installHooks(param.classLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage || param.packageName != PrefKeys.SCOPE_SYSTEMUI) {
            return
        }
        val controller = ToneOverlayController(this)
        overlayController = controller
        installSystemUiEntryHooks(param.classLoader, controller)
    }

    private fun installSystemUiEntryHooks(cl: ClassLoader, controller: ToneOverlayController) {
        var hookedCount = 0

        // Primary: hook SystemUIApplication.onCreate and startServicesIfNeeded
        val sysUiAppCls = ReflectionUtil.loadClassOrNull(cl, CLASS_SYSTEMUI_APP)
        if (sysUiAppCls != null) {
            for (methodName in listOf("onCreate", "startServicesIfNeeded")) {
                for (m in ReflectionUtil.findMethodsByName(sysUiAppCls, methodName)) {
                    if (safeHook(m, "SystemUIApplication.$methodName") { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val ctx = chain.thisObject as? Context
                                if (ctx != null) {
                                    controller.attachIfNeeded(ctx)
                                }
                            }
                            res
                        }
                    ) {
                        hookedCount++
                    }
                }
            }
        }

        // Secondary fallback: Application.onCreate() in com.android.systemui process
        val appOnCreate = ReflectionUtil.findMethodExact(Application::class.java, "onCreate")
        if (appOnCreate != null) {
            if (safeHook(appOnCreate, "Application.onCreate") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val app = chain.thisObject as? Application
                        if (app != null && app.packageName == PrefKeys.SCOPE_SYSTEMUI) {
                            controller.attachIfNeeded(app)
                        }
                    }
                    res
                }
            ) {
                hookedCount++
            }
        }

        log(Log.INFO, TAG, "Installed $hookedCount SystemUI entry hooks for ToneOverlayController")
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
            log(Log.WARN, TAG, "Hook skipped for $label: ${t.message}")
            false
        }
    }
}
