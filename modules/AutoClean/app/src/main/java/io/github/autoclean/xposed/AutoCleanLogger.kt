package io.github.autoclean.xposed

import android.os.Handler
import android.util.Log
import io.github.autoclean.model.SystemPaths
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Dual-sink logger: writes to LSPosed logcat and, when in system_server, asynchronously appends
 * rotated entries to /data/system/users/0/autoclean/engine.log on the dedicated worker Handler.
 */
internal class AutoCleanLogger(
    private val xposed: XposedInterface,
    private val worker: Handler,
    private val scopeLabel: String,
    private val canWriteSystemDir: Boolean
) {
    companion object {
        private const val TAG = "AutoClean"
        private const val MAX_LOG_BYTES = 128 * 1024L
    }

    private val dateFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun info(message: String) {
        val full = "[$scopeLabel] $message"
        runCatching { xposed.log(Log.INFO, TAG, full) }
        appendToFileAsync("I", full)
    }

    fun warn(message: String, error: Throwable? = null) {
        val full = "[$scopeLabel] $message" + if (error != null) " (${error.javaClass.simpleName}: ${error.message})" else ""
        runCatching {
            if (error != null) xposed.log(Log.WARN, TAG, "[$scopeLabel] $message", error)
            else xposed.log(Log.WARN, TAG, full)
        }
        appendToFileAsync("W", full)
    }

    fun error(message: String, error: Throwable? = null) {
        val full = "[$scopeLabel] $message" + if (error != null) " (${error.javaClass.simpleName}: ${error.message})" else ""
        runCatching {
            if (error != null) xposed.log(Log.ERROR, TAG, "[$scopeLabel] $message", error)
            else xposed.log(Log.ERROR, TAG, full)
        }
        appendToFileAsync("E", full)
    }

    private fun appendToFileAsync(level: String, message: String) {
        if (!canWriteSystemDir) return
        val now = System.currentTimeMillis()
        worker.post {
            runCatching {
                val dir = File(SystemPaths.AUTOCLEAN_DIR)
                if (!dir.exists()) dir.mkdirs()
                val logFile = File(SystemPaths.LOG_FILE)
                if (logFile.exists() && logFile.length() > MAX_LOG_BYTES) {
                    val existing = logFile.readText(Charsets.UTF_8)
                    val trimmed = existing.takeLast((MAX_LOG_BYTES / 2).toInt())
                    logFile.writeText(trimmed, Charsets.UTF_8)
                }
                val ts = synchronized(dateFormat) { dateFormat.format(Date(now)) }
                val line = "$ts $level/$TAG: $message\n"
                FileOutputStream(logFile, true).use { fos ->
                    fos.write(line.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }
}
