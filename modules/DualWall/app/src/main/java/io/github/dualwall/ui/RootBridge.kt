package io.github.dualwall.ui

import android.content.Context
import io.github.dualwall.model.EngineState
import io.github.dualwall.model.SlotType
import io.github.dualwall.model.SystemPaths
import io.github.dualwall.model.WallpaperSlot
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root helper used strictly inside the Module Manager UI to:
 * 1) Read system_server's /data/system/users/0/dualwall/state.json and engine.log
 * 2) Stream auto-captured wallpaper previews into the App's own cache directory (avoiding SELinux chown issues)
 * 3) Offer a convenient 1-tap Light/Dark test toggle via `cmd uimode night yes/no`.
 */
object RootBridge {

    private const val TIMEOUT_SEC = 5L

    fun capturedPreviewDir(context: Context): File =
        File(context.filesDir, "captured_previews").apply { mkdirs() }

    fun capturedPreviewFile(context: Context, slot: WallpaperSlot): File =
        File(capturedPreviewDir(context), slot.systemFileName)

    fun readEngineState(): EngineState? {
        val bytes = execSuBytes("cat ${SystemPaths.STATE_FILE} 2>/dev/null") ?: return null
        if (bytes.isEmpty()) return null
        return EngineState.fromJsonString(bytes.toString(Charsets.UTF_8))
    }

    /**
     * Streams any auto-captured static wallpaper snapshots from /data/system/users/0/dualwall/
     * into the App's private filesDir so the UI can display crisp thumbnails.
     */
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
            val remotePath = "${SystemPaths.DUALWALL_DIR}/${slot.systemFileName}"
            val imgBytes = execSuBytes("cat '$remotePath' 2>/dev/null")
            if (imgBytes != null && imgBytes.isNotEmpty()) {
                localFile.writeBytes(imgBytes)
                markerFile.writeText(captured.version.toString())
                synced++
            }
        }
        return synced
    }

    fun readEngineLog(): String {
        val bytes = execSuBytes("tail -n 180 ${SystemPaths.LOG_FILE} 2>/dev/null")
        if (bytes == null) {
            return "无法获取 Root 权限读取日志，请在 Magisk / KernelSU / APatch 中授予本应用 Root 权限。\n（也可在 LSPosed 管理器 → 日志 中直接查看 DualWallEngine 日志）"
        }
        if (bytes.isEmpty()) {
            return "暂无引擎日志（${SystemPaths.LOG_FILE} 尚未生成）。\n请确认已在 LSPosed 中启用模块（作用域：系统框架）并重启手机。"
        }
        return bytes.toString(Charsets.UTF_8)
    }

    fun toggleDarkMode(targetDark: Boolean): Boolean {
        val modeArg = if (targetDark) "yes" else "no"
        val res = execSuBytes("cmd uimode night $modeArg 2>&1")
        return res != null
    }

    private fun execSuBytes(cmd: String): ByteArray? {
        return try {
            val process = ProcessBuilder("su", "-c", cmd).start()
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
