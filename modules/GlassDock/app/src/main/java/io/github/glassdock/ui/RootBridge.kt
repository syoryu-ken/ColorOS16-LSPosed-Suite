package io.github.glassdock.ui

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root bridge used strictly by the Settings UI for 1-tap Launcher/SystemUI restart
 * and live Logcat inspection (`su -c "logcat -d -s GlassDock"`).
 */
object RootBridge {

    private const val TIMEOUT_SEC = 5L

    fun restartLauncher(): Boolean {
        return execSuExitCode("am force-stop com.android.launcher") == 0
    }

    fun restartSystemUi(): Boolean {
        val code = execSuExitCode("pkill -f com.android.systemui || killall com.android.systemui")
        return code == 0
    }

    fun readGlassDockLogcat(): String {
        val res = execSuOutput("logcat -d -s GlassDock")
        if (res == null) {
            return "无法获取 Root 权限读取 Logcat。\n请在 Magisk / KernelSU / APatch 中授予 GlassDock Root 权限，或在 LSPosed 管理器 → 日志 中查看。"
        }
        val trimmed = res.trim()
        if (trimmed.isEmpty() || trimmed.lines().size <= 1) {
            return "暂无 GlassDock 日志输出。\n请确认：\n1. 已在 LSPosed 中启用 GlassDock 并勾选桌面与 SystemUI 作用域；\n2. 点击「重启桌面」或「重启 SystemUI」触发注入。"
        }
        val lines = trimmed.lines()
        return if (lines.size > 220) {
            lines.takeLast(220).joinToString("\n")
        } else {
            trimmed
        }
    }

    fun clearLogcat(): Boolean {
        return execSuExitCode("logcat -c") == 0
    }

    private fun execSuExitCode(cmd: String): Int {
        return try {
            val process = ProcessBuilder("su", "-c", cmd).start()
            val finished = process.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return -1
            }
            process.exitValue()
        } catch (_: Throwable) {
            -1
        }
    }

    private fun execSuOutput(cmd: String): String? {
        return try {
            val process = ProcessBuilder("su", "-c", cmd).start()
            val out = ByteArrayOutputStream()
            val reader = Thread {
                try {
                    process.inputStream.copyTo(out)
                } catch (_: Throwable) {
                }
            }
            reader.start()
            val finished = process.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return null
            }
            reader.join(1000L)
            if (process.exitValue() != 0 && out.size() == 0) {
                return null
            }
            out.toString(Charsets.UTF_8.name())
        } catch (_: Throwable) {
            null
        }
    }
}
