package io.github.quickflow.xposed

/**
 * Pillar 4 (system_server): Silent Clipboard Access.
 *
 * Defensively hooks `com.android.server.clipboard.ClipboardService.showAccessNotificationLocked`
 * (and ColorOS `ClipboardServiceExtImpl` / `OplusClipboardServiceExtImpl` access-notification hooks
 * when present) to eliminate repetitive "XX pasted from your clipboard" toast spam while preserving
 * Smart TextClassifier paste suggestions and returning `null` cleanly for void methods.
 */
internal class ClipboardFreedomHook(
    private val module: QuickFlowModule,
    private val configHolder: QuickFlowConfigHolder,
    private val logger: QuickFlowLogger
) {
    companion object {
        private const val CLASS_CLIPBOARD_SERVICE = "com.android.server.clipboard.ClipboardService"
        private val COLOROS_CLIPBOARD_EXT_CLASSES = listOf(
            "com.android.server.clipboard.ClipboardServiceExtImpl",
            "com.android.server.clipboard.OplusClipboardServiceExtImpl"
        )
    }

    fun install(cl: ClassLoader) {
        var hookedCount = 0

        val clipCls = ReflectionUtil.loadClassOrNull(cl, CLASS_CLIPBOARD_SERVICE)
        if (clipCls != null) {
            for (methodName in listOf("showAccessNotificationLocked", "showAccessNotification")) {
                for (m in ReflectionUtil.findMethodsByName(clipCls, methodName, declaredOnly = true)) {
                    if (m.returnType == Void.TYPE) {
                        val ok = module.safeHook(m, "ClipboardService.$methodName(${m.parameterCount})") { chain ->
                            val settings = configHolder.settings
                            if (settings.masterEnabled && settings.clipboardSilentEnabled) {
                                return@safeHook null
                            }
                            chain.proceed()
                        }
                        if (ok) hookedCount++
                    }
                }
            }
        } else {
            logger.warn("Class not found: $CLASS_CLIPBOARD_SERVICE")
        }

        // Defensively cover ColorOS 14-16 Oplus clipboard extension hooks if they show OEM access toasts
        for (extName in COLOROS_CLIPBOARD_EXT_CLASSES) {
            val extCls = ReflectionUtil.loadClassOrNull(cl, extName) ?: continue
            val shortName = extName.substringAfterLast('.')
            for (methodName in listOf("showAccessNotification", "showAccessNotificationLocked", "hookShowAccessNotification")) {
                for (m in ReflectionUtil.findMethodsByName(extCls, methodName, declaredOnly = true)) {
                    if (m.returnType == Void.TYPE) {
                        val ok = module.safeHook(m, "$shortName.$methodName(${m.parameterCount})") { chain ->
                            val settings = configHolder.settings
                            if (settings.masterEnabled && settings.clipboardSilentEnabled) {
                                return@safeHook null
                            }
                            chain.proceed()
                        }
                        if (ok) hookedCount++
                    }
                }
            }
        }

        if (hookedCount == 0) {
            logger.warn("No ClipboardService notification hook matched on this ROM")
        }
    }
}
