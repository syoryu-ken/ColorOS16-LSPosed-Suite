package io.github.snapboost.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Optional root command helper for restarting SystemUI (to reload screenshot hooks without a full reboot)
 * and fetching diagnostic logcat snippets. Never touches UI thread and degrades gracefully without root.
 */
object RootBridge {

    data class ShellResult(
        val success: Boolean,
        val exitCode: Int,
        val stdout: String,
        val stderr: String
    )

    suspend fun checkRootAvailable(): Boolean {
        val result = execSu("id -u")
        return result.success && result.stdout.trim() == "0"
    }

    suspend fun restartSystemUi(): ShellResult {
        return execSu("killall com.android.systemui || pkill -f com.android.systemui")
    }

    suspend fun readRecentSnapBoostLogs(maxLines: Int = 80): ShellResult {
        val safeLines = maxLines.coerceIn(10, 300)
        return execSu("logcat -d -t $safeLines -s SnapBoost:* SnapBoost-Config:* SnapBoost-Screenshot:* SnapBoost-ShareFilter:*")
    }

    private suspend fun execSu(command: String, timeoutSec: Long = 5L): ShellResult =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                process = ProcessBuilder("su", "-c", command).start()
                val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    return@withContext ShellResult(
                        success = false,
                        exitCode = -1,
                        stdout = "",
                        stderr = "Root 命令执行超时"
                    )
                }

                val stdout = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
                val stderr = BufferedReader(InputStreamReader(process.errorStream)).use { it.readText() }
                val code = process.exitValue()
                ShellResult(
                    success = code == 0,
                    exitCode = code,
                    stdout = stdout.trim(),
                    stderr = stderr.trim()
                )
            } catch (err: Throwable) {
                ShellResult(
                    success = false,
                    exitCode = -1,
                    stdout = "",
                    stderr = err.message ?: "无法调用 su（未授予 Root 权限）"
                )
            } finally {
                runCatching { process?.destroy() }
            }
        }
}
