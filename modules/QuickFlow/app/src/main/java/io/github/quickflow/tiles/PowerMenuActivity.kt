package io.github.quickflow.tiles

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.quickflow.R
import io.github.quickflow.ui.RootBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Crisp translucent Material 3 dialog Activity launched by [PowerMenuTileService] or Main UI,
 * providing 6 safety-confirmed Root power actions.
 */
class PowerMenuActivity : AppCompatActivity() {

    private data class PowerItem(
        val viewId: Int,
        val action: RootBridge.PowerAction,
        val confirmMessage: String
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_power_menu)

        findViewById<View>(R.id.powerMenuBackdrop).setOnClickListener { finish() }
        findViewById<View>(R.id.btnClosePowerMenu).setOnClickListener { finish() }

        val items = listOf(
            PowerItem(
                R.id.btnPowerSystemUi,
                RootBridge.PowerAction.RESTART_SYSTEMUI,
                "将立即重启系统界面 (SystemUI)，用于刷新状态栏手势 Hook，约 2 秒恢复。"
            ),
            PowerItem(
                R.id.btnPowerLauncher,
                RootBridge.PowerAction.RESTART_LAUNCHER,
                "将重启桌面启动器 (Launcher)，桌面图标会短暂重新加载。"
            ),
            PowerItem(
                R.id.btnPowerSoftReboot,
                RootBridge.PowerAction.SOFT_REBOOT,
                "将执行软重启 (restart zygote)，比完整重启更快，但会关闭所有正在运行的应用。"
            ),
            PowerItem(
                R.id.btnPowerReboot,
                RootBridge.PowerAction.REBOOT,
                "确定要立即完整重启手机吗？"
            ),
            PowerItem(
                R.id.btnPowerRecovery,
                RootBridge.PowerAction.REBOOT_RECOVERY,
                "确定要重启并进入 Recovery 恢复模式吗？"
            ),
            PowerItem(
                R.id.btnPowerBootloader,
                RootBridge.PowerAction.REBOOT_BOOTLOADER,
                "确定要重启并进入 Bootloader / Fastboot 模式吗？"
            )
        )

        for (item in items) {
            findViewById<View>(item.viewId).setOnClickListener {
                confirmAndExecute(item)
            }
        }
    }

    private fun confirmAndExecute(item: PowerItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(item.action.label)
            .setMessage(item.confirmMessage)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_confirm_execute) { _, _ ->
                executeAction(item.action)
            }
            .show()
    }

    private fun executeAction(action: RootBridge.PowerAction) {
        Toast.makeText(this, "正在执行：${action.label}…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                RootBridge.executePowerAction(action)
            }
            if (!ok) {
                Toast.makeText(
                    this@PowerMenuActivity,
                    "执行失败：请确认已在 Magisk / KernelSU / APatch 中授予 Root 权限",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                finish()
            }
        }
    }
}
