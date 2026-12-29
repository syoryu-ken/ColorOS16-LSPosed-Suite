package io.github.keyforge.ui

import android.content.Context
import android.content.Intent
import io.github.keyforge.model.EngineTelemetry
import io.github.keyforge.model.KeyAction
import io.github.keyforge.model.PrefKeys
import io.github.keyforge.model.TriggerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

data class RootDiagnostics(
    val hasRoot: Boolean,
    val telemetry: EngineTelemetry?,
    val logTail: String,
    val error: String = ""
)

/**
 * Optional root shell helper strictly for reading `/data/system/keyforge/` diagnostics,
 * clearing engine logs, or restarting SystemUI on demand. Normal KeyForge operation uses
 * LSPosed API 102 RemotePreferences without requiring root shell calls.
 */
object RootBridge {

    private const val TIMEOUT_SECONDS = 4L

    suspend fun loadDiagnostics(): RootDiagnostics = withContext(Dispatchers.IO) {
        val idResult = execRoot("id -u")
        if (!idResult.success || idResult.stdout.trim() != "0") {
            return@withContext RootDiagnostics(
                hasRoot = false,
                telemetry = null,
                logTail = "",
                error = "未获取到 Root 权限（普通按键配置同步无需 Root，仅读取 system_server 日志需要）"
            )
        }

        val stateRaw = execRoot("cat '${PrefKeys.SYSTEM_STATE_PATH}' 2>/dev/null").stdout
        val telemetry = EngineTelemetry.fromJsonString(stateRaw)
        val logRaw = execRoot("tail -n 60 '${PrefKeys.SYSTEM_LOG_PATH}' 2>/dev/null").stdout.trim()

        RootDiagnostics(
            hasRoot = true,
            telemetry = telemetry,
            logTail = logRaw
        )
    }

    suspend fun clearEngineLog(): Boolean = withContext(Dispatchers.IO) {
        execRoot(": > '${PrefKeys.SYSTEM_LOG_PATH}' 2>/dev/null").success
    }

    suspend fun restartSystemUi(): Boolean = withContext(Dispatchers.IO) {
        execRoot("pkill -f com.android.systemui || killall com.android.systemui").success
    }

    fun sendPreviewHudBroadcast(
        context: Context,
        title: String,
        subtitle: String,
        triggerType: TriggerType,
        action: KeyAction,
        success: Boolean = true
    ): Boolean {
        return runCatching {
            val intent = Intent(PrefKeys.ACTION_KEY_FEEDBACK).apply {
                setPackage(PrefKeys.SCOPE_SYSTEMUI)
                putExtra(PrefKeys.EXTRA_TITLE, title)
                putExtra(PrefKeys.EXTRA_SUBTITLE, subtitle)
                putExtra(PrefKeys.EXTRA_TRIGGER_TYPE, triggerType.key)
                putExtra(PrefKeys.EXTRA_ACTION_ID, action.key)
                putExtra(PrefKeys.EXTRA_SUCCESS, success)
            }
            context.sendBroadcast(intent)
            true
        }.getOrDefault(false)
    }

    private data class ShellResult(
        val success: Boolean,
        val stdout: String,
        val stderr: String
    )

    private fun execRoot(command: String): ShellResult {
        var process: Process? = null
        return try {
            process = ProcessBuilder("su", "-c", command).start()
            val finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return ShellResult(false, "", "timeout")
            }
            val stdout = process.inputStream.bufferedReader().use { it.readText() }
            val stderr = process.errorStream.bufferedReader().use { it.readText() }
            ShellResult(process.exitValue() == 0, stdout, stderr)
        } catch (t: Throwable) {
            ShellResult(false, "", t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { process?.destroy() }
        }
    }
}
