package io.github.netpulse.bridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Lightweight, timeout-bounded root shell helper for optional SystemUI soft-restart.
 */
object RootBridge {

    private const val TIMEOUT_SECONDS = 5L

    data class ShellResult(
        val success: Boolean,
        val exitCode: Int,
        val output: String
    )

    suspend fun hasRootAccess(): Boolean = withContext(Dispatchers.IO) {
        val result = execSu("id")
        result.success && result.output.contains("uid=0")
    }

    /**
     * Soft-restarts `com.android.systemui` via `su` so LSPosed reloads SystemUI hooks cleanly.
     */
    suspend fun restartSystemUi(): ShellResult = withContext(Dispatchers.IO) {
        execSu("killall com.android.systemui || pkill -x com.android.systemui || pkill -f '^com\\.android\\.systemui$'")
    }

    private fun execSu(command: String): ShellResult {
        var process: Process? = null
        return try {
            process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()

            val completed = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                return ShellResult(success = false, exitCode = -1, output = "Root command timed out")
            }

            val out = BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                reader.readText().trim()
            }
            val code = process.exitValue()
            ShellResult(success = (code == 0), exitCode = code, output = out)
        } catch (t: Throwable) {
            ShellResult(success = false, exitCode = -1, output = t.message ?: "su unavailable")
        } finally {
            runCatching { process?.destroy() }
        }
    }
}
