package io.github.keyforge.model

enum class SystemOperationType {
    TOGGLE_FLASHLIGHT,
    TOGGLE_SILENT,
    TOGGLE_DARK_MODE,
    MEDIA_PLAY_PAUSE
}

sealed class ActionExecutionPlan {
    data object Passthrough : ActionExecutionPlan()

    data class SystemOperation(
        val type: SystemOperationType
    ) : ActionExecutionPlan()

    data class LaunchAppIntent(
        val intentAction: String,
        val uriString: String? = null,
        val packageName: String,
        val className: String? = null,
        val booleanExtras: Map<String, Boolean> = emptyMap(),
        val fallbackPackageName: String = packageName,
        val wakeScreen: Boolean = true
    ) : ActionExecutionPlan()

    data class InvalidConfig(
        val reason: String
    ) : ActionExecutionPlan()
}

/**
 * Pure-Kotlin action URI & Intent specification resolver.
 * Keeps target package/URI resolution deterministic and testable on JVM without Android stubs.
 */
object ActionIntentResolver {

    const val PKG_WECHAT = "com.tencent.mm"
    const val CLASS_WECHAT_LAUNCHER = "com.tencent.mm.ui.LauncherUI"
    const val EXTRA_WECHAT_SCAN_SHORTCUT = "LauncherUI.From.Scaner.Shortcut"

    const val PKG_ALIPAY = "com.eg.android.AlipayGphone"
    const val URI_ALIPAY_PAY_CODE = "alipayqr://platformapi/startapp?saId=20000056"
    const val URI_ALIPAY_SCAN = "alipayqr://platformapi/startapp?saId=10000007"

    const val ACTION_MAIN = "android.intent.action.MAIN"
    const val ACTION_VIEW = "android.intent.action.VIEW"

    private val PACKAGE_NAME_REGEX =
        Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    fun isValidPackageName(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return PACKAGE_NAME_REGEX.matches(packageName.trim())
    }

    fun resolve(action: KeyAction, customPackage: String = ""): ActionExecutionPlan {
        return when (action) {
            KeyAction.SYSTEM_DEFAULT -> ActionExecutionPlan.Passthrough

            KeyAction.TOGGLE_FLASHLIGHT ->
                ActionExecutionPlan.SystemOperation(SystemOperationType.TOGGLE_FLASHLIGHT)

            KeyAction.TOGGLE_SILENT ->
                ActionExecutionPlan.SystemOperation(SystemOperationType.TOGGLE_SILENT)

            KeyAction.TOGGLE_DARK_MODE ->
                ActionExecutionPlan.SystemOperation(SystemOperationType.TOGGLE_DARK_MODE)

            KeyAction.MEDIA_PLAY_PAUSE ->
                ActionExecutionPlan.SystemOperation(SystemOperationType.MEDIA_PLAY_PAUSE)

            KeyAction.WECHAT_SCAN -> ActionExecutionPlan.LaunchAppIntent(
                intentAction = ACTION_MAIN,
                uriString = null,
                packageName = PKG_WECHAT,
                className = CLASS_WECHAT_LAUNCHER,
                booleanExtras = mapOf(EXTRA_WECHAT_SCAN_SHORTCUT to true),
                fallbackPackageName = PKG_WECHAT,
                wakeScreen = true
            )

            KeyAction.ALIPAY_PAY_CODE -> ActionExecutionPlan.LaunchAppIntent(
                intentAction = ACTION_VIEW,
                uriString = URI_ALIPAY_PAY_CODE,
                packageName = PKG_ALIPAY,
                className = null,
                booleanExtras = emptyMap(),
                fallbackPackageName = PKG_ALIPAY,
                wakeScreen = true
            )

            KeyAction.ALIPAY_SCAN -> ActionExecutionPlan.LaunchAppIntent(
                intentAction = ACTION_VIEW,
                uriString = URI_ALIPAY_SCAN,
                packageName = PKG_ALIPAY,
                className = null,
                booleanExtras = emptyMap(),
                fallbackPackageName = PKG_ALIPAY,
                wakeScreen = true
            )

            KeyAction.LAUNCH_CUSTOM_APP -> {
                val trimmed = customPackage.trim()
                if (!isValidPackageName(trimmed)) {
                    ActionExecutionPlan.InvalidConfig("自定义应用包名无效或未设置")
                } else {
                    ActionExecutionPlan.LaunchAppIntent(
                        intentAction = ACTION_MAIN,
                        uriString = null,
                        packageName = trimmed,
                        className = null,
                        booleanExtras = emptyMap(),
                        fallbackPackageName = trimmed,
                        wakeScreen = true
                    )
                }
            }
        }
    }
}
