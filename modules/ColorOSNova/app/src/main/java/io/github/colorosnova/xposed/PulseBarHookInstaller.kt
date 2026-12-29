package io.github.colorosnova.xposed

import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.view.View
import android.widget.TextView
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.pulsebar.ClockFormatter
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.Collections

internal class PulseBarHookInstaller(private val xposed: XposedInterface) {

    companion object {
        private const val FEATURE = "PulseBar"

        private val STATUS_BAR_VIEW_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.PhoneStatusBarView",
            "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
            "com.oplusos.systemui.statusbar.phone.OplusPhoneStatusBarView"
        )

        private val STATUS_BAR_VIEW_CONTROLLER_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.PhoneStatusBarViewController",
            "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarViewController"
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

    private val hookedExecutables = Collections.synchronizedSet(HashSet<Executable>())

    fun install(cl: ClassLoader, eng: PulseBarEngine) {
        installStatusBarContainerHooks(cl, eng)
        installClockHooks(cl, eng)
        installIconDeclutterHooks(cl, eng)
        installFullscreenHooks(cl, eng)
        eng.logSummary()
    }

    private fun installStatusBarContainerHooks(cl: ClassLoader, eng: PulseBarEngine) {
        var foundAny = false
        for (className in STATUS_BAR_VIEW_CLASSES) {
            val targetCls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue
            foundAny = true
            val shortName = targetCls.simpleName

            // Strictly hook declared methods ONLY — never climb to android.view.View / android.widget.*!
            for (methodName in listOf("onFinishInflate", "onAttachedToWindow")) {
                for (m in NovaReflectionUtil.findDeclaredMethodsByName(targetCls, methodName)) {
                    if (m.parameterTypes.isEmpty()) {
                        safeHook(m, "$shortName.$methodName", eng) { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val view = chain.thisObject as? View ?: return@runCatching
                                if (targetCls.isInstance(view)) {
                                    eng.onStatusBarViewReady(view)
                                }
                            }
                            res
                        }
                    }
                }
            }

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(targetCls, "onConfigurationChanged")) {
                if (m.parameterTypes.size == 1) {
                    safeHook(m, "$shortName.onConfigurationChanged", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            if (targetCls.isInstance(view)) {
                                eng.onStatusBarConfigurationChanged(view)
                            }
                        }
                        res
                    }
                }
            }

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(targetCls, "setVisibility")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setVisibility", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val vis = (chain.getArg(0) as? Int) ?: return@runCatching
                            if (vis == View.VISIBLE) {
                                val view = chain.thisObject as? View ?: return@runCatching
                                if (targetCls.isInstance(view)) {
                                    eng.onStatusBarViewReady(view)
                                }
                            }
                        }
                        res
                    }
                }
            }
        }

        // AOSP 14-16 / ColorOS 16 stable lifecycle entry point when PhoneStatusBarView doesn't override onAttachedToWindow
        for (controllerName in STATUS_BAR_VIEW_CONTROLLER_CLASSES) {
            val ctrlCls = NovaReflectionUtil.loadClassOrNull(cl, controllerName) ?: continue
            foundAny = true
            val shortName = ctrlCls.simpleName
            for (methodName in listOf("onViewAttached", "onInit")) {
                for (m in NovaReflectionUtil.findDeclaredMethodsByName(ctrlCls, methodName)) {
                    if (m.parameterTypes.isEmpty()) {
                        safeHook(m, "$shortName.$methodName", eng) { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val ctrl = chain.thisObject ?: return@runCatching
                                val statusBarView = NovaReflectionUtil.getFieldValue(ctrl, "mView") as? View
                                    ?: return@runCatching
                                eng.onStatusBarViewReady(statusBarView)
                            }
                            res
                        }
                    }
                }
            }
        }

        if (!foundAny) {
            NovaLog.w(FEATURE, "No PhoneStatusBarView / OplusPhoneStatusBarView classes found in SystemUI")
        }
    }

    private fun installClockHooks(cl: ClassLoader, eng: PulseBarEngine) {
        var foundAny = false
        for (className in CLOCK_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue
            foundAny = true
            val shortName = cls.simpleName

            for (m in NovaReflectionUtil.findMethodsByName(cls, "getSmallTime")) {
                if (m.parameterTypes.isEmpty() && CharSequence::class.java.isAssignableFrom(m.returnType)) {
                    val expectedReturnType = m.returnType
                    safeHook(m, "$shortName.getSmallTime", eng) { chain ->
                        val res = chain.proceed()
                        val tv = chain.thisObject as? TextView ?: return@safeHook res
                        runCatching {
                            val formatted = eng.formatClockIfEnabled(tv, res as? CharSequence)
                            ClockFormatter.adaptReturnValue(
                                returnType = expectedReturnType,
                                formatted = formatted,
                                original = res,
                                spannableBuilderFactory = { SpannableStringBuilder(it) },
                                spannableStringFactory = { SpannableString(it) }
                            )
                        }.getOrDefault(res)
                    }
                }
            }

            for (m in NovaReflectionUtil.findMethodsByName(cls, "updateClock")) {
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
            NovaLog.w(FEATURE, "No Clock / OplusClock / StatClock classes found in SystemUI")
        }
    }

    private fun installIconDeclutterHooks(cl: ClassLoader, eng: PulseBarEngine) {
        var foundController = false
        for (className in ICON_CONTROLLER_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue
            foundController = true
            val shortName = cls.simpleName

            for (m in NovaReflectionUtil.findMethodsByName(cls, "setIconVisibility")) {
                val p = m.parameterTypes
                if (p.size == 2 && p[0] == String::class.java && p[1] == Boolean::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setIconVisibility", eng) { chain ->
                        val slot = chain.getArg(0) as? String
                        val reqVisible = (chain.getArg(1) as? Boolean) ?: true
                        val effectiveVisible = runCatching {
                            eng.filterIconVisibility(chain.thisObject, slot, reqVisible)
                        }.getOrDefault(reqVisible)

                        if (effectiveVisible != reqVisible && slot != null) {
                            chain.proceed(arrayOf(slot, effectiveVisible))
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }

            for (m in NovaReflectionUtil.findMethodsByName(cls, "setIcon")) {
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

            for (m in NovaReflectionUtil.findMethodsByName(cls, "setExternalIcon")) {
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
            val cls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = cls.simpleName

            for (m in NovaReflectionUtil.findMethodsByName(cls, "onIconAdded")) {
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

                        if (effectiveBlocked != reqBlocked) {
                            val modified = chain.args.toTypedArray()
                            modified[2] = effectiveBlocked
                            chain.proceed(modified)
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }
        }

        if (!foundController) {
            NovaLog.w(FEATURE, "No StatusBarIconControllerImpl classes found in SystemUI")
        }
    }

    private fun installFullscreenHooks(cl: ClassLoader, eng: PulseBarEngine) {
        for (className in FULLSCREEN_CONTROLLER_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = cls.simpleName

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "setWindowState")) {
                val p = m.parameterTypes
                if (p.size == 3 &&
                    p[0] == Int::class.javaPrimitiveType &&
                    p[1] == Int::class.javaPrimitiveType &&
                    p[2] == Int::class.javaPrimitiveType
                ) {
                    safeHook(m, "$shortName.setWindowState", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val displayId = (chain.getArg(0) as? Int) ?: 0
                            if (displayId != 0) return@runCatching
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

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "setFullscreen")) {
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
        if (!hookedExecutables.add(executable)) return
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
