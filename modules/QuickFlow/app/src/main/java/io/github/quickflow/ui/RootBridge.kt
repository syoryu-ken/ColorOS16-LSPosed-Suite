package io.github.quickflow.ui

import io.github.quickflow.model.SystemPaths
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Lightweight Root bridge used strictly inside the QuickFlow UI & Power Menu for:
 *  1. Unified diagnostic logs (both `logcat -d -s QuickFlow` and `/data/system/users/0/quickflow/engine.log`)
 *  2. Reading & clearing `/data/system/users/0/quickflow/blocked.log`
 *  3. Executing 1-tap Root power actions (restart SystemUI, Launcher, Soft Reboot, Reboot, Recovery, Bootloader)
 */
object RootBridge {

    enum class PowerAction(val label: String, val command: String) {
        RESTART_SYSTEMUI("重启 SystemUI", "killall com.android.systemui"),
        RESTART_LAUNCHER("重启桌面", "killall com.android.launcher || killall com.oppo.launcher"),
        SOFT_REBOOT("软重启 (Zygote)", "setprop ctl.restart zygote"),
        REBOOT("重启手机", "reboot"),
        REBOOT_RECOVERY("进入 Recovery", "reboot recovery"),
        REBOOT_BOOTLOADER("进入 Bootloader / Fastboot", "reboot bootloader")
    }

    private const val TIMEOUT_SEC = 6L

    fun executePowerAction(action: PowerAction): Boolean {
        val result = execSu(action.command)
        return result.success
    }

    fun readUnifiedDiagnostics(): String {
        val sb = StringBuilder()

        val engineRes = execSu("tail -n 140 ${SystemPaths.ENGINE_LOG_FILE} 2>/dev/null")
        sb.append("═══ system_server 持久化引擎日志 (engine.log) ═══\n")
        when {
            !engineRes.rootAvailable -> {
                sb.append("未获取到 Root 权限，请在 Magisk / KernelSU / APatch 中授权本应用。\n")
            }
            engineRes.output.isBlank() -> {
                sb.append("暂无 engine.log（请确认已在 LSPosed 勾选「系统框架」并重启手机）。\n")
            }
            else -> {
                sb.append(engineRes.output.trimEnd()).append('\n')
            }
        }

        sb.append("\n═══ 实时 Logcat (QuickFlow — 含 SystemUI) ═══\n")
        val logcatRes = execSu("logcat -d -t 120 -v time -s QuickFlow:V QuickFlowModule:V 2>/dev/null")
        when {
            !logcatRes.rootAvailable -> {
                sb.append("无法读取系统 logcat（需要 Root 权限；您也可以在 LSPosed 管理器 → 日志 中查看）。\n")
            }
            logcatRes.output.isBlank() -> {
                sb.append("当前 logcat 缓冲区暂无 QuickFlow 输出。\n")
            }
            else -> {
                sb.append(logcatRes.output.trimEnd()).append('\n')
            }
        }

        return sb.toString()
    }

    fun readBlockedNotificationsLog(): String {
        val res = execSu("cat ${SystemPaths.BLOCKED_LOG_FILE} 2>/dev/null")
        if (!res.rootAvailable) {
            return "无法获取 Root 权限读取拦截记录，请在 Magisk / KernelSU / APatch 中授予 Root 权限。"
        }
        if (res.output.isBlank()) {
            return "暂无已拦截的通知记录。\n启用通知过滤规则后，最近 30 条被拦截的通知将自动记录于此。"
        }
        return res.output.lines()
            .filter { it.isNotBlank() }
            .reversed()
            .joinToString("\n")
    }

    fun clearBlockedNotificationsLog(): Boolean {
        val res = execSu("rm -f ${SystemPaths.BLOCKED_LOG_FILE}")
        return res.rootAvailable
    }

    private data class SuResult(
        val rootAvailable: Boolean,
        val success: Boolean,
        val output: String
    )

    private fun execSu(cmd: String): SuResult {
        return try {
            val process = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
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
                return SuResult(rootAvailable = true, success = false, output = "")
            }
            readerThread.join(1000L)
            val text = out.toString(Charsets.UTF_8)
            val exit = process.exitValue()
            val denied = exit != 0 && (text.contains("Permission denied", ignoreCase = true) ||
                text.contains("not found", ignoreCase = true))
            SuResult(
                rootAvailable = !denied,
                success = exit == 0,
                output = text
            )
        } catch (_: Throwable) {
            SuResult(rootAvailable = false, success = false, output = "")
        }
    }
}
