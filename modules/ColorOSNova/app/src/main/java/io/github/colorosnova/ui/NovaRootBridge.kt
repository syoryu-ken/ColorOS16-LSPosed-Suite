package io.github.colorosnova.ui

import android.content.Context
import io.github.colorosnova.core.NovaScopes
import io.github.colorosnova.model.dualwall.EngineState
import io.github.colorosnova.model.dualwall.SlotType
import io.github.colorosnova.model.dualwall.SystemPaths
import io.github.colorosnova.model.dualwall.WallpaperSlot
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Unified Root helper for ColorOSNova:
 *  - Restart SystemUI & Launcher
 *  - Light / Dark mode test toggle
 *  - DualWall state.json & auto-captured wallpaper previews sync
 *  - Unified Log Center (merges system_server engine.log + Logcat "ColorOSNova" with per-module filtering)
 */
object NovaRootBridge {

    private const val TIMEOUT_SEC = 5L

    fun capturedPreviewDir(context: Context): File =
        File(context.filesDir, "nova_captured_previews").apply { mkdirs() }

    fun capturedPreviewFile(context: Context, slot: WallpaperSlot): File =
        File(capturedPreviewDir(context), slot.systemFileName)

    fun readDualWallEngineState(): EngineState? {
        val bytes = execSuBytes("cat ${SystemPaths.STATE_FILE} 2>/dev/null") ?: return null
        if (bytes.isEmpty()) return null
        return EngineState.fromJsonString(bytes.toString(Charsets.UTF_8))
    }

    fun syncCapturedPreviews(context: Context, engineState: EngineState): Int {
        var synced = 0
        for (slot in WallpaperSlot.entries) {
            val captured = engineState.capturedSlots[slot]
            val localFile = capturedPreviewFile(context, slot)
            if (captured == null || captured.type != SlotType.STATIC_SYSTEM) {
                if (localFile.exists()) localFile.delete()
                continue
            }
            val markerFile = File(capturedPreviewDir(context), "${slot.key}.ver")
            val cachedVer = runCatching { markerFile.readText().trim().toLong() }.getOrDefault(-1L)
            if (cachedVer == captured.version && localFile.isFile && localFile.length() > 0L) {
                continue
            }
            val remotePath = "${SystemPaths.NOVA_DIR}/${slot.systemFileName}"
            val imgBytes = execSuBytes("cat '$remotePath' 2>/dev/null")
            if (imgBytes != null && imgBytes.isNotEmpty()) {
                localFile.writeBytes(imgBytes)
                markerFile.writeText(captured.version.toString())
                synced++
            }
        }
        return synced
    }

    fun restartSystemUi(): Boolean {
        val cmd = "pid=\$(pidof com.android.systemui); if [ -n \"\$pid\" ]; then kill -9 \$pid; else killall com.android.systemui || pkill -x com.android.systemui; fi"
        return execSuExitCode(cmd) == 0
    }

    fun restartLauncher(): Boolean {
        return execSuExitCode("am force-stop com.android.launcher || killall com.android.launcher") == 0
    }

    fun toggleDarkMode(targetDark: Boolean): Boolean {
        val modeArg = if (targetDark) "yes" else "no"
        return execSuExitCode("cmd uimode night $modeArg") == 0
    }

    /**
     * Reads unified ColorOSNova diagnostics from Logcat (`ColorOSNova`) and DualWall's persistent file log,
     * optionally filtering by subsystem tag (`DualWall`, `PulseBar`, `EdgeAura`, `GlassDock`, `LiquidNav`, `LockZen`).
     */
    fun readUnifiedLogs(filterSubsystem: String? = null): String {
        val logcatBytes = execSuBytes("logcat -d -v time -s ${NovaScopes.LOG_TAG}:V *:S 2>/dev/null | tail -n 300")
        val dualWallBytes = if (filterSubsystem == null || filterSubsystem == "DualWall") {
            execSuBytes("tail -n 120 ${SystemPaths.LOG_FILE} 2>/dev/null")
        } else {
            null
        }

        if (logcatBytes == null && dualWallBytes == null) {
            return "无法获取 Root 权限读取统一日志，请在 Magisk / KernelSU / APatch 中授予「星辰美学」Root 权限。\n" +
                "（也可直接在 LSPosed 管理器 → 日志 中搜索 ColorOSNova）"
        }

        val sb = StringBuilder()

        if (dualWallBytes != null && dualWallBytes.isNotEmpty()) {
            sb.append("═══ DualWall 持久化引擎日志 (${SystemPaths.LOG_FILE}) ═══\n")
            sb.append(dualWallBytes.toString(Charsets.UTF_8).trimEnd()).append("\n\n")
        }

        val logcatText = logcatBytes?.toString(Charsets.UTF_8).orEmpty()
        val filteredLines = logcatText.lineSequence()
            .filter { line ->
                if (line.isBlank() || line.startsWith("---------")) return@filter false
                if (filterSubsystem == null) {
                    true
                } else {
                    line.contains("[$filterSubsystem]", ignoreCase = true) ||
                        line.contains("[Core]", ignoreCase = true)
                }
            }
            .toList()

        val title = if (filterSubsystem == null) "全部模块" else filterSubsystem
        sb.append("═══ Logcat (${NovaScopes.LOG_TAG} · $title) ═══\n")
        if (filteredLines.isEmpty()) {
            sb.append("暂无 $title 相关 Logcat 输出。\n请确认模块已在 LSPosed 启用并重启对应进程（系统框架需重启手机，SystemUI/桌面可一键重启）。")
        } else {
            sb.append(filteredLines.joinToString("\n"))
        }

        return sb.toString()
    }

    fun clearUnifiedLogs(): Boolean {
        return execSuExitCode("logcat -c") == 0
    }

    private fun execSuExitCode(cmd: String): Int {
        return try {
            val process = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val drainThread = Thread {
                try {
                    val buf = ByteArray(4096)
                    while (process.inputStream.read(buf) != -1) {
                        // Drain combined stdout/stderr so pipe buffer never blocks
                    }
                } catch (_: Throwable) {
                }
            }
            drainThread.start()
            val finished = process.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return -1
            }
            drainThread.join(500L)
            process.exitValue()
        } catch (_: Throwable) {
            -1
        }
    }

    private fun execSuBytes(cmd: String): ByteArray? {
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
                return null
            }
            readerThread.join(1000L)
            if (process.exitValue() != 0 && out.size() == 0) {
                return null
            }
            out.toByteArray()
        } catch (_: Throwable) {
            null
        }
    }
}
