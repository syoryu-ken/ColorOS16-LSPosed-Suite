package io.github.pulsebar.ui

import io.github.pulsebar.model.PrefKeys
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root helper used inside PulseBar settings UI for:
 * 1) 1-tap SystemUI restart (`su -c "killall com.android.systemui"`)
 * 2) Reading live diagnostics from `su -c "logcat -d -s PulseBar"` and SystemUI cache file log.
 */
object RootBridge {

    private const val TIMEOUT_SEC = 6L

    data class CommandResult(
        val success: Boolean,
        val output: String
    )

    fun restartSystemUi(): CommandResult {
        val res = execSu("killall ${PrefKeys.TARGET_PACKAGE} 2>&1")
        return if (res == null) {
            CommandResult(false, "无法获取 Root 权限，请在 Magisk / KernelSU / APatch 中授权")
        } else {
            CommandResult(true, res.ifBlank { "已发送重启 SystemUI 指令" })
        }
    }

    fun readPulseBarLogs(): String {
        val logcat = execSu("logcat -d -t 160 -s PulseBar 2>/dev/null")
        val fileLog = execSu("tail -n 120 '${PrefKeys.SYSTEMUI_LOG_PATH}' 2>/dev/null")

        if (logcat == null && fileLog == null) {
            return "无法获取 Root 权限读取日志。\n" +
                "请在 Magisk / KernelSU / APatch 中授予「灵动状态栏」Root 权限，\n" +
                "或在 LSPosed 管理器 → 日志 中直接筛选 PulseBar 查看。"
        }

        val sb = StringBuilder()
        sb.append("=== Logcat (logcat -d -s PulseBar) ===\n")
        if (logcat.isNullOrBlank()) {
            sb.append("（暂无 Logcat 输出）\n")
        } else {
            sb.append(logcat.trim()).append("\n")
        }

        sb.append("\n=== SystemUI 缓存日志 (${PrefKeys.SYSTEMUI_LOG_PATH}) ===\n")
        if (fileLog.isNullOrBlank()) {
            sb.append("（文件尚未生成，请确认已在 LSPosed 勾选「系统界面」并重启 SystemUI）\n")
        } else {
            sb.append(fileLog.trim()).append("\n")
        }
        return sb.toString()
    }

    fun clearPulseBarLogs(): Boolean {
        val res = execSu("logcat -c 2>/dev/null; rm -f '${PrefKeys.SYSTEMUI_LOG_PATH}' 2>/dev/null; echo ok")
        return res != null
    }

    private fun execSu(cmd: String): String? {
        return try {
            val process = ProcessBuilder("su", "-c", cmd).start()
            val out = ByteArrayOutputStream()
            val readerThread = Thread {
                try {
                    process.inputStream.copyTo(out)
                } catch (_: Throwable) {
                }
            }
            readerThread.start()
            val finished = process.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return null
            }
            readerThread.join(1000L)
            if (process.exitValue() != 0 && out.size() == 0) {
                return null
            }
            out.toString(Charsets.UTF_8.name())
        } catch (_: Throwable) {
            null
        }
    }
}
