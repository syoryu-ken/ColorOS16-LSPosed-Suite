package io.github.edgeaura.ui

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root bridge used strictly inside the Module Manager UI for:
 *  1) Reading live EdgeAura SystemUI logs via `su -c "logcat -d -s EdgeAura"`
 *  2) Restarting SystemUI safely on demand after initial module activation
 */
object RootBridge {

    private const val TIMEOUT_SEC = 5L

    fun readEdgeAuraLogcat(): String {
        val result = execSu("logcat -d -t 250 -s EdgeAura 2>&1")
            ?: return "无法获取 Root 权限读取 Logcat。\n\n请在 Magisk / KernelSU / APatch 中授予 EdgeAura Root 权限，或在 LSPosed 管理器 → 日志 中查看 EdgeAura 输出。"
        val trimmed = result.trim()
        if (trimmed.isEmpty() || trimmed.lines().size <= 1) {
            return "暂无 EdgeAura 运行日志。\n\n请确认已在 LSPosed 中启用模块并勾选「系统界面 (com.android.systemui)」，随后点击上方「重启 SystemUI」或「试播系统通知灯效」。"
        }
        return trimmed
    }

    fun clearLogcat(): Boolean = execSu("logcat -c 2>&1") != null

    fun restartSystemUi(): Boolean {
        val out = execSu("pkill -f com.android.systemui || killall com.android.systemui")
        return out != null
    }

    private fun execSu(command: String): String? {
        return try {
            val process = ProcessBuilder("su", "-c", command).start()
            val stdout = ByteArrayOutputStream()
            val reader = Thread {
                try {
                    process.inputStream.copyTo(stdout)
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
            if (process.exitValue() != 0 && stdout.size() == 0) {
                return null
            }
            stdout.toString(Charsets.UTF_8.name())
        } catch (_: Throwable) {
            null
        }
    }
}
