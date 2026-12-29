package io.github.hapticcraft.ui

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Lightweight Logcat collector for HapticCraft diagnostics.
 * Attempts root-level logcat first (to capture `system_server` + `com.android.systemui` hook telemetry),
 * and gracefully falls back to app-local logcat when root is not granted.
 */
object LogcatReader {

    private const val TIMEOUT_SEC = 5L
    private const val TAG_FILTERS =
        "HapticCraft:V HapticCraftModule:V VibratorServiceHook:V EventHapticHook:V HapticCraftUI:V *:S"

    data class LogResult(
        val content: String,
        val fromRoot: Boolean
    )

    fun readLogs(): LogResult {
        val rootOut = runCommand(listOf("su", "-c", "logcat -d -t 240 -v time -s $TAG_FILTERS"))
        if (rootOut != null && rootOut.isNotBlank()) {
            return LogResult(rootOut.trim(), fromRoot = true)
        }

        val localOut = runCommand(listOf("logcat", "-d", "-t", "180", "-v", "time", "-s") + TAG_FILTERS.split(" "))
        if (localOut != null && localOut.isNotBlank()) {
            return LogResult(
                content = "[提示：未获取 Root 权限，仅显示本应用进程日志；如需查看 system_server / SystemUI 钩子日志，请授予 Root 或在 LSPosed 管理器日志页查看]\n\n" +
                    localOut.trim(),
                fromRoot = false
            )
        }

        return LogResult(
            content = "暂无 HapticCraft 日志输出。\n\n" +
                "排查建议：\n" +
                "1. 在 LSPosed 管理器中启用「马达手感工坊 (HapticCraft)」\n" +
                "2. 确认已勾选双作用域：系统框架 (system) 与 系统界面 (com.android.systemui)\n" +
                "3. 重启手机使系统服务与 SystemUI 钩子生效",
            fromRoot = false
        )
    }

    private fun runCommand(cmd: List<String>): String? {
        return try {
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val out = ByteArrayOutputStream()
            val reader = Thread {
                runCatching { proc.inputStream.copyTo(out) }
            }.apply { start() }
            val done = proc.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!done) {
                proc.destroyForcibly()
                return null
            }
            reader.join(1000L)
            if (proc.exitValue() != 0 && out.size() == 0) return null
            out.toString(Charsets.UTF_8.name())
        } catch (_: Throwable) {
            null
        }
    }
}
