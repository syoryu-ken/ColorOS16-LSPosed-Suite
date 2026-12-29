package io.github.quickflow.xposed

import android.app.Notification
import io.github.quickflow.model.NotificationFilterEngine
import java.lang.reflect.Field
import java.util.WeakHashMap

/**
 * Pillar 5 (system_server): Zen Notification Filtering & Bedside Quality-of-Life Tweaks.
 *
 * 1. Notification Filter (`NotificationManagerService.enqueueNotificationInternal`):
 *    - Hides USB debugging nag, Select Input Method persistent notification, Background/Overlay nag,
 *      and custom user keyword/regex rules, recording the last 30 blocked items to `blocked.log`.
 * 2. No Wake on Charge Plug/Unplug (`PowerManagerService.shouldWakeUpWhenPluggedOrUnpluggedLocked`):
 *    - Returns `false` so plugging in at night never blinds you.
 * 3. Unlock 180° Upside-Down Rotation (`DisplayRotation`):
 *    - Dynamically sets `mAllowAllRotations = 1` (`ALLOW_ALL_ROTATIONS_ENABLED`) and hooks
 *      `isRotationChoicePossible` when enabled; restores original OEM setting when disabled.
 */
internal class ZenConvenienceHook(
    private val module: QuickFlowModule,
    private val configHolder: QuickFlowConfigHolder,
    private val logger: QuickFlowLogger
) {
    companion object {
        private const val CLASS_NMS = "com.android.server.notification.NotificationManagerService"
        private const val CLASS_PMS = "com.android.server.power.PowerManagerService"
        private const val CLASS_OPLUS_PMS = "com.android.server.power.OplusPowerManagerService"
        private const val CLASS_DISPLAY_ROTATION = "com.android.server.wm.DisplayRotation"
        private const val ALLOW_ALL_ROTATIONS_ENABLED = 1
    }

    private val inEnqueueNotif = ThreadLocal.withInitial { false }
    private val originalAllowAllRotations = WeakHashMap<Any, Int>()

    @Volatile
    private var allowAllRotationsField: Field? = null

    fun install(cl: ClassLoader) {
        installNotificationFilterHook(cl)
        installNoWakeOnChargeHook(cl)
        install180RotationHook(cl)
    }

    private fun installNotificationFilterHook(cl: ClassLoader) {
        val nmsCls = ReflectionUtil.loadClassOrNull(cl, CLASS_NMS)
        if (nmsCls == null) {
            logger.warn("Class not found: $CLASS_NMS")
            return
        }

        val methods = ReflectionUtil.findMethodsByName(nmsCls, "enqueueNotificationInternal", declaredOnly = true)
            .filter { m ->
                m.returnType == Void.TYPE && m.parameterTypes.any { it == Notification::class.java }
            }

        for (m in methods) {
            module.safeHook(m, "NMS.enqueueNotificationInternal(${m.parameterCount})") { chain ->
                if (inEnqueueNotif.get() == true) {
                    return@safeHook chain.proceed()
                }
                inEnqueueNotif.set(true)
                try {
                    val settings = configHolder.settings
                    if (settings.masterEnabled &&
                        (settings.notifHideAdbEnabled ||
                            settings.notifHideImeEnabled ||
                            settings.notifHideBgOverlayEnabled ||
                            settings.notifKeywordFilterEnabled)
                    ) {
                        val meta = extractNotificationMeta(chain.args)
                        if (meta != null) {
                            val decision = NotificationFilterEngine.evaluate(meta, settings)
                            if (decision.blocked) {
                                logger.recordBlockedNotification(
                                    pkg = meta.packageName,
                                    reason = decision.reason,
                                    title = meta.title,
                                    text = meta.text
                                )
                                return@safeHook null
                            }
                        }
                    }
                    chain.proceed()
                } finally {
                    inEnqueueNotif.set(false)
                }
            }
        }
    }

    private fun extractNotificationMeta(args: List<Any?>): NotificationFilterEngine.NotificationMeta? {
        val notifIndex = args.indexOfFirst { it is Notification }
        if (notifIndex < 0) return null
        val notification = args[notifIndex] as Notification
        val pkg = (args.getOrNull(0) as? String) ?: return null

        // In AOSP enqueueNotificationInternal(pkg, opPkg, uid, pid, tag, id, notification, ...)
        val id = (args.getOrNull(notifIndex - 1) as? Int) ?: 0
        val tag = args.getOrNull(notifIndex - 2) as? String

        val extras = runCatching { notification.extras }.getOrNull()
        val title = safeExtraString(extras, Notification.EXTRA_TITLE)
            ?: safeExtraString(extras, Notification.EXTRA_TITLE_BIG)
        val text = safeExtraString(extras, Notification.EXTRA_TEXT)
            ?: safeExtraString(extras, Notification.EXTRA_BIG_TEXT)
        val subText = safeExtraString(extras, Notification.EXTRA_SUB_TEXT)

        return NotificationFilterEngine.NotificationMeta(
            packageName = pkg,
            tag = tag,
            id = id,
            channelId = runCatching { notification.channelId }.getOrNull(),
            category = notification.category,
            title = title,
            text = text,
            subText = subText
        )
    }

    private fun safeExtraString(extras: android.os.Bundle?, key: String): String? {
        if (extras == null) return null
        return runCatching { extras.getCharSequence(key)?.toString() }.getOrNull()
    }

    private fun installNoWakeOnChargeHook(cl: ClassLoader) {
        var hookedAny = false
        for (className in listOf(CLASS_PMS, CLASS_OPLUS_PMS)) {
            val pmsCls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val shortName = className.substringAfterLast('.')
            val methods = ReflectionUtil.findMethodsByName(
                pmsCls,
                "shouldWakeUpWhenPluggedOrUnpluggedLocked",
                declaredOnly = true
            ).filter { it.returnType == Boolean::class.javaPrimitiveType }

            for (m in methods) {
                val ok = module.safeHook(m, "$shortName.shouldWakeUpWhenPluggedOrUnpluggedLocked(${m.parameterCount})") { chain ->
                    val settings = configHolder.settings
                    if (settings.masterEnabled && settings.noWakeOnChargeEnabled) {
                        return@safeHook java.lang.Boolean.FALSE
                    }
                    chain.proceed()
                }
                if (ok) hookedAny = true
            }
        }
        if (!hookedAny) {
            logger.warn("No shouldWakeUpWhenPluggedOrUnpluggedLocked hook installed")
        }
    }

    private fun install180RotationHook(cl: ClassLoader) {
        val drCls = ReflectionUtil.loadClassOrNull(cl, CLASS_DISPLAY_ROTATION)
        if (drCls == null) {
            logger.warn("Class not found: $CLASS_DISPLAY_ROTATION")
            return
        }

        allowAllRotationsField = ReflectionUtil.findField(drCls, "mAllowAllRotations")
            ?.takeIf { it.type == Int::class.javaPrimitiveType }

        for (m in ReflectionUtil.findMethodsByName(drCls, "rotationForOrientation", declaredOnly = true)) {
            module.safeHook(m, "DisplayRotation.rotationForOrientation(${m.parameterCount})") { chain ->
                val target = chain.thisObject
                if (target != null) {
                    syncAllowAllRotationsField(target)
                }
                chain.proceed()
            }
        }

        for (m in ReflectionUtil.findMethodsByName(drCls, "isValidRotationChoice", declaredOnly = true)) {
            if (m.returnType == Boolean::class.javaPrimitiveType) {
                module.safeHook(m, "DisplayRotation.isValidRotationChoice(${m.parameterCount})") { chain ->
                    val target = chain.thisObject
                    if (target != null) {
                        syncAllowAllRotationsField(target)
                    }
                    chain.proceed()
                }
            }
        }

        for (m in ReflectionUtil.findMethodsByName(drCls, "isRotationChoicePossible", declaredOnly = true)) {
            if (m.returnType == Boolean::class.javaPrimitiveType) {
                module.safeHook(m, "DisplayRotation.isRotationChoicePossible(${m.parameterCount})") { chain ->
                    val target = chain.thisObject
                    if (target != null) {
                        syncAllowAllRotationsField(target)
                    }
                    chain.proceed()
                }
            }
        }
    }

    private fun syncAllowAllRotationsField(displayRotation: Any) {
        val field = allowAllRotationsField ?: return
        val settings = configHolder.settings
        val enable180 = settings.masterEnabled && settings.unlock180RotationEnabled
        synchronized(originalAllowAllRotations) {
            val current = runCatching { field.getInt(displayRotation) }.getOrElse { return }

            if (!originalAllowAllRotations.containsKey(displayRotation)) {
                originalAllowAllRotations[displayRotation] = current
            }

            if (enable180) {
                if (current != ALLOW_ALL_ROTATIONS_ENABLED) {
                    runCatching { field.setInt(displayRotation, ALLOW_ALL_ROTATIONS_ENABLED) }
                }
            } else {
                val orig = originalAllowAllRotations[displayRotation] ?: return
                if (current != orig) {
                    runCatching { field.setInt(displayRotation, orig) }
                }
            }
        }
    }
}
