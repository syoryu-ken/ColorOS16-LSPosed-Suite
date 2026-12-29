package io.github.aodcraft

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root (su) command helper for optional power-user actions on rooted devices
 * (restarting com.android.systemui and collecting AodCraft SystemUI diagnostics).
 */
object RootBridge {

    private const val TIMEOUT_SECONDS = 8L

    data class CommandResult(
        val success: Boolean,
        val exitCode: Int,
        val output: String
    )

    suspend fun hasRootAccess(): Boolean = withContext(Dispatchers.IO) {
        val res = execRoot("id")
        res.success && res.output.contains("uid=0")
    }

    suspend fun restartSystemUi(): CommandResult = withContext(Dispatchers.IO) {
        execRoot("pkill -f '^com\\.android\\.systemui$' || killall com.android.systemui")
    }

    suspend fun collectDiagnostics(maxLines: Int = 80): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        val st = ServiceBridge.status.value
        val cfg = ServiceBridge.currentConfig()

        sb.appendLine("=== AodCraft 运行状态 ===")
        sb.appendLine("LSPosed 绑定: ${if (st.bound) "已连接 (${st.frameworkName} ${st.frameworkVersion}, API ${st.apiVersion})" else "未连接"}")
        sb.appendLine("SystemUI 作用域: ${if (st.hasSystemUiScope) "已勾选" else "未勾选"}")
        sb.appendLine("活跃目标进程数: ${st.runningTargetsCount}")
        sb.appendLine("模块开关: enabled=${cfg.moduleEnabled}, widget=${cfg.widgetEnabled}, brightness=${cfg.brightnessOverrideEnabled}")
        sb.appendLine("亮度排程: day=${cfg.dayBrightnessPercent}%, night=${cfg.nightBrightnessPercent}%, pause=${cfg.autoPauseNightAod}")
        sb.appendLine("配色与偏移: palette=${cfg.palette.key}, bias=${cfg.widgetVerticalBiasPercent}%, burnIn=${cfg.burnInProtectionEnabled}")
        sb.appendLine()

        val rootLogs = execRoot("logcat -d -t $maxLines -s AodCraft:V AodCraftModule:V AodCraftEngine:V")
        if (rootLogs.success && rootLogs.output.isNotBlank()) {
            sb.appendLine("=== SystemUI / AodCraft 日志 (Root) ===")
            sb.appendLine(rootLogs.output.trim())
        } else {
            val localLogs = execProcess(
                listOf("logcat", "-d", "-t", maxLines.toString(), "-s", "AodCraft:V")
            )
            sb.appendLine("=== 本地应用日志 (未授予 Root，无法跨进程读取 SystemUI 日志) ===")
            sb.appendLine(
                if (localLogs.output.isNotBlank()) localLogs.output.trim()
                else "(暂无日志输出)"
            )
        }
        sb.toString()
    }

    private fun execRoot(shellCommand: String): CommandResult {
        return execProcess(listOf("su", "-c", shellCommand))
    }

    private fun execProcess(args: List<String>): CommandResult {
        var process: Process? = null
        return try {
            process = ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()

            val output = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    output.appendLine(line)
                    line = reader.readLine()
                }
            }

            val completed = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                return CommandResult(false, -1, "Command timed out")
            }
            val code = process.exitValue()
            CommandResult(code == 0, code, output.toString().trim())
        } catch (t: Throwable) {
            CommandResult(false, -1, t.message ?: t.javaClass.simpleName)
        } finally {
            process?.destroy()
        }
    }
}
