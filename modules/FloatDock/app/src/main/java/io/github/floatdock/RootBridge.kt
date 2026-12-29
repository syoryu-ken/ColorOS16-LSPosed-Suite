package io.github.floatdock

import io.github.floatdock.model.PrefKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Safe, non-blocking root shell helper for optional SystemUI soft-restart after enabling
 * or updating the FloatDock LSPosed module.
 */
object RootBridge {

    private const val DEFAULT_TIMEOUT_SEC = 5L

    data class CommandResult(
        val success: Boolean,
        val exitCode: Int,
        val output: String
    )

    suspend fun hasRootAccess(): Boolean = withContext(Dispatchers.IO) {
        val res = runSuCommand("id")
        res.success && res.output.contains("uid=0")
    }

    suspend fun restartSystemUi(): CommandResult = withContext(Dispatchers.IO) {
        val pkg = PrefKeys.TARGET_PACKAGE
        // Try pidof + kill first (minimal, works across toybox/busybox/ColorOS), fallback to pkill/killall
        val script = "PID=\$(pidof $pkg 2>/dev/null); " +
            "if [ -n \"\$PID\" ]; then kill \$PID; " +
            "elif command -v killall >/dev/null 2>&1; then killall $pkg; " +
            "else pkill -f $pkg; fi"
        runSuCommand(script)
    }

    private fun runSuCommand(command: String, timeoutSec: Long = DEFAULT_TIMEOUT_SEC): CommandResult {
        var process: Process? = null
        return try {
            process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()

            val outputBuilder = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            if (outputBuilder.isNotEmpty()) outputBuilder.append('\n')
                            outputBuilder.append(line)
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return CommandResult(
                    success = false,
                    exitCode = -1,
                    output = "Root 命令执行超时"
                )
            }
            readerThread.join(500L)
            val exitCode = process.exitValue()
            CommandResult(
                success = exitCode == 0,
                exitCode = exitCode,
                output = outputBuilder.toString().trim()
            )
        } catch (t: Throwable) {
            CommandResult(
                success = false,
                exitCode = -1,
                output = t.message ?: "无法调用 su（未授予 Root 权限）"
            )
        } finally {
            runCatching { process?.destroy() }
        }
    }
}
