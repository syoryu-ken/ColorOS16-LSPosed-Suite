package io.github.colorosnova.xposed

import android.content.Context
import android.content.res.Configuration
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable

/**
 * Installs DualWall protective hooks inside system_server (WallpaperManagerService + UiModeManagerService).
 */
internal class DualWallHookInstaller(private val xposed: XposedInterface) {

    companion object {
        private const val FEATURE = "DualWall"
        private const val CLASS_WMS = "com.android.server.wallpaper.WallpaperManagerService"
        private const val CLASS_WMS_LIFECYCLE = "com.android.server.wallpaper.WallpaperManagerService\$Lifecycle"
        private const val CLASS_UIMODE = "com.android.server.UiModeManagerService"
    }

    fun install(cl: ClassLoader, eng: DualWallEngine) {
        installWallpaperLifecycleHooks(cl, eng)
        installWallpaperServiceHooks(cl, eng)
        installUiModeServiceHooks(cl, eng)
    }

    private fun installWallpaperLifecycleHooks(cl: ClassLoader, eng: DualWallEngine) {
        val lifecycleCls = NovaReflectionUtil.loadClassOrNull(cl, CLASS_WMS_LIFECYCLE) ?: run {
            NovaLog.w(FEATURE, "Class not found: $CLASS_WMS_LIFECYCLE")
            return
        }

        val onBootPhaseMethods = NovaReflectionUtil.findMethodsByName(lifecycleCls, "onBootPhase")
        for (method in onBootPhaseMethods) {
            if (method.parameterTypes.size == 1 && method.parameterTypes[0] == Int::class.javaPrimitiveType) {
                safeHook(method, "WMS.Lifecycle.onBootPhase", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val phase = (chain.getArg(0) as? Int) ?: return@runCatching
                        val ctx = runCatching {
                            NovaReflectionUtil.findMethodExact(chain.thisObject.javaClass, "getContext")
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
        val wmsCls = NovaReflectionUtil.loadClassOrNull(cl, CLASS_WMS) ?: run {
            NovaLog.e(FEATURE, "Class not found: $CLASS_WMS")
            return
        }

        for (ctor in wmsCls.declaredConstructors) {
            ctor.isAccessible = true
            safeHook(ctor, "WMS.<init>", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    val instance = chain.thisObject ?: return@runCatching
                    val ctx = chain.args.firstOrNull { it is Context } as? Context
                        ?: (NovaReflectionUtil.getFieldValue(instance, "mContext") as? Context)
                    eng.onWallpaperServiceCreated(instance, ctx)
                }
                res
            }
        }

        for (m in NovaReflectionUtil.findMethodsByName(wmsCls, "systemReady")) {
            safeHook(m, "WMS.systemReady", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    chain.thisObject?.let { eng.onWallpaperServiceSystemReady(it) }
                }
                res
            }
        }

        for (m in NovaReflectionUtil.findMethodsByName(wmsCls, "setWallpaper")) {
            safeHook(m, "WMS.setWallpaper", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    val parsed = eng.parseWmsArgs("setWallpaper", chain.args)
                    // setWallpaper() returns a PFD before the client writes bytes;
                    // only record a write-in-progress hint here to avoid half-written TOCTOU captures.
                    eng.onWallpaperWriteHint("WMS.setWallpaper", parsed.which, parsed.userId)
                }
                res
            }
        }

        for (methodName in listOf("setWallpaperComponentChecked", "setWallpaperComponent")) {
            for (m in NovaReflectionUtil.findMethodsByName(wmsCls, methodName)) {
                safeHook(m, "WMS.$methodName", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val parsed = eng.parseWmsArgs(methodName, chain.args)
                        eng.onExternalWallpaperEvent("WMS.$methodName", parsed.which, parsed.userId)
                    }
                    res
                }
            }
        }

        for (methodName in listOf(
            "connectLocked",
            "notifyWallpaperChanged",
            "notifyLockWallpaperChanged",
            "saveSettingsLocked"
        )) {
            for (m in NovaReflectionUtil.findMethodsByName(wmsCls, methodName)) {
                safeHook(m, "WMS.$methodName", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val userId = extractInternalWmsUserId(methodName, chain.args)
                        eng.onExternalWallpaperEvent("WMS.$methodName", 0, userId)
                    }
                    res
                }
            }
        }
    }

    private fun extractInternalWmsUserId(methodName: String, args: List<Any?>): Int {
        // saveSettingsLocked(int userId) or saveSettingsLocked(int userId, ...)
        if (methodName == "saveSettingsLocked" && args.isNotEmpty() && args[0] is Int) {
            return args[0] as Int
        }
        // WallpaperData argument carries a `userId` int field in AOSP/ColorOS WMS
        for (arg in args) {
            if (arg == null || arg is Int || arg is Boolean || arg is String) continue
            val uid = NovaReflectionUtil.getIntField(arg, "userId", Int.MIN_VALUE)
            if (uid != Int.MIN_VALUE) return uid
        }
        return 0
    }

    private fun installUiModeServiceHooks(cl: ClassLoader, eng: DualWallEngine) {
        val uiCls = NovaReflectionUtil.loadClassOrNull(cl, CLASS_UIMODE) ?: run {
            NovaLog.w(FEATURE, "Class not found: $CLASS_UIMODE")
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
                            NovaReflectionUtil.findMethodExact(instance.javaClass, "getContext")
                                ?.invoke(instance) as? Context
                        }.getOrNull()
                    eng.onUiModeServiceCreated(instance, ctx)
                }
                res
            }
        }

        for (methodName in listOf(
            "updateLocked",
            "updateConfigurationLocked",
            "sendConfigurationLocked",
            "setNightModeActivated",
            "setNightMode"
        )) {
            for (m in NovaReflectionUtil.findMethodsByName(uiCls, methodName)) {
                safeHook(m, "UiMode.$methodName", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val instance = chain.thisObject
                        val curUiMode = NovaReflectionUtil.getIntField(instance, "mCurUiMode", -1)
                        if (curUiMode > 0) {
                            eng.recordUiModeSnapshot(curUiMode)
                        }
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
        executable: Executable,
        label: String,
        eng: DualWallEngine,
        hooker: XposedInterface.Hooker
    ) {
        try {
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            eng.recordHookInstalled(label)
        } catch (t: Throwable) {
            NovaLog.w(FEATURE, "Hook skipped for $label: ${t.message}")
        }
    }
}
