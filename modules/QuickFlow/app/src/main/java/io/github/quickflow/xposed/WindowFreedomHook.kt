package io.github.quickflow.xposed

import android.content.pm.ActivityInfo
import android.view.WindowManager
import io.github.quickflow.model.FlagSecureMode
import io.github.quickflow.model.PackageFilterRules
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Pillar 3 (system_server): Window Freedom.
 *
 * 1. FLAG_SECURE Screenshot & Screen-Record Bypass:
 *    - Defensively hooks `com.android.server.wm.WindowState.isSecureLocked()` (returning `false`
 *      when bypassed per Global / Whitelist / Blacklist package rules).
 *    - Defensively hooks `com.android.server.wm.WindowManagerService.isScreenCaptureDisabled(int)`
 *      for global mode.
 *
 * 2. Multi-Window & ColorOS Freeform Unlock:
 *    - Defensively hooks `Task.isResizeable`, `ActivityRecord.isResizeable` (skipping Home/Recents/
 *      Dream/Assistant system tasks to preserve launcher & Breeno stability),
 *      `ActivityTaskManagerService.supportsMultiWindow`, and `ActivityInfo.isResizeableMode(int)`.
 */
internal class WindowFreedomHook(
    private val module: QuickFlowModule,
    private val configHolder: QuickFlowConfigHolder,
    private val logger: QuickFlowLogger
) {
    companion object {
        private const val CLASS_WINDOW_STATE = "com.android.server.wm.WindowState"
        private const val CLASS_WMS = "com.android.server.wm.WindowManagerService"
        private const val CLASS_TASK = "com.android.server.wm.Task"
        private const val CLASS_ACTIVITY_RECORD = "com.android.server.wm.ActivityRecord"
        private const val CLASS_ATMS = "com.android.server.wm.ActivityTaskManagerService"
    }

    @Volatile
    private var wsGetOwningPackageMethod: Method? = null
    @Volatile
    private var wsAttrsField: Field? = null

    @Volatile
    private var taskIsHomeMethod: Method? = null
    @Volatile
    private var taskIsRecentsMethod: Method? = null
    @Volatile
    private var taskIsDreamMethod: Method? = null
    @Volatile
    private var taskIsAssistantMethod: Method? = null

    @Volatile
    private var arIsHomeMethod: Method? = null
    @Volatile
    private var arIsRecentsMethod: Method? = null
    @Volatile
    private var arIsDreamMethod: Method? = null
    @Volatile
    private var arIsAssistantMethod: Method? = null

    private val suppressResizeModeDepth = ThreadLocal.withInitial { 0 }

    fun install(cl: ClassLoader) {
        installFlagSecureHooks(cl)
        installMultiWindowHooks(cl)
    }

    private fun installFlagSecureHooks(cl: ClassLoader) {
        val wsCls = ReflectionUtil.loadClassOrNull(cl, CLASS_WINDOW_STATE)
        if (wsCls != null) {
            wsGetOwningPackageMethod = ReflectionUtil.findMethodExact(wsCls, "getOwningPackage")
            wsAttrsField = ReflectionUtil.findField(wsCls, "mAttrs")

            for (m in ReflectionUtil.findMethodsByName(wsCls, "isSecureLocked", declaredOnly = true)) {
                if (m.returnType == Boolean::class.javaPrimitiveType) {
                    module.safeHook(m, "WindowState.isSecureLocked") { chain ->
                        val settings = configHolder.settings
                        if (settings.masterEnabled && settings.flagSecureBypassEnabled) {
                            if (settings.flagSecureMode == FlagSecureMode.GLOBAL) {
                                return@safeHook java.lang.Boolean.FALSE
                            }
                            val pkg = extractWindowPackage(chain.thisObject)
                            if (PackageFilterRules.shouldBypassFlagSecure(
                                    masterEnabled = true,
                                    bypassEnabled = true,
                                    mode = settings.flagSecureMode,
                                    packageName = pkg,
                                    parsedRules = settings.parsedFlagSecurePackages
                                )
                            ) {
                                return@safeHook java.lang.Boolean.FALSE
                            }
                        }
                        chain.proceed()
                    }
                }
            }
        } else {
            logger.warn("Class not found: $CLASS_WINDOW_STATE")
        }

        val wmsCls = ReflectionUtil.loadClassOrNull(cl, CLASS_WMS)
        if (wmsCls != null) {
            for (m in ReflectionUtil.findMethodsByName(wmsCls, "isScreenCaptureDisabled", declaredOnly = true)) {
                if (m.returnType == Boolean::class.javaPrimitiveType) {
                    module.safeHook(m, "WMS.isScreenCaptureDisabled") { chain ->
                        val settings = configHolder.settings
                        if (settings.masterEnabled &&
                            settings.flagSecureBypassEnabled &&
                            settings.flagSecureMode == FlagSecureMode.GLOBAL
                        ) {
                            return@safeHook java.lang.Boolean.FALSE
                        }
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun installMultiWindowHooks(cl: ClassLoader) {
        // 1. Task.isResizeable(...)
        val taskCls = ReflectionUtil.loadClassOrNull(cl, CLASS_TASK)
        if (taskCls != null) {
            taskIsHomeMethod = ReflectionUtil.findMethodExact(taskCls, "isActivityTypeHome")
            taskIsRecentsMethod = ReflectionUtil.findMethodExact(taskCls, "isActivityTypeRecents")
            taskIsDreamMethod = ReflectionUtil.findMethodExact(taskCls, "isActivityTypeDream")
            taskIsAssistantMethod = ReflectionUtil.findMethodExact(taskCls, "isActivityTypeAssistant")

            for (m in ReflectionUtil.findMethodsByName(taskCls, "isResizeable", declaredOnly = true)) {
                if (m.returnType == Boolean::class.javaPrimitiveType) {
                    module.safeHook(m, "Task.isResizeable(${m.parameterCount})") { chain ->
                        val settings = configHolder.settings
                        if (settings.masterEnabled && settings.multiWindowUnlockEnabled) {
                            if (isSystemNonResizable(
                                    chain.thisObject,
                                    taskIsHomeMethod,
                                    taskIsRecentsMethod,
                                    taskIsDreamMethod,
                                    taskIsAssistantMethod
                                )
                            ) {
                                return@safeHook proceedWithSuppressedResizeMode { chain.proceed() }
                            }
                            return@safeHook java.lang.Boolean.TRUE
                        }
                        chain.proceed()
                    }
                }
            }
        }

        // 2. ActivityRecord.isResizeable(...)
        val arCls = ReflectionUtil.loadClassOrNull(cl, CLASS_ACTIVITY_RECORD)
        if (arCls != null) {
            arIsHomeMethod = ReflectionUtil.findMethodExact(arCls, "isActivityTypeHome")
            arIsRecentsMethod = ReflectionUtil.findMethodExact(arCls, "isActivityTypeRecents")
            arIsDreamMethod = ReflectionUtil.findMethodExact(arCls, "isActivityTypeDream")
            arIsAssistantMethod = ReflectionUtil.findMethodExact(arCls, "isActivityTypeAssistant")

            for (m in ReflectionUtil.findMethodsByName(arCls, "isResizeable", declaredOnly = true)) {
                if (m.returnType == Boolean::class.javaPrimitiveType) {
                    module.safeHook(m, "ActivityRecord.isResizeable(${m.parameterCount})") { chain ->
                        val settings = configHolder.settings
                        if (settings.masterEnabled && settings.multiWindowUnlockEnabled) {
                            if (isSystemNonResizable(
                                    chain.thisObject,
                                    arIsHomeMethod,
                                    arIsRecentsMethod,
                                    arIsDreamMethod,
                                    arIsAssistantMethod
                                )
                            ) {
                                return@safeHook proceedWithSuppressedResizeMode { chain.proceed() }
                            }
                            return@safeHook java.lang.Boolean.TRUE
                        }
                        chain.proceed()
                    }
                }
            }
        }

        // 3. ActivityTaskManagerService.supportsMultiWindow / supportsSplitScreenMultiWindow
        val atmsCls = ReflectionUtil.loadClassOrNull(cl, CLASS_ATMS)
        if (atmsCls != null) {
            for (name in listOf("supportsMultiWindow", "supportsSplitScreenMultiWindow")) {
                for (m in ReflectionUtil.findMethodsByName(atmsCls, name, declaredOnly = true)) {
                    if (m.returnType == Boolean::class.javaPrimitiveType) {
                        module.safeHook(m, "ATMS.$name") { chain ->
                            val settings = configHolder.settings
                            if (settings.masterEnabled && settings.multiWindowUnlockEnabled) {
                                return@safeHook java.lang.Boolean.TRUE
                            }
                            chain.proceed()
                        }
                    }
                }
            }
        }

        // 4. ActivityInfo.isResizeableMode(int) (static in system_server)
        val isResizeableModeMethod = ReflectionUtil.findMethodExact(
            ActivityInfo::class.java,
            "isResizeableMode",
            Int::class.javaPrimitiveType!!
        )
        if (isResizeableModeMethod != null && isResizeableModeMethod.returnType == Boolean::class.javaPrimitiveType) {
            module.safeHook(isResizeableModeMethod, "ActivityInfo.isResizeableMode") { chain ->
                val settings = configHolder.settings
                if (settings.masterEnabled &&
                    settings.multiWindowUnlockEnabled &&
                    (suppressResizeModeDepth.get() ?: 0) == 0
                ) {
                    return@safeHook java.lang.Boolean.TRUE
                }
                chain.proceed()
            }
        }
    }

    private inline fun <T> proceedWithSuppressedResizeMode(block: () -> T): T {
        val prev = suppressResizeModeDepth.get() ?: 0
        suppressResizeModeDepth.set(prev + 1)
        return try {
            block()
        } finally {
            suppressResizeModeDepth.set(prev)
        }
    }

    private fun extractWindowPackage(windowState: Any?): String? {
        if (windowState == null) return null
        val direct = runCatching { wsGetOwningPackageMethod?.invoke(windowState) as? String }.getOrNull()
        if (!direct.isNullOrBlank()) return direct
        val attrs = runCatching { wsAttrsField?.get(windowState) as? WindowManager.LayoutParams }.getOrNull()
        return attrs?.packageName
    }

    private fun isSystemNonResizable(
        target: Any?,
        isHome: Method?,
        isRecents: Method?,
        isDream: Method?,
        isAssistant: Method?
    ): Boolean {
        if (target == null) return false
        if (invokeBoolMethod(target, isHome)) return true
        if (invokeBoolMethod(target, isRecents)) return true
        if (invokeBoolMethod(target, isDream)) return true
        if (invokeBoolMethod(target, isAssistant)) return true
        return false
    }

    private fun invokeBoolMethod(target: Any, method: Method?): Boolean {
        if (method == null) return false
        return runCatching { method.invoke(target) as? Boolean == true }.getOrDefault(false)
    }
}
