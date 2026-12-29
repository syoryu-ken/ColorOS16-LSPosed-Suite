package io.github.lockzen.ui

import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root helper for Module Manager diagnostics and 1-tap SystemUI restart.
 */
object RootBridge {

    private const val TIMEOUT_SEC = 6L

    fun restartSystemUi(): Boolean {
        val out = execSuBytes("pkill -f com.android.systemui || killall com.android.systemui")
        return out != null
    }

    fun readLockZenLogcat(): String {
        val suBytes = execSuBytes("logcat -d -v time -s LockZen")
        if (suBytes == null) {
            return "无法获取 Root 权限读取系统日志。\n" +
                "请在 Magisk / KernelSU / APatch 中授予 LockZen Root 权限，\n" +
                "或直接在 LSPosed 管理器 → 日志 中筛选「LockZen」查看。"
        }
        val text = suBytes.toString(Charsets.UTF_8).trim()
        if (text.isEmpty() || text.lines().size <= 1) {
            return "暂无 LockZen 运行日志。\n" +
                "请确认已在 LSPosed 中启用模块、勾选「系统界面 (com.android.systemui)」作用域，并重启一次 SystemUI。"
        }
        return text
    }

    fun clearLogcat(): Boolean = execSuBytes("logcat -c") != null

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
