package io.github.liquidnav.ui

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root bridge used strictly in the Module Manager UI for:
 * 1) 1-tap SystemUI restart (com.android.systemui)
 * 2) Reading LiquidNav SystemUI logs via `su -c "logcat -d -s LiquidNav"`
 */
object RootBridge {

    private const val TIMEOUT_SEC = 6L
    private const val MAX_LOG_LINES = 240

    fun restartSystemUi(): Result<Unit> {
        val cmd = "PID=\$(pidof com.android.systemui); " +
            "if [ -n \"\$PID\" ]; then kill \$PID; else pkill -x com.android.systemui; fi"
        val res = execSu(cmd)
        return if (res.success) {
            Result.success(Unit)
        } else {
            val detail = res.output.ifBlank { "未获取到 Root 权限，请在 Magisk / KernelSU / APatch 中授权" }
            Result.failure(IllegalStateException(detail))
        }
    }

    fun readLiquidNavLogcat(): String {
        val res = execSu("logcat -d -s LiquidNav")
        if (!res.success) {
            return "无法获取 Root 权限读取日志，请在 Magisk / KernelSU / APatch 中授予本应用 Root 权限。\n" +
                "（也可在 LSPosed 管理器 → 日志 中直接查看 LiquidNav 日志）"
        }
        val text = res.output.trim()
        if (text.isEmpty()) {
            return "暂无 LiquidNav 日志输出。\n" +
                "请确认：\n" +
                "1. 已在 LSPosed 管理器中启用「灵动小白条」并勾选「系统界面 (com.android.systemui)」\n" +
                "2. 已点击「重启 SystemUI」使 Hook 生效"
        }
        val lines = text.lines()
        return if (lines.size > MAX_LOG_LINES) {
            lines.takeLast(MAX_LOG_LINES).joinToString("\n")
        } else {
            text
        }
    }

    private data class ExecResult(val success: Boolean, val output: String)

    private fun execSu(cmd: String): ExecResult {
        return try {
            val process = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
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
                return ExecResult(false, "命令执行超时")
            }
            readerThread.join(1000L)
            val exitCode = process.exitValue()
            ExecResult(exitCode == 0, out.toString(Charsets.UTF_8))
        } catch (t: Throwable) {
            ExecResult(false, t.message ?: "su 不可用")
        }
    }
}
