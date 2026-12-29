package io.github.aodcraft.xposed

import android.content.Context
import android.content.res.ColorStateList
import android.util.Log
import android.view.View
import android.view.ViewGroup
import io.github.aodcraft.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Executable

/**
 * LSPosed API 102 entry point for AodCraft (息屏美学工坊).
 *
 * Scoped strictly to com.android.systemui (META-INF/xposed/scope.list).
 * Every hook uses ExceptionMode.PROTECTIVE and defensive reflection so ColorOS 16 / Android 16
 * SystemUI remains 100% crash-safe across OTA updates.
 */
class AodCraftModule : XposedModule() {

    companion object {
        private const val TAG = "AodCraftModule"
        private const val LOGCAT_TAG = "AodCraft"

        private const val CLASS_SYSUI_APP = "com.android.systemui.SystemUIApplication"
        private const val CLASS_STATUS_BAR_STATE = "com.android.systemui.statusbar.StatusBarStateControllerImpl"
        private const val CLASS_SHADE_WINDOW_MODERN = "com.android.systemui.shade.NotificationShadeWindowView"
        private const val CLASS_SHADE_WINDOW_LEGACY = "com.android.systemui.statusbar.phone.NotificationShadeWindowView"

        private const val CLASS_DOZE_BRIGHTNESS = "com.android.systemui.doze.DozeScreenBrightness"
        private const val CLASS_DOZE_SERVICE = "com.android.systemui.doze.DozeService"
        private const val CLASS_DOZE_TRIGGERS = "com.android.systemui.doze.DozeTriggers"
        private const val CLASS_DOZE_SCREEN_STATE = "com.android.systemui.doze.DozeScreenState"

        private const val CLASS_STATUS_BAR_ICON_VIEW = "com.android.systemui.statusbar.StatusBarIconView"
        private const val CLASS_OPLUS_STATUS_BAR_ICON_VIEW = "com.oplus.systemui.statusbar.OplusStatusBarIconView"

        private val OPLUS_AOD_CONTAINER_CANDIDATES = listOf(
            "com.oplus.systemui.aod.AodRootLayout",
            "com.oplus.systemui.aod.AodView",
            "com.oplus.systemui.aod.aodclock.off.AodClockLayout"
        )

        private val OPLUS_AOD_CONTROLLER_CANDIDATES = listOf(
            "com.oplus.systemui.aod.OplusAodController",
            "com.oplus.systemui.aod.OplusDozeScreenBrightness",
            "com.oplus.systemui.doze.OplusDozeScreenBrightness"
        )
    }

    @Volatile
    private var engine: AodCraftEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (param.isSystemServer) {
            detach()
            return
        }
        val proc = param.processName
        if (proc != PrefKeys.TARGET_PACKAGE && !proc.startsWith("${PrefKeys.TARGET_PACKAGE}:")) {
            detach()
            return
        }
        val msg = "Loaded in $proc: framework=${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        log(Log.INFO, TAG, msg)
        Log.i(LOGCAT_TAG, msg)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != PrefKeys.TARGET_PACKAGE || !param.isFirstPackage) {
            return
        }
        val cl = param.classLoader
        val eng = AodCraftEngine(this)
        engine = eng

        installSystemUiBootstrapHooks(cl, eng)
        installDozeStateAndContainerHooks(cl, eng)
        installDozeBrightnessHooks(cl, eng)
        installNightPauseDozeHooks(cl, eng)
        installOplusAodHooks(cl, eng)
        installNotificationTintHooks(cl, eng)

        eng.logInstalledHookSummary()
    }

    private fun installSystemUiBootstrapHooks(cl: ClassLoader, eng: AodCraftEngine) {
        val appCls = ReflectionUtil.loadClassOrNull(cl, CLASS_SYSUI_APP) ?: return
        for (m in ReflectionUtil.findMethodsByName(appCls, "onCreate")) {
            if (m.parameterTypes.isEmpty()) {
                safeHook(m, "SystemUIApplication.onCreate", eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val ctx = chain.thisObject as? Context
                        if (ctx != null) {
                            eng.onSystemUiApplicationCreated(ctx)
                        }
                    }
                    res
                }
            }
        }
    }

    private fun installDozeStateAndContainerHooks(cl: ClassLoader, eng: AodCraftEngine) {
        // 1. StatusBarStateControllerImpl: authoritative Doze state & dozeAmount progress
        val sbscCls = ReflectionUtil.loadClassOrNull(cl, CLASS_STATUS_BAR_STATE)
        if (sbscCls != null) {
            for (m in ReflectionUtil.findMethodsByName(sbscCls, "setIsDozing")) {
                if (m.parameterTypes.isNotEmpty() && m.parameterTypes[0] == Boolean::class.javaPrimitiveType) {
                    safeHook(m, "StatusBarStateControllerImpl.setIsDozing", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val dozing = (chain.getArg(0) as? Boolean) ?: false
                            eng.onDozingChanged(dozing, "StatusBarStateController.setIsDozing")
                        }
                        res
                    }
                }
            }
            for (m in ReflectionUtil.findMethodsByName(sbscCls, "setDozeAmount")) {
                if (m.parameterTypes.isNotEmpty() && m.parameterTypes[0] == Float::class.javaPrimitiveType) {
                    safeHook(m, "StatusBarStateControllerImpl.setDozeAmount", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val amount = (chain.getArg(0) as? Float) ?: 0f
                            eng.onDozeAmountChanged(amount)
                        }
                        res
                    }
                }
            }
        }

        // 2. NotificationShadeWindowView: reliable fallback host ViewGroup for Doze-only overlay
        val shadeCls = ReflectionUtil.loadClassOrNull(cl, CLASS_SHADE_WINDOW_MODERN)
            ?: ReflectionUtil.loadClassOrNull(cl, CLASS_SHADE_WINDOW_LEGACY)

        if (shadeCls != null) {
            for (methodName in listOf("onAttachedToWindow", "onFinishInflate")) {
                for (m in ReflectionUtil.findMethodsByName(shadeCls, methodName)) {
                    if (m.parameterTypes.isEmpty()) {
                        safeHook(m, "NotificationShadeWindowView.$methodName", eng) { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val vg = chain.thisObject as? ViewGroup
                                if (vg != null) {
                                    eng.onShadeWindowContainerAvailable(vg)
                                }
                            }
                            res
                        }
                    }
                }
            }
        }
    }

    private fun installDozeBrightnessHooks(cl: ClassLoader, eng: AodCraftEngine) {
        val brightnessCls = ReflectionUtil.loadClassOrNull(cl, CLASS_DOZE_BRIGHTNESS)
        if (brightnessCls != null) {
            // Int return: computeBrightness(int) / clampToDimBrightnessForScreenOff(int)
            for (methodName in listOf("computeBrightness", "clampToDimBrightnessForScreenOff")) {
                for (m in ReflectionUtil.findMethodsByName(brightnessCls, methodName)) {
                    if (m.returnType == Int::class.javaPrimitiveType) {
                        safeHook(m, "DozeScreenBrightness.$methodName(int)", eng) { chain ->
                            val orig = chain.proceed() as? Int ?: return@safeHook null
                            eng.computeOverrideBrightnessInt(orig) ?: orig
                        }
                    } else if (m.returnType == Float::class.javaPrimitiveType) {
                        safeHook(m, "DozeScreenBrightness.$methodName(float)", eng) { chain ->
                            val orig = chain.proceed() as? Float ?: return@safeHook null
                            eng.computeOverrideBrightnessFloat(orig) ?: orig
                        }
                    }
                }
            }

            // Float return: computeBrightnessFloat(int) / clampToDimBrightnessForScreenOffFloat(float)
            for (methodName in listOf("computeBrightnessFloat", "clampToDimBrightnessForScreenOffFloat")) {
                for (m in ReflectionUtil.findMethodsByName(brightnessCls, methodName)) {
                    if (m.returnType == Float::class.javaPrimitiveType) {
                        safeHook(m, "DozeScreenBrightness.$methodName", eng) { chain ->
                            val orig = chain.proceed() as? Float ?: return@safeHook null
                            eng.computeOverrideBrightnessFloat(orig) ?: orig
                        }
                    }
                }
            }
        }

        // DozeService direct setters (both legacy int & modern float)
        val dozeServiceCls = ReflectionUtil.loadClassOrNull(cl, CLASS_DOZE_SERVICE)
        if (dozeServiceCls != null) {
            for (m in ReflectionUtil.findMethodsByName(dozeServiceCls, "setDozeScreenBrightness")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    safeHook(m, "DozeService.setDozeScreenBrightness", eng) { chain ->
                        val orig = chain.getArg(0) as? Int
                        val override = if (orig != null) eng.computeOverrideBrightnessInt(orig) else null
                        if (override != null) {
                            chain.proceed(arrayOf(override))
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }
            for (m in ReflectionUtil.findMethodsByName(dozeServiceCls, "setDozeScreenBrightnessFloat")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Float::class.javaPrimitiveType) {
                    safeHook(m, "DozeService.setDozeScreenBrightnessFloat", eng) { chain ->
                        val orig = chain.getArg(0) as? Float
                        val override = if (orig != null) eng.computeOverrideBrightnessFloat(orig) else null
                        if (override != null) {
                            chain.proceed(arrayOf(override))
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }
        }
    }

    private fun installNightPauseDozeHooks(cl: ClassLoader, eng: AodCraftEngine) {
        // Suppress pulse / wake triggers during configured night quiet hours
        val triggersCls = ReflectionUtil.loadClassOrNull(cl, CLASS_DOZE_TRIGGERS)
        if (triggersCls != null) {
            for (methodName in listOf("requestPulse", "onSensor", "onNotification")) {
                for (m in ReflectionUtil.findMethodsByName(triggersCls, methodName)) {
                    if (m.returnType == Void.TYPE) {
                        safeHook(m, "DozeTriggers.$methodName", eng) { chain ->
                            if (eng.shouldPauseAodNow()) {
                                eng.logInfo("Suppressed DozeTriggers.$methodName during night quiet hours")
                                return@safeHook null
                            }
                            chain.proceed()
                        }
                    }
                }
            }
        }

        // Map DOZE / DOZE_SUSPEND display state transitions to STATE_OFF during night quiet hours
        val screenStateCls = ReflectionUtil.loadClassOrNull(cl, CLASS_DOZE_SCREEN_STATE)
        if (screenStateCls != null) {
            for (m in ReflectionUtil.findMethodsByName(screenStateCls, "applyScreenState")) {
                if (m.parameterTypes.isNotEmpty() && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    safeHook(m, "DozeScreenState.applyScreenState", eng) { chain ->
                        val origState = chain.getArg(0) as? Int
                        if (origState != null) {
                            val filtered = eng.filterDisplayStateForNightPause(origState)
                            if (filtered != origState) {
                                val args = chain.args.toTypedArray()
                                args[0] = filtered
                                return@safeHook chain.proceed(args)
                            }
                        }
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun installOplusAodHooks(cl: ClassLoader, eng: AodCraftEngine) {
        // ColorOS 16 / Oplus AOD view container discovery (defensive; silently skipped if class absent)
        for (className in OPLUS_AOD_CONTAINER_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = className.substringAfterLast('.')
            for (m in ReflectionUtil.findMethodsByName(cls, "onAttachedToWindow")) {
                if (m.parameterTypes.isEmpty()) {
                    safeHook(m, "$shortName.onAttachedToWindow", eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val vg = chain.thisObject as? ViewGroup
                            if (vg != null) {
                                eng.onOplusAodContainerAvailable(vg)
                            }
                        }
                        res
                    }
                }
            }
            for (m in ReflectionUtil.findMethodsByName(cls, "setVisibility")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setVisibility", eng) { chain ->
                        val vis = chain.getArg(0) as? Int
                        if (vis == View.VISIBLE && eng.shouldPauseAodNow()) {
                            return@safeHook chain.proceed(arrayOf(View.GONE))
                        }
                        val res = chain.proceed()
                        runCatching {
                            val vg = chain.thisObject as? ViewGroup
                            if (vg != null && vis == View.VISIBLE) {
                                eng.onOplusAodContainerAvailable(vg)
                            }
                        }
                        res
                    }
                }
            }
        }

        // ColorOS 16 / Oplus AOD controller & brightness delegates
        for (className in OPLUS_AOD_CONTROLLER_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = className.substringAfterLast('.')
            for (methodName in listOf("setDozeScreenBrightness", "updateBrightness", "computeBrightness")) {
                for (m in ReflectionUtil.findMethodsByName(cls, methodName)) {
                    if (m.returnType == Float::class.javaPrimitiveType) {
                        safeHook(m, "$shortName.$methodName(float)", eng) { chain ->
                            val orig = chain.proceed() as? Float ?: return@safeHook null
                            eng.computeOverrideBrightnessFloat(orig) ?: orig
                        }
                    } else if (m.returnType == Int::class.javaPrimitiveType) {
                        safeHook(m, "$shortName.$methodName(int)", eng) { chain ->
                            val orig = chain.proceed() as? Int ?: return@safeHook null
                            eng.computeOverrideBrightnessInt(orig) ?: orig
                        }
                    } else if (m.returnType == Void.TYPE && m.parameterTypes.size == 1) {
                        when (m.parameterTypes[0]) {
                            Float::class.javaPrimitiveType -> {
                                safeHook(m, "$shortName.$methodName(arg:float)", eng) { chain ->
                                    val orig = chain.getArg(0) as? Float
                                    val override = if (orig != null) eng.computeOverrideBrightnessFloat(orig) else null
                                    if (override != null) chain.proceed(arrayOf(override)) else chain.proceed()
                                }
                            }
                            Int::class.javaPrimitiveType -> {
                                safeHook(m, "$shortName.$methodName(arg:int)", eng) { chain ->
                                    val orig = chain.getArg(0) as? Int
                                    val override = if (orig != null) eng.computeOverrideBrightnessInt(orig) else null
                                    if (override != null) chain.proceed(arrayOf(override)) else chain.proceed()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun installNotificationTintHooks(cl: ClassLoader, eng: AodCraftEngine) {
        val candidates = listOf(CLASS_STATUS_BAR_ICON_VIEW, CLASS_OPLUS_STATUS_BAR_ICON_VIEW)
        for (className in candidates) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = className.substringAfterLast('.')

            for (m in ReflectionUtil.findMethodsByName(cls, "setIconColor")) {
                if (m.parameterTypes.isNotEmpty() && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setIconColor", eng) { chain ->
                        val color = chain.getArg(0) as? Int
                        if (color != null && eng.shouldPreserveNotificationColor(color)) {
                            return@safeHook null
                        }
                        chain.proceed()
                    }
                }
            }

            for (m in ReflectionUtil.findMethodsByName(cls, "setImageTintList")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == ColorStateList::class.java) {
                    safeHook(m, "$shortName.setImageTintList", eng) { chain ->
                        val tintList = chain.getArg(0) as? ColorStateList
                        if (tintList != null && eng.shouldPreserveNotificationColor(tintList.defaultColor)) {
                            return@safeHook null
                        }
                        chain.proceed()
                    }
                }
            }

            for (m in ReflectionUtil.findMethodsByName(cls, "setDecorColor")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    safeHook(m, "$shortName.setDecorColor", eng) { chain ->
                        val color = chain.getArg(0) as? Int
                        if (color != null && eng.shouldPreserveNotificationColor(color)) {
                            return@safeHook null
                        }
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        eng: AodCraftEngine,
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
