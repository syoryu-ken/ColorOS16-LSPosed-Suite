package io.github.snapboost.ui

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import io.github.snapboost.BuildConfig
import io.github.snapboost.R
import io.github.snapboost.bridge.RootBridge
import io.github.snapboost.bridge.ServiceBridge
import io.github.snapboost.bridge.ServiceSnapshot
import io.github.snapboost.model.AutoCleanDelay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var rootContent: View
    private lateinit var toolbar: MaterialToolbar

    private lateinit var cardStatus: MaterialCardView
    private lateinit var ivStatusIcon: ImageView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvFrameworkInfo: TextView
    private lateinit var tvStatusDesc: TextView
    private lateinit var tvScopeSystem: TextView
    private lateinit var tvScopeSystemUi: TextView
    private lateinit var btnRequestScopes: MaterialButton
    private lateinit var switchMasterEnabled: MaterialSwitch

    private lateinit var switchAutoCopy: MaterialSwitch
    private lateinit var switchSilenceShutter: MaterialSwitch
    private lateinit var switchHapticTick: MaterialSwitch
    private lateinit var rowAutoClean: View
    private lateinit var tvAutoCleanSummary: TextView
    private lateinit var tvAutoCleanChip: TextView
    private lateinit var btnRestartSystemUi: MaterialButton

    private lateinit var switchShareFilter: MaterialSwitch
    private lateinit var tvShareBlacklistCount: TextView
    private lateinit var tvSharePinnedCount: TextView
    private lateinit var btnManageShareApps: MaterialButton
    private lateinit var btnTestShare: MaterialButton

    private lateinit var switchVerboseLog: MaterialSwitch
    private lateinit var switchHideLauncher: MaterialSwitch
    private lateinit var tvFooterInfo: TextView

    private var isBinding = false
    private var currentAutoCleanSec = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupListeners()
        observeServiceState()
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshSnapshot()
        updateHideLauncherSwitchState()
    }

    private fun bindViews() {
        rootContent = findViewById(android.R.id.content)
        toolbar = findViewById(R.id.toolbar)

        cardStatus = findViewById(R.id.cardStatus)
        ivStatusIcon = findViewById(R.id.ivStatusIcon)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvFrameworkInfo = findViewById(R.id.tvFrameworkInfo)
        tvStatusDesc = findViewById(R.id.tvStatusDesc)
        tvScopeSystem = findViewById(R.id.tvScopeSystem)
        tvScopeSystemUi = findViewById(R.id.tvScopeSystemUi)
        btnRequestScopes = findViewById(R.id.btnRequestScopes)
        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)

        switchAutoCopy = findViewById(R.id.switchAutoCopy)
        switchSilenceShutter = findViewById(R.id.switchSilenceShutter)
        switchHapticTick = findViewById(R.id.switchHapticTick)
        rowAutoClean = findViewById(R.id.rowAutoClean)
        tvAutoCleanSummary = findViewById(R.id.tvAutoCleanSummary)
        tvAutoCleanChip = findViewById(R.id.tvAutoCleanChip)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)

        switchShareFilter = findViewById(R.id.switchShareFilter)
        tvShareBlacklistCount = findViewById(R.id.tvShareBlacklistCount)
        tvSharePinnedCount = findViewById(R.id.tvSharePinnedCount)
        btnManageShareApps = findViewById(R.id.btnManageShareApps)
        btnTestShare = findViewById(R.id.btnTestShare)

        switchVerboseLog = findViewById(R.id.switchVerboseLog)
        switchHideLauncher = findViewById(R.id.switchHideLauncher)
        tvFooterInfo = findViewById(R.id.tvFooterInfo)

        tvFooterInfo.text = "SnapBoost v${BuildConfig.VERSION_NAME} · LSPosed API 102 · Dual-Scope"
    }

    private fun setupListeners() {
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_refresh -> {
                    ServiceBridge.refreshSnapshot()
                    showSnack("已刷新 LSPosed 双作用域状态")
                    true
                }
                R.id.action_view_logs -> {
                    showDiagnosticLogsDialog()
                    true
                }
                else -> false
            }
        }

        btnRequestScopes.setOnClickListener {
            ServiceBridge.requestMissingScopes { approved, error ->
                if (error != null) {
                    showSnack("作用域请求失败：$error")
                } else if (approved.isNotEmpty()) {
                    showSnack("已授权作用域：${approved.joinToString(", ")}")
                } else {
                    showSnack("所有必需作用域均已勾选")
                }
            }
        }

        switchMasterEnabled.setOnCheckedChangeListener { _, checked ->
            if (isBinding) return@setOnCheckedChangeListener
            ServiceBridge.updateConfig { it.copy(enabled = checked) }
        }

        switchAutoCopy.setOnCheckedChangeListener { _, checked ->
            if (isBinding) return@setOnCheckedChangeListener
            ServiceBridge.updateConfig { it.copy(screenshotAutoCopy = checked) }
        }

        switchSilenceShutter.setOnCheckedChangeListener { _, checked ->
            if (isBinding) return@setOnCheckedChangeListener
            ServiceBridge.updateConfig { it.copy(screenshotSilenceShutter = checked) }
        }

        switchHapticTick.setOnCheckedChangeListener { _, checked ->
            if (isBinding) return@setOnCheckedChangeListener
            ServiceBridge.updateConfig { it.copy(screenshotHapticTick = checked) }
        }

        rowAutoClean.setOnClickListener {
            showAutoCleanDelayPicker()
        }

        btnRestartSystemUi.setOnClickListener {
            confirmRestartSystemUi()
        }

        switchShareFilter.setOnCheckedChangeListener { _, checked ->
            if (isBinding) return@setOnCheckedChangeListener
            ServiceBridge.updateConfig { it.copy(shareFilterEnabled = checked) }
        }

        btnManageShareApps.setOnClickListener {
            startActivity(Intent(this, ShareManagerActivity::class.java))
        }

        btnTestShare.setOnClickListener {
            launchTestShareSheet()
        }

        switchVerboseLog.setOnCheckedChangeListener { _, checked ->
            if (isBinding) return@setOnCheckedChangeListener
            ServiceBridge.updateConfig { it.copy(verboseLog = checked) }
        }

        switchHideLauncher.setOnCheckedChangeListener { _, checked ->
            if (isBinding) return@setOnCheckedChangeListener
            setLauncherAliasHidden(checked)
        }
    }

    private fun observeServiceState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceBridge.snapshot.collect { snap ->
                    renderSnapshot(snap)
                }
            }
        }
    }

    private fun renderSnapshot(snap: ServiceSnapshot) {
        isBinding = true
        try {
            renderStatusCard(snap)

            val cfg = snap.config
            currentAutoCleanSec = cfg.screenshotAutoCleanSec

            switchMasterEnabled.isChecked = cfg.enabled
            switchAutoCopy.isChecked = cfg.screenshotAutoCopy
            switchSilenceShutter.isChecked = cfg.screenshotSilenceShutter
            switchHapticTick.isChecked = cfg.screenshotHapticTick
            switchShareFilter.isChecked = cfg.shareFilterEnabled
            switchVerboseLog.isChecked = cfg.verboseLog

            val delay = AutoCleanDelay.fromSeconds(cfg.screenshotAutoCleanSec)
            tvAutoCleanSummary.text = delay.labelZh
            tvAutoCleanChip.text = delay.shortLabelZh

            tvShareBlacklistCount.text = "已屏蔽 ${cfg.shareBlacklist.size} 个应用"
            tvShareBlacklistCount.backgroundTintList = ColorStateList.valueOf(colorOf(R.color.badge_block_bg))
            tvSharePinnedCount.text = "已置顶 ${cfg.sharePinned.size} 个应用"
            tvSharePinnedCount.backgroundTintList = ColorStateList.valueOf(colorOf(R.color.badge_pin_bg))

            val controlsEnabled = cfg.enabled
            switchAutoCopy.isEnabled = controlsEnabled
            switchSilenceShutter.isEnabled = controlsEnabled
            switchHapticTick.isEnabled = controlsEnabled
            rowAutoClean.isEnabled = controlsEnabled && cfg.screenshotAutoCopy
            rowAutoClean.alpha = if (controlsEnabled && cfg.screenshotAutoCopy) 1f else 0.5f
            switchShareFilter.isEnabled = controlsEnabled
        } finally {
            isBinding = false
        }
    }

    private fun renderStatusCard(snap: ServiceSnapshot) {
        when {
            snap.allRequiredScopesActive -> {
                styleStatusCard(
                    bgRes = R.color.status_active_bg,
                    fgRes = R.color.status_active_fg,
                    strokeRes = R.color.status_active_stroke,
                    iconRes = R.drawable.ic_shield_check,
                    title = getString(R.string.status_active_title),
                    desc = getString(R.string.status_active_desc)
                )
                btnRequestScopes.visibility = View.GONE
            }
            snap.connected -> {
                styleStatusCard(
                    bgRes = R.color.status_warn_bg,
                    fgRes = R.color.status_warn_fg,
                    strokeRes = R.color.status_warn_stroke,
                    iconRes = R.drawable.ic_warning,
                    title = getString(R.string.status_partial_title),
                    desc = getString(R.string.status_partial_desc)
                )
                btnRequestScopes.visibility = View.VISIBLE
            }
            else -> {
                styleStatusCard(
                    bgRes = R.color.status_inactive_bg,
                    fgRes = R.color.status_inactive_fg,
                    strokeRes = R.color.status_inactive_stroke,
                    iconRes = R.drawable.ic_warning,
                    title = getString(R.string.status_inactive_title),
                    desc = getString(R.string.status_inactive_desc)
                )
                btnRequestScopes.visibility = View.GONE
            }
        }

        if (snap.connected) {
            val targetSuffix = if (snap.runningTargetCount > 0) " · 运行目标 ${snap.runningTargetCount}" else ""
            tvFrameworkInfo.text =
                "${snap.frameworkName} ${snap.frameworkVersion} · API ${snap.apiVersion}$targetSuffix"
            tvFrameworkInfo.visibility = View.VISIBLE
        } else {
            tvFrameworkInfo.visibility = View.GONE
        }

        styleScopePill(
            pill = tvScopeSystem,
            active = snap.systemScopeActive,
            text = getString(if (snap.systemScopeActive) R.string.scope_system_ok else R.string.scope_system_missing)
        )
        styleScopePill(
            pill = tvScopeSystemUi,
            active = snap.systemUiScopeActive,
            text = getString(if (snap.systemUiScopeActive) R.string.scope_systemui_ok else R.string.scope_systemui_missing)
        )
    }

    private fun styleStatusCard(
        @ColorRes bgRes: Int,
        @ColorRes fgRes: Int,
        @ColorRes strokeRes: Int,
        iconRes: Int,
        title: String,
        desc: String
    ) {
        val fgColor = colorOf(fgRes)
        cardStatus.setCardBackgroundColor(colorOf(bgRes))
        cardStatus.strokeColor = colorOf(strokeRes)
        ivStatusIcon.setImageResource(iconRes)
        ivStatusIcon.imageTintList = ColorStateList.valueOf(fgColor)
        tvStatusTitle.text = title
        tvStatusTitle.setTextColor(fgColor)
        tvStatusDesc.text = desc
    }

    private fun styleScopePill(pill: TextView, active: Boolean, text: String) {
        pill.text = text
        val bg = colorOf(if (active) R.color.status_active_bg else R.color.surface_variant)
        val fg = colorOf(if (active) R.color.status_active_fg else R.color.text_secondary)
        pill.backgroundTintList = ColorStateList.valueOf(bg)
        pill.setTextColor(fg)
    }

    private fun showAutoCleanDelayPicker() {
        val entries = AutoCleanDelay.entries
        val labels = entries.map { it.labelZh }.toTypedArray()
        val selectedIndex = entries.indexOfFirst { it.seconds == currentAutoCleanSec }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pref_auto_clean_dialog_title)
            .setSingleChoiceItems(labels, selectedIndex) { dialog, which ->
                val chosen = entries[which]
                ServiceBridge.updateConfig { it.copy(screenshotAutoCleanSec = chosen.seconds) }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmRestartSystemUi() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.restart_systemui_confirm_title)
            .setMessage(R.string.restart_systemui_confirm_msg)
            .setPositiveButton(R.string.confirm) { _, _ ->
                lifecycleScope.launch {
                    val result = RootBridge.restartSystemUi()
                    if (result.success) {
                        showSnack("已发送 SystemUI 重启指令")
                    } else {
                        val reason = result.stderr.ifBlank { "未授予 Root 权限" }
                        showSnack("重启失败：$reason")
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun launchTestShareSheet() {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, getString(R.string.test_share_payload))
        }
        val chooser = Intent.createChooser(sendIntent, getString(R.string.test_share_chooser_title))
        runCatching { startActivity(chooser) }
            .onFailure { err -> showSnack("无法打开系统分享面板：${err.message}") }
    }

    private fun showDiagnosticLogsDialog() {
        val snap = ServiceBridge.snapshot.value
        val header = buildString {
            appendLine("=== SnapBoost 运行诊断 ===")
            appendLine("LSPosed 已连接: ${snap.connected}")
            if (snap.connected) {
                appendLine("框架: ${snap.frameworkName} ${snap.frameworkVersion} (API ${snap.apiVersion})")
                appendLine("已激活作用域: ${snap.activeScopes.joinToString(", ").ifBlank { "(无)" }}")
                if (snap.runningProcesses.isNotEmpty()) {
                    appendLine("运行中目标: ${snap.runningProcesses.joinToString(", ")}")
                }
            }
            appendLine("黑名单数量: ${snap.config.shareBlacklist.size} | 置顶数量: ${snap.config.sharePinned.size}")
            appendLine()
            appendLine("--- Logcat (Root) ---")
        }

        lifecycleScope.launch {
            val result = RootBridge.readRecentSnapBoostLogs(80)
            val body = when {
                result.success && result.stdout.isNotBlank() -> header + result.stdout
                result.success -> header + getString(R.string.logs_empty)
                else -> header + "${getString(R.string.logs_empty)}\n(${result.stderr})"
            }
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(R.string.logs_dialog_title)
                .setMessage(body)
                .setPositiveButton(R.string.close, null)
                .show()
        }
    }

    private fun updateHideLauncherSwitchState() {
        val aliasComponent = ComponentName(this, "$packageName.MainActivityLauncher")
        val state = packageManager.getComponentEnabledSetting(aliasComponent)
        val hidden = state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        isBinding = true
        switchHideLauncher.isChecked = hidden
        isBinding = false
    }

    private fun setLauncherAliasHidden(hide: Boolean) {
        val aliasComponent = ComponentName(this, "$packageName.MainActivityLauncher")
        val newState = if (hide) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        runCatching {
            packageManager.setComponentEnabledSetting(
                aliasComponent,
                newState,
                PackageManager.DONT_KILL_APP
            )
            showSnack(if (hide) "已隐藏桌面图标（可从 LSPosed 管理器打开）" else "已恢复桌面应用图标")
        }.onFailure { err ->
            showSnack("切换图标状态失败：${err.message}")
            updateHideLauncherSwitchState()
        }
    }

    private fun colorOf(@ColorRes resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun showSnack(message: String) {
        Snackbar.make(rootContent, message, Snackbar.LENGTH_SHORT).show()
    }
}
