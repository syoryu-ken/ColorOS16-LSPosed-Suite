package io.github.quickflow.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.quickflow.R
import io.github.quickflow.model.PrefKeys
import io.github.quickflow.tiles.PowerMenuActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tab 1 (总览): LSPosed API 102 status + dual scope check + 1-tap requestScope,
 * Master Switch, 6 Pillar Quick-Toggle cards, and Quick Maintenance & Unified Diagnostics.
 */
class OverviewFragment : Fragment(), ServiceBridge.Listener {

    private var bindingUi = false

    private lateinit var tvLsposedBadge: TextView
    private lateinit var tvLsposedDetail: TextView
    private lateinit var tvScopeSystem: TextView
    private lateinit var tvScopeSystemUi: TextView
    private lateinit var btnRequestScopes: MaterialButton

    private lateinit var switchMaster: MaterialSwitch
    private lateinit var switchQuickVolume: MaterialSwitch
    private lateinit var switchQuickStatusBar: MaterialSwitch
    private lateinit var switchQuickFlagSecure: MaterialSwitch
    private lateinit var switchQuickMultiWindow: MaterialSwitch
    private lateinit var switchQuickClipboard: MaterialSwitch
    private lateinit var switchQuickZen: MaterialSwitch

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_overview, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tvLsposedBadge = view.findViewById(R.id.tvLsposedBadge)
        tvLsposedDetail = view.findViewById(R.id.tvLsposedDetail)
        tvScopeSystem = view.findViewById(R.id.tvScopeSystem)
        tvScopeSystemUi = view.findViewById(R.id.tvScopeSystemUi)
        btnRequestScopes = view.findViewById(R.id.btnRequestScopes)

        switchMaster = view.findViewById(R.id.switchMaster)
        switchQuickVolume = view.findViewById(R.id.switchQuickVolume)
        switchQuickStatusBar = view.findViewById(R.id.switchQuickStatusBar)
        switchQuickFlagSecure = view.findViewById(R.id.switchQuickFlagSecure)
        switchQuickMultiWindow = view.findViewById(R.id.switchQuickMultiWindow)
        switchQuickClipboard = view.findViewById(R.id.switchQuickClipboard)
        switchQuickZen = view.findViewById(R.id.switchQuickZen)

        setupListeners(view)
        refreshSettingsUi()
    }

    override fun onStart() {
        super.onStart()
        ServiceBridge.addListener(this)
    }

    override fun onStop() {
        ServiceBridge.removeListener(this)
        super.onStop()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isAdded) {
            refreshSettingsUi()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSettingsUi()
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        if (!isAdded) return
        val ctx = requireContext()

        if (!state.bound) {
            tvLsposedBadge.text = "未激活"
            tvLsposedBadge.setBackgroundResource(R.drawable.bg_pill_warn)
            tvLsposedBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_warn_fg))
            tvLsposedDetail.text = "请在 LSPosed 管理器中启用「灵犀效率」并勾选「系统框架」与「系统界面」"
            setScopeBadge(tvScopeSystem, "系统框架 system: 未连接", ok = false)
            setScopeBadge(tvScopeSystemUi, "SystemUI: 未连接", ok = false)
            btnRequestScopes.visibility = View.GONE
            return
        }

        if (state.allScopesGranted) {
            tvLsposedBadge.text = "运行正常"
            tvLsposedBadge.setBackgroundResource(R.drawable.bg_pill_ok)
            tvLsposedBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_ok_fg))
            btnRequestScopes.visibility = View.GONE
        } else {
            tvLsposedBadge.text = "缺少作用域"
            tvLsposedBadge.setBackgroundResource(R.drawable.bg_pill_warn)
            tvLsposedBadge.setTextColor(ContextCompat.getColor(ctx, R.color.status_warn_fg))
            btnRequestScopes.visibility = View.VISIBLE
        }

        tvLsposedDetail.text =
            "${state.frameworkName} ${state.frameworkVersion} · API ${state.apiVersion} · RemotePreferences 实时同步中"

        setScopeBadge(
            tvScopeSystem,
            if (state.hasSystemScope) "系统框架 system: 已授权" else "系统框架 system: 缺失",
            ok = state.hasSystemScope
        )
        setScopeBadge(
            tvScopeSystemUi,
            if (state.hasSystemUiScope) "SystemUI: 已授权" else "SystemUI: 缺失",
            ok = state.hasSystemUiScope
        )

        refreshSettingsUi()
    }

    private fun setScopeBadge(tv: TextView, text: String, ok: Boolean) {
        val ctx = requireContext()
        tv.text = text
        tv.setBackgroundResource(if (ok) R.drawable.bg_pill_ok else R.drawable.bg_pill_warn)
        tv.setTextColor(ContextCompat.getColor(ctx, if (ok) R.color.status_ok_fg else R.color.status_warn_fg))
    }

    private fun setupListeners(view: View) {
        btnRequestScopes.setOnClickListener {
            ServiceBridge.requestMissingScopes(
                onApproved = { approved ->
                    Toast.makeText(
                        requireContext(),
                        "已授权作用域：${approved.joinToString()}（建议重启 SystemUI 或重启手机生效）",
                        Toast.LENGTH_LONG
                    ).show()
                },
                onFailed = { msg ->
                    Toast.makeText(requireContext(), "作用域申请未完成：$msg", Toast.LENGTH_LONG).show()
                }
            )
        }

        switchMaster.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.MASTER_ENABLED, isChecked)
        }

        switchQuickVolume.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingUi) {
                ServiceBridge.editSettings {
                    putBoolean(PrefKeys.VOL_MUSIC_SKIP_ENABLED, isChecked)
                    putBoolean(PrefKeys.VOL_TORCH_ENABLED, isChecked)
                }
            }
        }

        switchQuickStatusBar.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingUi) {
                ServiceBridge.editSettings {
                    putBoolean(PrefKeys.SB_DOUBLE_TAP_SLEEP_ENABLED, isChecked)
                    putBoolean(PrefKeys.SB_SLIDE_BRIGHTNESS_ENABLED, isChecked)
                }
            }
        }

        switchQuickFlagSecure.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.FLAG_SECURE_BYPASS_ENABLED, isChecked)
        }

        switchQuickMultiWindow.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.MULTI_WINDOW_UNLOCK_ENABLED, isChecked)
        }

        switchQuickClipboard.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.CLIPBOARD_SILENT_ENABLED, isChecked)
        }

        switchQuickZen.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingUi) {
                ServiceBridge.editSettings {
                    putBoolean(PrefKeys.NOTIF_HIDE_ADB_ENABLED, isChecked)
                    putBoolean(PrefKeys.NOTIF_HIDE_BG_OVERLAY_ENABLED, isChecked)
                }
            }
        }

        // Clicking a quick card opens its detail tab
        val nav = activity as? MainActivity
        view.findViewById<View>(R.id.cardQuickPillar1).setOnClickListener { nav?.navigateToTab(R.id.tab_gesture) }
        view.findViewById<View>(R.id.cardQuickPillar2).setOnClickListener { nav?.navigateToTab(R.id.tab_gesture) }
        view.findViewById<View>(R.id.cardQuickPillar3).setOnClickListener { nav?.navigateToTab(R.id.tab_window_zen) }
        view.findViewById<View>(R.id.cardQuickPillar4).setOnClickListener { nav?.navigateToTab(R.id.tab_window_zen) }
        view.findViewById<View>(R.id.cardQuickPillar5).setOnClickListener { nav?.navigateToTab(R.id.tab_window_zen) }
        view.findViewById<View>(R.id.cardQuickPillar6).setOnClickListener { nav?.navigateToTab(R.id.tab_window_zen) }

        view.findViewById<View>(R.id.btnRestartSystemUi).setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("重启 SystemUI")
                .setMessage("将执行 `killall com.android.systemui` 刷新状态栏手势 Hook，约 2 秒后恢复。")
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_confirm_execute) { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            RootBridge.executePowerAction(RootBridge.PowerAction.RESTART_SYSTEMUI)
                        }
                        if (isAdded && !ok) {
                            Toast.makeText(
                                requireContext(),
                                "重启 SystemUI 失败，请确认已授予 Root 权限",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
                .show()
        }

        view.findViewById<View>(R.id.btnOpenPowerMenu).setOnClickListener {
            startActivity(Intent(requireContext(), PowerMenuActivity::class.java))
        }

        view.findViewById<View>(R.id.btnUnifiedLogs).setOnClickListener {
            showUnifiedDiagnosticsDialog()
        }
    }

    private fun refreshSettingsUi() {
        if (!::switchMaster.isInitialized) return
        val s = ServiceBridge.readSettings()
        bindingUi = true
        try {
            switchMaster.isChecked = s.masterEnabled
            switchQuickVolume.isChecked = s.volMusicSkipEnabled || s.volTorchEnabled
            switchQuickStatusBar.isChecked = s.sbDoubleTapSleepEnabled || s.sbSlideBrightnessEnabled
            switchQuickFlagSecure.isChecked = s.flagSecureBypassEnabled
            switchQuickMultiWindow.isChecked = s.multiWindowUnlockEnabled
            switchQuickClipboard.isChecked = s.clipboardSilentEnabled
            switchQuickZen.isChecked = s.notifHideAdbEnabled ||
                s.notifHideImeEnabled ||
                s.notifHideBgOverlayEnabled ||
                s.notifKeywordFilterEnabled
        } finally {
            bindingUi = false
        }
    }

    private fun showUnifiedDiagnosticsDialog() {
        val ctx = requireContext()
        val scroll = ScrollView(ctx)
        val tv = TextView(ctx).apply {
            setPadding(44, 28, 44, 28)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = "正在通过 Root 读取 logcat 与 engine.log…"
        }
        scroll.addView(tv)

        val loadLogs: () -> Unit = {
            tv.text = "正在刷新统一诊断日志…"
            viewLifecycleOwner.lifecycleScope.launch {
                val content = withContext(Dispatchers.IO) {
                    RootBridge.readUnifiedDiagnostics()
                }
                if (isAdded) {
                    tv.text = content
                }
            }
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("统一日志诊断")
            .setView(scroll)
            .setNeutralButton(R.string.action_copy) { _, _ ->
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("QuickFlowLogs", tv.text))
                Toast.makeText(ctx, "诊断日志已复制到剪贴板", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_refresh, null)
            .setPositiveButton("关闭", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                loadLogs()
            }
        }
        dialog.show()
        loadLogs()
    }
}
