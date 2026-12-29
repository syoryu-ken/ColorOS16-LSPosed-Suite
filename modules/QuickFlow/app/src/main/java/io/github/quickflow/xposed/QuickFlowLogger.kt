package io.github.quickflow.xposed

import android.os.Handler
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.quickflow.model.SystemPaths
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Non-blocking unified logger for QuickFlow hooks.
 *
 * Writes to LSPosed log + Android logcat ("QuickFlow"), and when running inside `system_server`,
 * asynchronously appends to `/data/system/users/0/quickflow/engine.log` and `blocked.log` on the
 * dedicated worker HandlerThread so system locks are never held for disk I/O.
 */
internal class QuickFlowLogger(
    private val xposed: XposedInterface,
    private val worker: Handler,
    private val processLabel: String,
    private val canWriteSystemDir: Boolean
) {
    companion object {
        const val TAG = "QuickFlow"
        private const val MAX_ENGINE_LOG_BYTES = 128 * 1024L
        private const val MAX_BLOCKED_LOG_LINES = 30
    }

    // Accessed strictly on the single-threaded worker Looper; zero lock contention on hook threads.
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val shortTimeFormat = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    fun info(message: String) {
        val nowMs = System.currentTimeMillis()
        val line = "[$processLabel] $message"
        worker.post {
            runCatching { xposed.log(Log.INFO, TAG, line) }
            runCatching { Log.i(TAG, line) }
            appendEngineLogOnWorker(nowMs, "I", line)
        }
    }

    fun warn(message: String, t: Throwable? = null) {
        val nowMs = System.currentTimeMillis()
        val suffix = if (t != null) " (${t.javaClass.simpleName}: ${t.message})" else ""
        val line = "[$processLabel] $message$suffix"
        runCatching { Log.w(TAG, line) }
        worker.post {
            runCatching {
                if (t != null) xposed.log(Log.WARN, TAG, line, t)
                else xposed.log(Log.WARN, TAG, line)
            }
            appendEngineLogOnWorker(nowMs, "W", line)
        }
    }

    fun error(message: String, t: Throwable? = null) {
        val nowMs = System.currentTimeMillis()
        val suffix = if (t != null) " (${t.javaClass.simpleName}: ${t.message})" else ""
        val line = "[$processLabel] $message$suffix"
        runCatching { Log.e(TAG, line) }
        worker.post {
            runCatching {
                if (t != null) xposed.log(Log.ERROR, TAG, line, t)
                else xposed.log(Log.ERROR, TAG, line)
            }
            appendEngineLogOnWorker(nowMs, "E", line)
        }
    }

    fun recordBlockedNotification(pkg: String, reason: String, title: String?, text: String?) {
        val nowMs = System.currentTimeMillis()
        worker.post {
            val safeTitle = (title ?: "").replace('\n', ' ').trim().take(60)
            val safeText = (text ?: "").replace('\n', ' ').trim().take(80)
            val summary = buildString {
                append('[').append(reason).append("] ")
                append(pkg)
                if (safeTitle.isNotEmpty()) append(" | ").append(safeTitle)
                if (safeText.isNotEmpty()) append(" - ").append(safeText)
            }
            val line = "[$processLabel] Blocked notification: $summary"
            runCatching { xposed.log(Log.INFO, TAG, line) }
            runCatching { Log.i(TAG, line) }
            appendEngineLogOnWorker(nowMs, "I", line)
            if (!canWriteSystemDir) return@post

            runCatching {
                val dir = File(SystemPaths.QUICKFLOW_DIR)
                if (!dir.exists()) dir.mkdirs()
                val file = File(SystemPaths.BLOCKED_LOG_FILE)
                val ts = shortTimeFormat.format(Date(nowMs))
                val newLine = "$ts $summary"
                val existing = if (file.isFile) {
                    file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
                } else {
                    emptyList()
                }
                val updated = (existing + newLine).takeLast(MAX_BLOCKED_LOG_LINES)
                file.writeText(updated.joinToString("\n") + "\n", Charsets.UTF_8)
            }
        }
    }

    private fun appendEngineLogOnWorker(nowMs: Long, level: String, message: String) {
        if (!canWriteSystemDir) return
        val ts = timeFormat.format(Date(nowMs))
        val entry = "$ts $level/$TAG: $message\n"
        runCatching {
            val dir = File(SystemPaths.QUICKFLOW_DIR)
            if (!dir.exists()) dir.mkdirs()
            val file = File(SystemPaths.ENGINE_LOG_FILE)
            if (file.exists() && file.length() > MAX_ENGINE_LOG_BYTES) {
                val tail = file.readLines(Charsets.UTF_8).takeLast(300)
                file.writeText(tail.joinToString("\n") + "\n", Charsets.UTF_8)
            }
            FileOutputStream(file, true).use { fos ->
                fos.write(entry.toByteArray(Charsets.UTF_8))
            }
        }
    }
}
