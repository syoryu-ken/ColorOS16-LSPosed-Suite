package io.github.autoclean.xposed

import android.os.Handler
import io.github.autoclean.model.EngineStatus
import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.FilterDecision
import io.github.autoclean.model.NotificationHistoryJournal
import io.github.autoclean.model.NotificationHistoryRecord
import io.github.autoclean.model.NotificationPayload
import io.github.autoclean.model.SystemPaths
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * system_server Notification History Blackbox & Engine Telemetry Store.
 * All file writes to /data/system/users/0/autoclean/history.jsonl (250-entry circular JSONL)
 * and status.json execute strictly on HandlerThread("AutoCleanWorker") so NMS never blocks.
 */
internal class NotificationHistoryStore(
    private val worker: Handler,
    private val logger: AutoCleanLogger,
    private val apiVersion: Int,
    private val frameworkInfo: String
) {
    companion object {
        private const val DEDUP_WINDOW_MS = 1500L
        private const val STATUS_FLUSH_DELAY_MS = 1200L
    }

    private val journal = NotificationHistoryJournal(
        file = File(SystemPaths.HISTORY_FILE),
        maxEntries = NotificationHistoryJournal.DEFAULT_MAX_ENTRIES,
        dedupWindowMs = DEDUP_WINDOW_MS
    )

    private val installedHooks = CopyOnWriteArrayList<String>()
    private val totalProcessed = AtomicLong(0L)
    private val totalDropped = AtomicLong(0L)
    private val totalMuted = AtomicLong(0L)
    private val lastEventTimeMs = AtomicLong(0L)
    private val statusFlushScheduled = AtomicBoolean(false)

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
        scheduleStatusFlush()
    }

    fun recordEventAsync(
        payload: NotificationPayload,
        decision: FilterDecision,
        recordHistory: Boolean
    ) {
        totalProcessed.incrementAndGet()
        when (decision.action) {
            FilterAction.DROP -> totalDropped.incrementAndGet()
            FilterAction.MUTE -> totalMuted.incrementAndGet()
            null -> Unit
        }
        lastEventTimeMs.set(payload.timestamp)

        val hasVisibleText = payload.title.isNotBlank() || payload.bestDisplayText().isNotBlank()
        if (recordHistory && (hasVisibleText || decision.isFiltered)) {
            val record = NotificationHistoryRecord.fromPayload(payload, decision)
            worker.post {
                runCatching {
                    journal.append(record)
                }.onFailure { t ->
                    logger.warn("Failed to append history record", t)
                }
            }
        }
        scheduleStatusFlush()
    }

    fun clearHistoryAsync() {
        worker.post {
            runCatching {
                journal.clear()
                logger.info("Notification history blackbox cleared")
            }.onFailure { t ->
                logger.warn("Failed to clear history journal", t)
            }
            writeStatusNow()
        }
    }

    fun flushStatusSoon() {
        scheduleStatusFlush()
    }

    private fun scheduleStatusFlush() {
        if (statusFlushScheduled.compareAndSet(false, true)) {
            worker.postDelayed({
                statusFlushScheduled.set(false)
                writeStatusNow()
            }, STATUS_FLUSH_DELAY_MS)
        }
    }

    private fun writeStatusNow() {
        runCatching {
            val dir = File(SystemPaths.AUTOCLEAN_DIR)
            if (!dir.exists()) dir.mkdirs()

            val status = EngineStatus(
                apiVersion = apiVersion,
                frameworkInfo = frameworkInfo,
                installedHooks = installedHooks.toList(),
                totalProcessed = totalProcessed.get(),
                totalDropped = totalDropped.get(),
                totalMuted = totalMuted.get(),
                historyCount = journal.count(),
                lastEventTimeMs = lastEventTimeMs.get(),
                updatedAtMs = System.currentTimeMillis()
            )
            val target = File(SystemPaths.STATUS_FILE)
            val tmp = File(SystemPaths.AUTOCLEAN_DIR, "status.json.tmp")
            val bytes = status.toJsonString().toByteArray(Charsets.UTF_8)
            FileOutputStream(tmp, false).use { fos ->
                fos.write(bytes)
                fos.flush()
            }
            if (!tmp.renameTo(target)) {
                FileOutputStream(target, false).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                }
                tmp.delete()
            }
        }.onFailure { t ->
            logger.warn("Failed writing status.json", t)
        }
    }
}
