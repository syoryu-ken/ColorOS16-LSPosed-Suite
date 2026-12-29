package io.github.autoclean.xposed

import android.app.Notification
import android.app.NotificationManager
import android.os.Handler
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.NotificationFilterEngine
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * system_server notification noise filter hook.
 *
 * Defensively hooks com.android.server.notification.NotificationManagerService.enqueueNotificationInternal
 * (resolving parameter indices dynamically across Android/ColorOS 16 overloads) and pairs with a
 * NotificationRecord.calculateImportance hook to enforce genuine IMPORTANCE_MIN for MUTE rules.
 */
internal class NotificationCleanHook(
    private val module: AutoCleanModule,
    private val configHolder: AutoCleanConfigHolder,
    private val historyStore: NotificationHistoryStore,
    private val logger: AutoCleanLogger,
    private val worker: Handler
) {
    companion object {
        private const val CLASS_NMS = "com.android.server.notification.NotificationManagerService"
        private const val CLASS_NOTIFICATION_RECORD = "com.android.server.notification.NotificationRecord"
        private const val MUTE_KEY_TTL_MS = 8_000L
    }

    private data class EnqueueParamSpec(
        val pkgIdx: Int,
        val opPkgIdx: Int,
        val tagIdx: Int,
        val idIdx: Int,
        val notifIdx: Int,
        val postSilentlyIdx: Int
    )

    // Prevents double-evaluation when an outer enqueueNotificationInternal overload delegates to an inner one.
    private val enqueueDepth = ThreadLocal.withInitial { 0 }
    private val pendingMuteSilently = ThreadLocal.withInitial { false }

    // Tracks notifications downgraded to MUTE (IMPORTANCE_MIN) until NotificationRecord initializes.
    private val mutedKeys = ConcurrentHashMap<String, Long>()

    fun install(classLoader: ClassLoader) {
        installNmsEnqueueHooks(classLoader)
        installNotificationRecordImportanceHook(classLoader)
    }

    private fun installNmsEnqueueHooks(classLoader: ClassLoader) {
        val nmsCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_NMS)
        if (nmsCls == null) {
            logger.error("Class not found: $CLASS_NMS")
            return
        }

        val candidates = ReflectionUtil.findMethodsByName(nmsCls, "enqueueNotificationInternal")
        if (candidates.isEmpty()) {
            logger.warn("No enqueueNotificationInternal methods found on $CLASS_NMS")
            return
        }

        var hookedCount = 0
        for (method in candidates) {
            val spec = resolveParamSpec(method) ?: continue
            val label = "NMS.enqueueNotificationInternal(${method.parameterTypes.size})"
            val ok = module.safeHook(method, label) { chain ->
                handleEnqueue(chain, spec)
            }
            if (ok) {
                hookedCount++
                historyStore.recordHookInstalled(label)
            }
        }
        logger.info("Installed $hookedCount enqueueNotificationInternal hook(s)")
    }

    private fun installNotificationRecordImportanceHook(classLoader: ClassLoader) {
        val recordCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_NOTIFICATION_RECORD) ?: run {
            logger.warn("Class not found: $CLASS_NOTIFICATION_RECORD (IMPORTANCE_MIN fallback mode active)")
            return
        }

        var hooked = false
        for (method in ReflectionUtil.findMethodsByName(recordCls, "calculateImportance")) {
            if (method.parameterTypes.isEmpty() && method.returnType == Int::class.javaPrimitiveType) {
                val label = "NotificationRecord.calculateImportance"
                val ok = module.safeHook(method, label) { chain ->
                    val original = chain.proceed()
                    val record = chain.thisObject ?: return@safeHook original
                    val sbn = extractStatusBarNotification(record) ?: return@safeHook original
                    if (isMutedKeyActive(sbn.packageName, sbn.tag, sbn.id)) {
                        runCatching {
                            ReflectionUtil.setFieldValue(record, "mImportance", NotificationManager.IMPORTANCE_MIN)
                            ReflectionUtil.setFieldValue(record, "mSystemImportance", NotificationManager.IMPORTANCE_MIN)
                            ReflectionUtil.setFieldValue(record, "mPostSilently", true)
                        }
                        return@safeHook NotificationManager.IMPORTANCE_MIN
                    }
                    original
                }
                if (ok) {
                    hooked = true
                    historyStore.recordHookInstalled(label)
                }
            }
        }
        if (!hooked) {
            logger.warn("NotificationRecord.calculateImportance not hooked; using Notification-level silent flags")
        }
    }

    private fun handleEnqueue(
        chain: io.github.libxposed.api.XposedInterface.Chain,
        spec: EnqueueParamSpec
    ): Any? {
        val depth = enqueueDepth.get() ?: 0
        if (depth > 0) {
            // Delegated inner overload on the same thread: propagate postSilently if outer decided MUTE
            if (pendingMuteSilently.get() == true && spec.postSilentlyIdx >= 0) {
                val argsArray = chain.args.toTypedArray()
                if (spec.postSilentlyIdx < argsArray.size) {
                    argsArray[spec.postSilentlyIdx] = true
                    return chain.proceed(argsArray)
                }
            }
            return chain.proceed()
        }

        enqueueDepth.set(depth + 1)
        pendingMuteSilently.set(false)
        try {
            val argsList = chain.args
            val notification = argsList.getOrNull(spec.notifIdx) as? Notification
                ?: return chain.proceed()
            val pkg = (argsList.getOrNull(spec.pkgIdx) as? String).orEmpty()
            if (pkg.isEmpty()) return chain.proceed()
            val opPkg = if (spec.opPkgIdx >= 0) (argsList.getOrNull(spec.opPkgIdx) as? String).orEmpty() else ""
            val tag = if (spec.tagIdx >= 0) argsList.getOrNull(spec.tagIdx) as? String else null
            val id = if (spec.idIdx >= 0) (argsList.getOrNull(spec.idIdx) as? Int) ?: 0 else 0

            val payload = NotificationExtractor.fromNotification(
                packageName = pkg,
                opPkg = opPkg,
                tag = tag,
                id = id,
                notification = notification
            )

            val config = configHolder.currentConfig
            val decision = NotificationFilterEngine.evaluate(payload, config)

            // Non-blocking async journal append & counter update on AutoCleanWorker
            historyStore.recordEventAsync(payload, decision, config.historyEnabled)

            when (decision.action) {
                FilterAction.DROP -> {
                    val reason = decision.reason
                    val titlePreview = payload.title.take(36)
                    worker.post {
                        logger.info("DROP [$pkg] \"$titlePreview\" -> $reason")
                    }
                    // Silently drop notification by skipping enqueueNotificationInternal
                    return null
                }

                FilterAction.MUTE -> {
                    pendingMuteSilently.set(true)
                    applyNotificationMute(notification)
                    markMutedKey(pkg, tag, id)
                    val reason = decision.reason
                    val titlePreview = payload.title.take(36)
                    worker.post {
                        logger.info("MUTE [$pkg] \"$titlePreview\" -> $reason")
                    }
                    if (spec.postSilentlyIdx >= 0 && spec.postSilentlyIdx < argsList.size) {
                        val modifiedArgs = argsList.toTypedArray()
                        modifiedArgs[spec.postSilentlyIdx] = true
                        return chain.proceed(modifiedArgs)
                    }
                    return chain.proceed()
                }

                null -> {
                    return chain.proceed()
                }
            }
        } catch (t: Throwable) {
            // Never disrupt normal notification delivery on unexpected error
            worker.post { logger.warn("enqueueNotificationInternal guard caught error", t) }
            return chain.proceed()
        } finally {
            pendingMuteSilently.set(false)
            enqueueDepth.set(depth)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyNotificationMute(notification: Notification) {
        runCatching {
            notification.flags = notification.flags or Notification.FLAG_ONLY_ALERT_ONCE
            notification.defaults = 0
            notification.sound = null
            notification.vibrate = null
            notification.priority = Notification.PRIORITY_MIN
        }
    }

    private fun markMutedKey(pkg: String, tag: String?, id: Int) {
        val now = SystemClock.elapsedRealtime()
        if (mutedKeys.size > 48) {
            mutedKeys.entries.removeIf { it.value < now }
        }
        mutedKeys[buildMuteKey(pkg, tag, id)] = now + MUTE_KEY_TTL_MS
    }

    private fun isMutedKeyActive(pkg: String?, tag: String?, id: Int): Boolean {
        if (pkg.isNullOrEmpty() || mutedKeys.isEmpty()) return false
        val key = buildMuteKey(pkg, tag, id)
        val expiry = mutedKeys[key] ?: return false
        val now = SystemClock.elapsedRealtime()
        return if (now <= expiry) {
            true
        } else {
            mutedKeys.remove(key)
            false
        }
    }

    private fun buildMuteKey(pkg: String, tag: String?, id: Int): String = "$pkg|${tag.orEmpty()}|$id"

    private fun extractStatusBarNotification(record: Any): StatusBarNotification? {
        return runCatching {
            (ReflectionUtil.getFieldValue(record, "sbn") as? StatusBarNotification)
                ?: (ReflectionUtil.findMethodExact(record.javaClass, "getSbn")?.invoke(record) as? StatusBarNotification)
        }.getOrNull()
    }

    /**
     * Dynamically locates parameter indices on enqueueNotificationInternal:
     * Standard AOSP signature:
     * (String pkg, String opPkg, int callingUid, int callingPid, String tag, int id, Notification notification, int userId[, boolean postSilently])
     */
    private fun resolveParamSpec(method: Method): EnqueueParamSpec? {
        val types = method.parameterTypes
        val notifIdx = types.indexOfFirst { it == Notification::class.java }
        if (notifIdx < 1) return null

        val stringIndicesBeforeNotif = (0 until notifIdx).filter { types[it] == String::class.java }
        val pkgIdx = stringIndicesBeforeNotif.firstOrNull() ?: return null
        val opPkgIdx = if (stringIndicesBeforeNotif.size >= 2) stringIndicesBeforeNotif[1] else -1
        val tagIdx = if (stringIndicesBeforeNotif.size >= 3) stringIndicesBeforeNotif.last() else -1

        val idIdx = if (notifIdx >= 1 && types[notifIdx - 1] == Int::class.javaPrimitiveType) {
            notifIdx - 1
        } else {
            -1
        }

        // Trailing boolean param after Notification (Android 14/15/16 postSilently)
        val postSilentlyIdx = ((notifIdx + 1) until types.size)
            .lastOrNull { types[it] == Boolean::class.javaPrimitiveType } ?: -1

        return EnqueueParamSpec(
            pkgIdx = pkgIdx,
            opPkgIdx = opPkgIdx,
            tagIdx = tagIdx,
            idIdx = idIdx,
            notifIdx = notifIdx,
            postSilentlyIdx = postSilentlyIdx
        )
    }
}
