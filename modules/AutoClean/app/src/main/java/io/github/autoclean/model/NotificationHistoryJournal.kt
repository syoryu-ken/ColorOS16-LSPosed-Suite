package io.github.autoclean.model

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Single notification record stored in /data/system/users/0/autoclean/history.jsonl.
 */
data class NotificationHistoryRecord(
    val timestamp: Long,
    val packageName: String,
    val title: String,
    val text: String,
    val channelId: String = "",
    val filtered: Boolean = false,
    val action: String = ACTION_ALLOW,
    val reason: String = ""
) {
    fun toJsonLine(): String = JSONObject().apply {
        put("ts", timestamp)
        put("pkg", packageName.take(128))
        put("title", title.take(MAX_TITLE_LEN))
        put("text", text.take(MAX_TEXT_LEN))
        if (channelId.isNotEmpty()) put("ch", channelId.take(128))
        put("filtered", filtered)
        put("action", action)
        if (reason.isNotEmpty()) put("reason", reason.take(160))
    }.toString()

    companion object {
        const val ACTION_ALLOW = "allow"
        const val ACTION_DROP = "drop"
        const val ACTION_MUTE = "mute"

        const val MAX_TITLE_LEN = 256
        const val MAX_TEXT_LEN = 1024

        fun fromPayload(
            payload: NotificationPayload,
            decision: FilterDecision
        ): NotificationHistoryRecord {
            val actionStr = when (decision.action) {
                FilterAction.DROP -> ACTION_DROP
                FilterAction.MUTE -> ACTION_MUTE
                null -> ACTION_ALLOW
            }
            return NotificationHistoryRecord(
                timestamp = payload.timestamp,
                packageName = payload.packageName,
                title = payload.title.trim().take(MAX_TITLE_LEN),
                text = payload.bestDisplayText().take(MAX_TEXT_LEN),
                channelId = payload.channelId.trim().take(128),
                filtered = decision.isFiltered,
                action = actionStr,
                reason = if (decision.isFiltered) decision.reason else ""
            )
        }

        fun fromJsonLine(line: String?): NotificationHistoryRecord? {
            if (line.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(line.trim())
                val pkg = obj.optString("pkg", "").trim()
                if (pkg.isEmpty()) return null
                val filtered = obj.optBoolean("filtered", false)
                val action = obj.optString("action", if (filtered) ACTION_DROP else ACTION_ALLOW)
                NotificationHistoryRecord(
                    timestamp = obj.optLong("ts", 0L),
                    packageName = pkg,
                    title = obj.optString("title", ""),
                    text = obj.optString("text", ""),
                    channelId = obj.optString("ch", ""),
                    filtered = filtered,
                    action = action,
                    reason = obj.optString("reason", "")
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}

/**
 * Lightweight circular JSONL journal strictly capped at [maxEntries] (default 250).
 * Designed to be accessed serially from a single worker thread (e.g. HandlerThread("AutoCleanWorker"))
 * and also directly unit-testable on the JVM.
 */
class NotificationHistoryJournal(
    private val file: File,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val dedupWindowMs: Long = 0L
) {
    companion object {
        const val DEFAULT_MAX_ENTRIES = 250

        /**
         * Parses raw JSONL content safely, skipping blank or corrupted lines,
         * capping to the most recent [maxEntries], returned oldest-to-newest.
         */
        fun parseJsonLines(raw: String?, maxEntries: Int = DEFAULT_MAX_ENTRIES): List<NotificationHistoryRecord> {
            if (raw.isNullOrBlank() || maxEntries <= 0) return emptyList()
            val deque = ArrayDeque<NotificationHistoryRecord>(minOf(maxEntries, 64))
            raw.lineSequence().forEach { line ->
                val rec = NotificationHistoryRecord.fromJsonLine(line) ?: return@forEach
                if (deque.size >= maxEntries) {
                    deque.removeFirst()
                }
                deque.addLast(rec)
            }
            return deque.toList()
        }
    }

    private val entries = ArrayDeque<NotificationHistoryRecord>()
    private var loadedFromDisk = false

    private fun ensureLoaded() {
        if (loadedFromDisk) return
        loadedFromDisk = true
        if (!file.isFile) return
        runCatching {
            val content = file.readText(Charsets.UTF_8)
            val parsed = parseJsonLines(content, maxEntries)
            entries.clear()
            entries.addAll(parsed)
        }
    }

    /**
     * Appends a record into the circular ring buffer (evicting oldest entries beyond [maxEntries])
     * and persists the compact JSONL file atomically.
     * Returns true if appended, false if skipped by deduplication window.
     */
    fun append(record: NotificationHistoryRecord): Boolean {
        ensureLoaded()

        if (dedupWindowMs > 0L) {
            val last = entries.lastOrNull()
            if (last != null &&
                last.packageName == record.packageName &&
                last.title == record.title &&
                last.text == record.text &&
                last.action == record.action &&
                (record.timestamp - last.timestamp) in 0L..dedupWindowMs
            ) {
                return false
            }
        }

        while (entries.size >= maxEntries && maxEntries > 0) {
            entries.removeFirst()
        }
        if (maxEntries > 0) {
            entries.addLast(record)
        }
        persistAtomically()
        return true
    }

    /**
     * Clears both the in-memory ring buffer and the on-disk history file.
     */
    fun clear() {
        loadedFromDisk = true
        entries.clear()
        persistAtomically()
    }

    /**
     * Current count in the ring buffer.
     */
    fun count(): Int {
        ensureLoaded()
        return entries.size
    }

    /**
     * Returns a snapshot of entries ordered oldest-to-newest.
     */
    fun snapshotChronological(): List<NotificationHistoryRecord> {
        ensureLoaded()
        return entries.toList()
    }

    /**
     * Returns a snapshot of entries ordered newest-to-oldest for UI presentation.
     */
    fun snapshotNewestFirst(): List<NotificationHistoryRecord> {
        ensureLoaded()
        return entries.asReversed().toList()
    }

    private fun persistAtomically() {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val payload = buildString {
            for (item in entries) {
                append(item.toJsonLine())
                append('\n')
            }
        }.toByteArray(Charsets.UTF_8)

        val tmpFile = File(parent ?: file.absoluteFile.parentFile, "${file.name}.tmp")
        try {
            FileOutputStream(tmpFile, false).use { fos ->
                fos.write(payload)
                fos.flush()
            }
            if (!tmpFile.renameTo(file)) {
                // Fallback to direct overwrite if rename fails across FS boundaries
                FileOutputStream(file, false).use { fos ->
                    fos.write(payload)
                    fos.flush()
                }
                tmpFile.delete()
            }
        } catch (_: Throwable) {
            runCatching { tmpFile.delete() }
            runCatching {
                FileOutputStream(file, false).use { fos ->
                    fos.write(payload)
                    fos.flush()
                }
            }
        }
    }
}
