package io.github.pulsebar.xposed

import android.app.Application
import android.util.Log
import android.view.View
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import io.github.pulsebar.model.PrefKeys
import java.lang.reflect.Executable
import java.util.Collections

/**
 * LSPosed API 102 entry point for PulseBar (灵动状态栏).
 * Scoped strictly to com.android.systemui main process.
 */
class PulseBarModule : XposedModule() {

    companion object {
        private const val TAG = "PulseBar"

        private val STATUS_BAR_VIEW_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.PhoneStatusBarView",
            "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
            "com.oplusos.systemui.statusbar.phone.OplusPhoneStatusBarView"
        )

        private val CLOCK_CLASSES = listOf(
            "com.android.systemui.statusbar.policy.Clock",
            "com.oplus.systemui.statusbar.widget.StatClock",
            "com.oplusos.systemui.statusbar.widget.StatClock",
            "com.oplus.systemui.statusbar.policy.OplusClock",
            "com.oplusos.systemui.statusbar.policy.OplusClock",
            "com.oplus.systemui.statusbar.clock.OplusClock"
        )

        private val ICON_CONTROLLER_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl",
            "com.android.systemui.statusbar.phone.StatusBarIconControllerImpl",
            "com.oplus.systemui.statusbar.phone.OplusStatusBarIconControllerImpl",
            "com.oplusos.systemui.statusbar.phone.OplusStatusBarIconControllerImpl"
        )

        private val ICON_MANAGER_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.ui.IconManager",
            "com.android.systemui.statusbar.phone.StatusBarIconController\$IconManager",
            "com.oplus.systemui.statusbar.phone.OplusIconManager"
        )

        private val FULLSCREEN_CONTROLLER_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.CentralSurfacesImpl",
            "com.android.systemui.statusbar.phone.StatusBar",
            "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment"
        )

        private const val WINDOW_STATUS_BAR = 1
        private const val WINDOW_STATE_SHOWING = 0
    }

    @Volatile
    private var loadedProcessName: String = ""

    @Volatile
    private var engine: PulseBarEngine? = null

    private val hookedExecutables = Collections.synchronizedSet(HashSet<Executable>())

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        loadedProcessName = param.processName
        // Filter strictly to com.android.systemui main process (no :... subprocess, never system_server)
        if (param.isSystemServer || param.processName != PrefKeys.TARGET_PACKAGE) {
            detach()
            return
        }
        val msg = "Loaded in ${param.processName}: framework=${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        log(Log.INFO, TAG, msg)
        runCatching { Log.i(TAG, msg) }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PrefKeys.TARGET_PACKAGE || !param.isFirstPackage) {
            return
        }
        val proc = loadedProcessName.ifEmpty {
            runCatching { Application.getProcessName() }.getOrDefault("")
        }
        if (proc.isNotEmpty() && (proc != PrefKeys.TARGET_PACKAGE || proc.contains(':'))) {
            return
        }

        val cl = param.classLoader
        val eng = PulseBarEngine(this)
        engine = eng
        eng.initRemotePreferences()

        installStatusBarContainerHooks(cl, eng)
        installClockHooks(cl, eng)
        installIconDeclutterHooks(cl, eng)
        installFullscreenHooks(cl, eng)
        eng.logSummary()
    }

    private fun installStatusBarContainerHooks(cl: ClassLoader, eng: PulseBarEngine) {
        var foundAny = false
        for (className in STATUS_BAR_VIEW_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            foundAny = true
            val shortName = cls.simpleName

            for (methodName in listOf("onFinishInflate", "onAttachedToWindow")) {
                for (m in ReflectionUtil.findMethodsByName(cls, methodName)) {
                    if (m.parameterTypes.isEmpty()) {
                        safeHook(m, "$shortName.$methodName", eng) { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val view = chain.thisObject as? View ?: return@runCatching
                                eng.onStatusBarViewReady(view)
                            }
                            res
                        }
                    }
                }
            }

            for (m in ReflectionUtil.findMethodsByName(cls, "onConfigurationChanged")) {
                if (m.parameterTypes.size == 1) {
                    safeHook(m, "$shortName.onConfigurationChanged", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            eng.onStatusBarConfigurationChanged(view)
                        }
                        res
                    }
                }
            }

            // Fallback: PhoneStatusBarView visibility changes often track immersive fullscreen hide/show
            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "setVisibility")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setVisibility", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val vis = (chain.getArg(0) as? Int) ?: return@runCatching
                            if (vis == View.VISIBLE) {
                                (chain.thisObject as? View)?.let { eng.onStatusBarViewReady(it) }
                            }
                        }
                        res
                    }
                }
            }
        }
        if (!foundAny) {
            eng.logWarn("No PhoneStatusBarView / OplusPhoneStatusBarView classes found in SystemUI")
        }
    }

    private fun installClockHooks(cl: ClassLoader, eng: PulseBarEngine) {
        var foundAny = false
        for (className in CLOCK_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            foundAny = true
            val shortName = cls.simpleName

            // Hook getSmallTime() -> CharSequence
            for (m in ReflectionUtil.findMethodsByName(cls, "getSmallTime")) {
                if (m.parameterTypes.isEmpty() && CharSequence::class.java.isAssignableFrom(m.returnType)) {
                    safeHook(m, "$shortName.getSmallTime", eng) { chain ->
                        val res = chain.proceed()
                        val tv = chain.thisObject as? TextView ?: return@safeHook res
                        runCatching {
                            eng.formatClockIfEnabled(tv, res as? CharSequence)
                        }.getOrDefault(res)
                    }
                }
            }

            // Hook updateClock(...) overloads
            for (m in ReflectionUtil.findMethodsByName(cls, "updateClock")) {
                safeHook(m, "$shortName.updateClock(${m.parameterTypes.size})", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val tv = chain.thisObject as? TextView ?: return@runCatching
                        eng.onClockUpdated(tv)
                    }
                    res
                }
            }
        }
        if (!foundAny) {
            eng.logWarn("No Clock / OplusClock / StatClock classes found in SystemUI")
        }
    }

    private fun installIconDeclutterHooks(cl: ClassLoader, eng: PulseBarEngine) {
        var foundController = false
        for (className in ICON_CONTROLLER_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            foundController = true
            val shortName = cls.simpleName

            // Hook setIconVisibility(String slot, boolean visible)
            for (m in ReflectionUtil.findMethodsByName(cls, "setIconVisibility")) {
                val p = m.parameterTypes
                if (p.size == 2 && p[0] == String::class.java && p[1] == Boolean::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setIconVisibility", eng) { chain ->
                        val slot = chain.getArg(0) as? String
                        val reqVisible = (chain.getArg(1) as? Boolean) ?: true
                        val effectiveVisible = runCatching {
                            eng.filterIconVisibility(chain.thisObject, slot, reqVisible)
                        }.getOrDefault(reqVisible)

                        val res = if (effectiveVisible != reqVisible && slot != null) {
                            chain.proceed(arrayOf(slot, effectiveVisible))
                        } else {
                            chain.proceed()
                        }
                        res
                    }
                }
            }

            // Hook setIcon(String slot, ...) so icons added without explicit setIconVisibility are suppressed
            for (m in ReflectionUtil.findMethodsByName(cls, "setIcon")) {
                val p = m.parameterTypes
                if (p.isNotEmpty() && p[0] == String::class.java) {
                    safeHook(m, "$shortName.setIcon(${p.size})", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val slot = chain.getArg(0) as? String
                            eng.onIconSet(chain.thisObject, slot)
                        }
                        res
                    }
                }
            }

            // Hook setExternalIcon(String slot) if present
            for (m in ReflectionUtil.findMethodsByName(cls, "setExternalIcon")) {
                val p = m.parameterTypes
                if (p.size == 1 && p[0] == String::class.java) {
                    safeHook(m, "$shortName.setExternalIcon", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val slot = chain.getArg(0) as? String
                            eng.onIconSet(chain.thisObject, slot)
                        }
                        res
                    }
                }
            }
        }

        for (className in ICON_MANAGER_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = cls.simpleName

            // Hook onIconAdded(int index, String slot, boolean blocked, StatusBarIconHolder holder)
            for (m in ReflectionUtil.findMethodsByName(cls, "onIconAdded")) {
                val p = m.parameterTypes
                if (p.size >= 3 &&
                    p[0] == Int::class.javaPrimitiveType &&
                    p[1] == String::class.java &&
                    p[2] == Boolean::class.javaPrimitiveType
                ) {
                    safeHook(m, "$shortName.onIconAdded(${p.size})", eng) { chain ->
                        val slot = chain.getArg(1) as? String
                        val reqBlocked = (chain.getArg(2) as? Boolean) ?: false
                        val effectiveBlocked = runCatching {
                            eng.filterIconBlocked(slot, reqBlocked)
                        }.getOrDefault(reqBlocked)

                        val res = if (effectiveBlocked != reqBlocked) {
                            val modified = chain.args.toTypedArray()
                            modified[2] = effectiveBlocked
                            chain.proceed(modified)
                        } else {
                            chain.proceed()
                        }
                        res
                    }
                }
            }
        }

        if (!foundController) {
            eng.logWarn("No StatusBarIconControllerImpl classes found in SystemUI")
        }
    }

    private fun installFullscreenHooks(cl: ClassLoader, eng: PulseBarEngine) {
        for (className in FULLSCREEN_CONTROLLER_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = cls.simpleName

            // CommandQueue.Callbacks.setWindowState(int displayId, int window, int state)
            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "setWindowState")) {
                val p = m.parameterTypes
                if (p.size == 3 &&
                    p[0] == Int::class.javaPrimitiveType &&
                    p[1] == Int::class.javaPrimitiveType &&
                    p[2] == Int::class.javaPrimitiveType
                ) {
                    safeHook(m, "$shortName.setWindowState", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val window = (chain.getArg(1) as? Int) ?: return@runCatching
                            val state = (chain.getArg(2) as? Int) ?: return@runCatching
                            if (window == WINDOW_STATUS_BAR) {
                                eng.onFullscreenStateChanged(state != WINDOW_STATE_SHOWING)
                            }
                        }
                        res
                    }
                }
            }

            // Optional direct fullscreen setter
            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "setFullscreen")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Boolean::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setFullscreen", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val fullscreen = (chain.getArg(0) as? Boolean) ?: false
                            eng.onFullscreenStateChanged(fullscreen)
                        }
                        res
                    }
                }
            }
        }
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        eng: PulseBarEngine,
        hooker: XposedInterface.Hooker
    ) {
        if (!hookedExecutables.add(executable)) {
            return
        }
        try {
            hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            eng.recordHookInstalled(label)
        } catch (t: Throwable) {
            eng.logWarn("Hook skipped for $label: ${t.message}")
        }
    }
}
