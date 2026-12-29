package io.github.keyforge.xposed

import android.os.Handler
import android.util.Log
import io.github.keyforge.model.EngineTelemetry
import io.github.keyforge.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

internal class KeyForgeLogger(
    private val xposed: XposedInterface,
    private val worker: Handler,
    private val processLabel: String,
    private val canWriteSystemDir: Boolean
) {
    companion object {
        private const val TAG = "KeyForge"
        private const val MAX_LOG_BYTES = 128 * 1024L
    }

    private val dateFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val installedHooks = CopyOnWriteArrayList<String>()
    private val triggerCount = AtomicLong(0L)

    @Volatile
    private var systemReadyAtMs: Long = 0L

    @Volatile
    private var lastTriggerSummary: String = ""

    @Volatile
    private var lastTriggerAtMs: Long = 0L

    fun info(message: String) = write(Log.INFO, "I", message, null)

    fun warn(message: String, t: Throwable? = null) = write(Log.WARN, "W", message, t)

    fun error(message: String, t: Throwable? = null) = write(Log.ERROR, "E", message, t)

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
        info("Hook installed: $label")
        persistStateAsync()
    }

    fun markSystemReady() {
        if (systemReadyAtMs == 0L) {
            systemReadyAtMs = System.currentTimeMillis()
            persistStateAsync()
        }
    }

    fun recordTrigger(summary: String) {
        triggerCount.incrementAndGet()
        lastTriggerSummary = summary
        lastTriggerAtMs = System.currentTimeMillis()
        info("Trigger executed: $summary")
        persistStateAsync()
    }

    private fun write(priority: Int, level: String, message: String, t: Throwable?) {
        val fullMsg = "[$processLabel] $message" + if (t != null) " (${t.javaClass.simpleName}: ${t.message})" else ""
        runCatching {
            if (t != null) {
                xposed.log(priority, TAG, fullMsg, t)
            } else {
                xposed.log(priority, TAG, fullMsg)
            }
        }
        runCatching { Log.println(priority, TAG, fullMsg) }

        if (!canWriteSystemDir) return
        val ts = synchronized(dateFormat) { dateFormat.format(Date()) }
        val line = "$ts $level/$TAG: $fullMsg\n"
        worker.post { appendLogLine(line) }
    }

    private fun appendLogLine(line: String) {
        runCatching {
            val dir = File(PrefKeys.SYSTEM_DIR)
            if (!dir.exists()) dir.mkdirs()
            val file = File(PrefKeys.SYSTEM_LOG_PATH)
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val tail = file.readText().takeLast((MAX_LOG_BYTES / 2).toInt())
                file.writeText(tail)
            }
            FileOutputStream(file, true).use { it.write(line.toByteArray(Charsets.UTF_8)) }
        }
    }

    private fun persistStateAsync() {
        if (!canWriteSystemDir) return
        worker.post {
            runCatching {
                val dir = File(PrefKeys.SYSTEM_DIR)
                if (!dir.exists()) dir.mkdirs()
                val telemetry = EngineTelemetry(
                    systemHooks = installedHooks.toList(),
                    systemReadyAtMs = systemReadyAtMs,
                    systemUiReadyAtMs = 0L,
                    triggerCount = triggerCount.get(),
                    lastTriggerSummary = lastTriggerSummary,
                    lastTriggerAtMs = lastTriggerAtMs
                )
                val tmp = File(PrefKeys.SYSTEM_STATE_PATH + ".tmp")
                val target = File(PrefKeys.SYSTEM_STATE_PATH)
                tmp.writeText(telemetry.toJsonString(), Charsets.UTF_8)
                tmp.renameTo(target)
            }
        }
    }
}
