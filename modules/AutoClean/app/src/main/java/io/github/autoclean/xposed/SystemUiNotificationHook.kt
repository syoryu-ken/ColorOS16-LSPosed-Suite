package io.github.autoclean.xposed

import android.service.notification.StatusBarNotification
import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.NotificationFilterEngine

/**
 * Companion hook inside com.android.systemui providing:
 * 1) Defense-in-depth notification drop guard for ColorOS 16 SystemUI-side notification collection.
 * 2) Clean hiding of the persistent status-bar "vpn" key icon when "隐藏 VPN 已激活" is enabled.
 */
internal class SystemUiNotificationHook(
    private val module: AutoCleanModule,
    private val configHolder: AutoCleanConfigHolder,
    private val logger: AutoCleanLogger
) {
    companion object {
        private const val CLASS_NOTIFICATION_LISTENER = "com.android.systemui.statusbar.NotificationListener"
        private const val CLASS_NOTIF_COLLECTION = "com.android.systemui.statusbar.notification.collection.NotifCollection"
        private const val CLASS_STATUS_BAR_ICON_CTRL = "com.android.systemui.statusbar.phone.StatusBarIconControllerImpl"
        private const val CLASS_STATUS_BAR_ICON_CTRL_ALT = "com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl"
    }

    fun install(classLoader: ClassLoader) {
        installNotificationGuard(classLoader)
        installVpnStatusBarIconHook(classLoader)
    }

    private fun installNotificationGuard(classLoader: ClassLoader) {
        var installed = false

        val listenerCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_NOTIFICATION_LISTENER)
        if (listenerCls != null) {
            for (method in ReflectionUtil.findMethodsByName(listenerCls, "onNotificationPosted")) {
                val sbnIdx = method.parameterTypes.indexOfFirst { it == StatusBarNotification::class.java }
                if (sbnIdx < 0) continue
                val ok = module.safeHook(method, "SystemUI.NotificationListener.onNotificationPosted") { chain ->
                    val sbn = chain.args.getOrNull(sbnIdx) as? StatusBarNotification
                    if (sbn != null && shouldDropInSystemUi(sbn)) {
                        return@safeHook null
                    }
                    chain.proceed()
                }
                if (ok) installed = true
            }
        }

        if (!installed) {
            val collectionCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_NOTIF_COLLECTION)
            if (collectionCls != null) {
                for (method in ReflectionUtil.findMethodsByName(collectionCls, "onNotificationPosted")) {
                    val sbnIdx = method.parameterTypes.indexOfFirst { it == StatusBarNotification::class.java }
                    if (sbnIdx < 0) continue
                    val ok = module.safeHook(method, "SystemUI.NotifCollection.onNotificationPosted") { chain ->
                        val sbn = chain.args.getOrNull(sbnIdx) as? StatusBarNotification
                        if (sbn != null && shouldDropInSystemUi(sbn)) {
                            return@safeHook null
                        }
                        chain.proceed()
                    }
                    if (ok) installed = true
                }
            }
        }

        if (!installed) {
            logger.warn("No SystemUI notification posted listener hooked (relying on system_server hook)")
        }
    }

    private fun installVpnStatusBarIconHook(classLoader: ClassLoader) {
        val iconCtrlCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_STATUS_BAR_ICON_CTRL)
            ?: ReflectionUtil.loadClassOrNull(classLoader, CLASS_STATUS_BAR_ICON_CTRL_ALT)
        if (iconCtrlCls == null) {
            logger.warn("StatusBarIconControllerImpl not found; skipping VPN icon hook")
            return
        }

        for (method in ReflectionUtil.findMethodsByName(iconCtrlCls, "setIconVisibility")) {
            val types = method.parameterTypes
            if (types.size == 2 &&
                types[0] == String::class.java &&
                types[1] == Boolean::class.javaPrimitiveType
            ) {
                module.safeHook(method, "SystemUI.StatusBarIconControllerImpl.setIconVisibility") { chain ->
                    val slot = chain.args.getOrNull(0) as? String
                    val visible = (chain.args.getOrNull(1) as? Boolean) ?: false
                    val cfg = configHolder.currentConfig
                    if (visible && slot == "vpn" && cfg.masterEnabled && cfg.hideVpnActive) {
                        val modified = arrayOf<Any?>(slot, false)
                        return@safeHook chain.proceed(modified)
                    }
                    chain.proceed()
                }
            }
        }
    }

    private fun shouldDropInSystemUi(sbn: StatusBarNotification): Boolean {
        return try {
            val cfg = configHolder.currentConfig
            if (!cfg.masterEnabled) return false
            val payload = NotificationExtractor.fromStatusBarNotification(sbn) ?: return false
            val decision = NotificationFilterEngine.evaluate(payload, cfg)
            decision.action == FilterAction.DROP
        } catch (_: Throwable) {
            false
        }
    }
}
