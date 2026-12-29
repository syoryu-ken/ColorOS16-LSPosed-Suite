package io.github.screentone.ui

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Root helper for 1-tap SystemUI restart and ScreenTone Logcat diagnostics.
 */
object RootBridge {

    private const val TIMEOUT_SEC = 6L

    fun restartSystemUi(): Pair<Boolean, String> {
        val result = execSu("killall com.android.systemui 2>&1 || pkill -f com.android.systemui 2>&1")
        return if (result != null) {
            true to "已发送重启 SystemUI 指令，屏幕将短暂黑屏并自动恢复。"
        } else {
            false to "Root 执行失败，请确认已在 Magisk / KernelSU / APatch 中授予 ScreenTone Root 权限。"
        }
    }

    fun readLogcat(): String {
        val rootLog = execSu(
            "logcat -d -t 220 -v time -s ScreenToneModule:* ToneOverlay:* PerAppDisplay:* LSPosed-Bridge:* 2>/dev/null"
        )
        if (!rootLog.isNullOrBlank()) {
            return rootLog.trim()
        }
        // Non-root fallback: read own process logcat
        val localLog = execLocal(
            listOf("logcat", "-d", "-t", "120", "-v", "time", "-s", "ScreenToneModule:*", "ToneOverlay:*", "PerAppDisplay:*")
        )
        if (!localLog.isNullOrBlank()) {
            return localLog.trim()
        }
        return "暂无 ScreenTone 模块运行日志。\n\n排查建议：\n" +
            "1. 在 LSPosed 管理器中勾选「系统框架 (system)」与「系统界面 (com.android.systemui)」\n" +
            "2. 重启手机或点击「重启 SystemUI (Root)」使钩子生效\n" +
            "3. 如需查看完整 system_server/SystemUI 日志，请授予本应用 Root 权限"
    }

    private fun execSu(cmd: String): String? = execProcess(listOf("su", "-c", cmd))

    private fun execLocal(cmd: List<String>): String? = execProcess(cmd)

    private fun execProcess(cmd: List<String>): String? {
        return try {
            val process = ProcessBuilder(cmd).redirectErrorStream(true).start()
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
            val text = out.toString(Charsets.UTF_8.name())
            if (process.exitValue() != 0 && text.isBlank()) {
                null
            } else {
                text
            }
        } catch (_: Throwable) {
            null
        }
    }
}
