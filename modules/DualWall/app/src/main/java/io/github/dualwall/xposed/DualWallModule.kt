package io.github.dualwall.xposed

import android.content.Context
import android.content.res.Configuration
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

/**
 * LSPosed API 102 entry point for DualWall.
 * Scoped strictly to system_server (META-INF/xposed/scope.list = system).
 */
class DualWallModule : XposedModule() {

    companion object {
        private const val TAG = "DualWallModule"
        private const val CLASS_WMS = "com.android.server.wallpaper.WallpaperManagerService"
        private const val CLASS_WMS_LIFECYCLE = "com.android.server.wallpaper.WallpaperManagerService\$Lifecycle"
        private const val CLASS_UIMODE = "com.android.server.UiModeManagerService"
    }

    @Volatile
    private var engine: DualWallEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (!param.isSystemServer) {
            detach()
            return
        }
        log(
            Log.INFO,
            TAG,
            "Loaded in system_server: framework=${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        val cl = param.classLoader
        val eng = DualWallEngine(this)
        engine = eng

        installWallpaperLifecycleHooks(cl, eng)
        installWallpaperServiceHooks(cl, eng)
        installUiModeServiceHooks(cl, eng)
    }

    private fun installWallpaperLifecycleHooks(cl: ClassLoader, eng: DualWallEngine) {
        val lifecycleCls = ReflectionUtil.loadClassOrNull(cl, CLASS_WMS_LIFECYCLE) ?: run {
            log(Log.WARN, TAG, "Class not found: $CLASS_WMS_LIFECYCLE")
            return
        }

        val onBootPhaseMethods = ReflectionUtil.findMethodsByName(lifecycleCls, "onBootPhase")
        for (method in onBootPhaseMethods) {
            if (method.parameterTypes.size == 1 && method.parameterTypes[0] == Int::class.javaPrimitiveType) {
                safeHook(method, "WMS.Lifecycle.onBootPhase", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val phase = (chain.getArg(0) as? Int) ?: return@runCatching
                        val ctx = runCatching {
                            ReflectionUtil.findMethodExact(chain.thisObject.javaClass, "getContext")
                                ?.invoke(chain.thisObject) as? Context
                        }.getOrNull()
                        eng.onBootPhase(phase, ctx)
                    }
                    res
                }
            }
        }
    }

    private fun installWallpaperServiceHooks(cl: ClassLoader, eng: DualWallEngine) {
        val wmsCls = ReflectionUtil.loadClassOrNull(cl, CLASS_WMS) ?: run {
            log(Log.ERROR, TAG, "Class not found: $CLASS_WMS")
            return
        }

        // Capture WMS instance and system Context on construction
        for (ctor in wmsCls.declaredConstructors) {
            ctor.isAccessible = true
            safeHook(ctor, "WMS.<init>", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    val instance = chain.thisObject ?: return@runCatching
                    val ctx = chain.args.firstOrNull { it is Context } as? Context
                        ?: (ReflectionUtil.getFieldValue(instance, "mContext") as? Context)
                    eng.onWallpaperServiceCreated(instance, ctx)
                }
                res
            }
        }

        // systemReady()
        for (m in ReflectionUtil.findMethodsByName(wmsCls, "systemReady")) {
            safeHook(m, "WMS.systemReady", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    chain.thisObject?.let { eng.onWallpaperServiceSystemReady(it) }
                }
                res
            }
        }

        // External static wallpaper changes: setWallpaper(...)
        for (m in ReflectionUtil.findMethodsByName(wmsCls, "setWallpaper")) {
            safeHook(m, "WMS.setWallpaper", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    val which = eng.extractWhichFromArgs(chain.args)
                    eng.onExternalWallpaperEvent("WMS.setWallpaper", which)
                }
                res
            }
        }

        // External live wallpaper / ColorOS Inspiration Theme changes
        for (methodName in listOf("setWallpaperComponentChecked", "setWallpaperComponent")) {
            for (m in ReflectionUtil.findMethodsByName(wmsCls, methodName)) {
                safeHook(m, "WMS.$methodName", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val which = eng.extractWhichFromArgs(chain.args)
                        eng.onExternalWallpaperEvent("WMS.$methodName", which)
                    }
                    res
                }
            }
        }

        // Completion notifications (covers both FLAG_SYSTEM and ColorOS FLAG_LOCK=0x12)
        for (methodName in listOf(
            "connectLocked",
            "notifyWallpaperChanged",
            "notifyLockWallpaperChanged",
            "saveSettingsLocked"
        )) {
            for (m in ReflectionUtil.findMethodsByName(wmsCls, methodName)) {
                safeHook(m, "WMS.$methodName", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        eng.onExternalWallpaperEvent("WMS.$methodName", 0)
                    }
                    res
                }
            }
        }
    }

    private fun installUiModeServiceHooks(cl: ClassLoader, eng: DualWallEngine) {
        val uiCls = ReflectionUtil.loadClassOrNull(cl, CLASS_UIMODE) ?: run {
            log(Log.WARN, TAG, "Class not found: $CLASS_UIMODE")
            return
        }

        for (ctor in uiCls.declaredConstructors) {
            ctor.isAccessible = true
            safeHook(ctor, "UiMode.<init>", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    val instance = chain.thisObject ?: return@runCatching
                    val ctx = chain.args.firstOrNull { it is Context } as? Context
                        ?: runCatching {
                            ReflectionUtil.findMethodExact(instance.javaClass, "getContext")
                                ?.invoke(instance) as? Context
                        }.getOrNull()
                    eng.onUiModeServiceCreated(instance, ctx)
                }
                res
            }
        }

        // Hook UiModeManagerService night-mode update methods (non-blocking: only posts to worker!)
        for (methodName in listOf(
            "updateLocked",
            "updateConfigurationLocked",
            "sendConfigurationLocked",
            "setNightModeActivated",
            "setNightMode"
        )) {
            for (m in ReflectionUtil.findMethodsByName(uiCls, methodName)) {
                safeHook(m, "UiMode.$methodName", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val instance = chain.thisObject
                        val curUiMode = ReflectionUtil.getIntField(instance, "mCurUiMode", -1)
                        val hintDark = when {
                            curUiMode <= 0 -> null
                            (curUiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES -> true
                            (curUiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_NO -> false
                            else -> null
                        }
                        eng.onNightModeSignal("UiMode.$methodName", hintDark)
                    }
                    res
                }
            }
        }
    }

    private fun safeHook(
        executable: java.lang.reflect.Executable,
        label: String,
        eng: DualWallEngine,
        hooker: XposedInterface.Hooker
    ) {
        try {
            hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            eng.recordHookInstalled(label)
        } catch (t: Throwable) {
            log(Log.WARN, TAG, "Hook skipped for $label: ${t.message}")
        }
    }
}
