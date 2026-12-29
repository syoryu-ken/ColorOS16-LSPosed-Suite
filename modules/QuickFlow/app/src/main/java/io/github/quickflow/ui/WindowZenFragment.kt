package io.github.quickflow.ui

import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.quickflow.R
import io.github.quickflow.model.FlagSecureMode
import io.github.quickflow.model.NotificationFilterEngine
import io.github.quickflow.model.PackageFilterRules
import io.github.quickflow.model.PrefKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tab 3 (窗口净化): FLAG_SECURE bypass (with Global/Whitelist/Blacklist package rules),
 * MultiWindow/Freeform unlock, Silent Clipboard, Zen Notification Filtering + Blocked Log Viewer,
 * No-Wake on Charge, and 180° Upside-Down Rotation.
 */
class WindowZenFragment : Fragment() {

    private var bindingUi = false

    private lateinit var switchFlagSecure: MaterialSwitch
    private lateinit var chipGroupFlagSecureMode: ChipGroup
    private lateinit var tvFlagSecureRulesSummary: TextView

    private lateinit var switchMultiWindow: MaterialSwitch
    private lateinit var switchClipboardSilent: MaterialSwitch

    private lateinit var switchHideAdbNotif: MaterialSwitch
    private lateinit var switchHideImeNotif: MaterialSwitch
    private lateinit var switchHideBgOverlayNotif: MaterialSwitch
    private lateinit var switchKeywordFilter: MaterialSwitch
    private lateinit var tvKeywordRulesSummary: TextView

    private lateinit var switchNoWakeCharge: MaterialSwitch
    private lateinit var switchUnlock180: MaterialSwitch

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_window_zen, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        switchFlagSecure = view.findViewById(R.id.switchFlagSecure)
        chipGroupFlagSecureMode = view.findViewById(R.id.chipGroupFlagSecureMode)
        tvFlagSecureRulesSummary = view.findViewById(R.id.tvFlagSecureRulesSummary)

        switchMultiWindow = view.findViewById(R.id.switchMultiWindow)
        switchClipboardSilent = view.findViewById(R.id.switchClipboardSilent)

        switchHideAdbNotif = view.findViewById(R.id.switchHideAdbNotif)
        switchHideImeNotif = view.findViewById(R.id.switchHideImeNotif)
        switchHideBgOverlayNotif = view.findViewById(R.id.switchHideBgOverlayNotif)
        switchKeywordFilter = view.findViewById(R.id.switchKeywordFilter)
        tvKeywordRulesSummary = view.findViewById(R.id.tvKeywordRulesSummary)

        switchNoWakeCharge = view.findViewById(R.id.switchNoWakeCharge)
        switchUnlock180 = view.findViewById(R.id.switchUnlock180)

        setupListeners(view)
        refreshUi()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isAdded) refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun setupListeners(view: View) {
        switchFlagSecure.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.FLAG_SECURE_BYPASS_ENABLED, checked)
        }

        chipGroupFlagSecureMode.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val mode = when (checkedIds.first()) {
                R.id.chipFlagWhitelist -> FlagSecureMode.WHITELIST
                R.id.chipFlagBlacklist -> FlagSecureMode.BLACKLIST
                else -> FlagSecureMode.GLOBAL
            }
            ServiceBridge.setString(PrefKeys.FLAG_SECURE_MODE, mode.key)
            updateSummaries()
        }

        view.findViewById<View>(R.id.btnEditFlagSecurePackages).setOnClickListener {
            showPackageRulesEditorDialog()
        }

        switchMultiWindow.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.MULTI_WINDOW_UNLOCK_ENABLED, checked)
        }

        switchClipboardSilent.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.CLIPBOARD_SILENT_ENABLED, checked)
        }

        switchHideAdbNotif.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.NOTIF_HIDE_ADB_ENABLED, checked)
        }

        switchHideImeNotif.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.NOTIF_HIDE_IME_ENABLED, checked)
        }

        switchHideBgOverlayNotif.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.NOTIF_HIDE_BG_OVERLAY_ENABLED, checked)
        }

        switchKeywordFilter.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.NOTIF_KEYWORD_FILTER_ENABLED, checked)
        }

        view.findViewById<View>(R.id.btnEditKeywords).setOnClickListener {
            showKeywordRulesEditorDialog()
        }

        view.findViewById<View>(R.id.btnViewBlockedLog).setOnClickListener {
            showBlockedNotificationsLogDialog()
        }

        switchNoWakeCharge.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.NO_WAKE_ON_CHARGE_ENABLED, checked)
        }

        switchUnlock180.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.UNLOCK_180_ROTATION_ENABLED, checked)
        }
    }

    private fun refreshUi() {
        if (!::switchFlagSecure.isInitialized) return
        val s = ServiceBridge.readSettings()
        bindingUi = true
        try {
            switchFlagSecure.isChecked = s.flagSecureBypassEnabled
            chipGroupFlagSecureMode.check(
                when (s.flagSecureMode) {
                    FlagSecureMode.WHITELIST -> R.id.chipFlagWhitelist
                    FlagSecureMode.BLACKLIST -> R.id.chipFlagBlacklist
                    FlagSecureMode.GLOBAL -> R.id.chipFlagGlobal
                }
            )
            switchMultiWindow.isChecked = s.multiWindowUnlockEnabled
            switchClipboardSilent.isChecked = s.clipboardSilentEnabled

            switchHideAdbNotif.isChecked = s.notifHideAdbEnabled
            switchHideImeNotif.isChecked = s.notifHideImeEnabled
            switchHideBgOverlayNotif.isChecked = s.notifHideBgOverlayEnabled
            switchKeywordFilter.isChecked = s.notifKeywordFilterEnabled

            switchNoWakeCharge.isChecked = s.noWakeOnChargeEnabled
            switchUnlock180.isChecked = s.unlock180RotationEnabled
        } finally {
            bindingUi = false
        }
        updateSummaries()
    }

    private fun updateSummaries() {
        val s = ServiceBridge.readSettings()
        val pkgSet = PackageFilterRules.parsePackageSet(s.flagSecurePackages)
        tvFlagSecureRulesSummary.text = when (s.flagSecureMode) {
            FlagSecureMode.GLOBAL -> "当前模式：全局生效（已配置 ${pkgSet.size} 条备用规则）"
            FlagSecureMode.WHITELIST -> if (pkgSet.isEmpty()) {
                "当前模式：仅白名单生效（尚未添加任何包名，请点击下方编辑）"
            } else {
                "仅对白名单 ${pkgSet.size} 个应用解除：${pkgSet.take(3).joinToString(", ")}"
            }
            FlagSecureMode.BLACKLIST -> if (pkgSet.isEmpty()) {
                "当前模式：全局排除黑名单（暂无排除包名）"
            } else {
                "全局解除，排除 ${pkgSet.size} 个受保护应用：${pkgSet.take(3).joinToString(", ")}"
            }
        }

        val keywords = NotificationFilterEngine.parseKeywords(s.notifKeywordRules)
        tvKeywordRulesSummary.text = if (keywords.isEmpty()) {
            "尚未配置关键词规则（点击下方添加，如：推广, 优惠券, 猜你喜欢）"
        } else {
            "已启用 ${keywords.size} 条规则：${keywords.take(5).joinToString("、")}"
        }
    }

    private fun showPackageRulesEditorDialog() {
        val ctx = requireContext()
        val current = ServiceBridge.readSettings().flagSecurePackages
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val input = EditText(ctx).apply {
            setText(current)
            hint = "每行或逗号分隔输入包名，支持前缀通配 *\n例如：\ncom.tencent.mm\ncom.eg.android.AlipayGphone\ncom.bank.*"
            minLines = 5
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = Typeface.MONOSPACE
            textSize = 13f
        }
        container.addView(input)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("FLAG_SECURE 包名规则")
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                ServiceBridge.setString(PrefKeys.FLAG_SECURE_PACKAGES, input.text.toString().trim())
                updateSummaries()
                Toast.makeText(ctx, "包名规则已实时同步", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showKeywordRulesEditorDialog() {
        val ctx = requireContext()
        val current = ServiceBridge.readSettings().notifKeywordRules
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }
        val input = EditText(ctx).apply {
            setText(current)
            hint = "逗号或换行分隔关键词（不区分大小写）\n例如：推广, 优惠券, 猜你喜欢, 福利活动, 直播中"
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            textSize = 13.5f
        }
        container.addView(input)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("自定义通知拦截关键词")
            .setView(container)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                ServiceBridge.setString(PrefKeys.NOTIF_KEYWORD_RULES, input.text.toString().trim())
                updateSummaries()
                Toast.makeText(ctx, "通知关键词规则已实时同步", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showBlockedNotificationsLogDialog() {
        val ctx = requireContext()
        val scroll = ScrollView(ctx)
        val tv = TextView(ctx).apply {
            setPadding(44, 28, 44, 28)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = "正在读取最近 30 条已拦截通知…"
        }
        scroll.addView(tv)

        val reload: () -> Unit = {
            viewLifecycleOwner.lifecycleScope.launch {
                val content = withContext(Dispatchers.IO) {
                    RootBridge.readBlockedNotificationsLog()
                }
                if (isAdded) tv.text = content
            }
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle("已拦截通知记录（最近 30 条）")
            .setView(scroll)
            .setNeutralButton(R.string.action_clear, null)
            .setNegativeButton(R.string.action_refresh, null)
            .setPositiveButton("关闭", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener { reload() }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.IO) { RootBridge.clearBlockedNotificationsLog() }
                    if (isAdded) {
                        Toast.makeText(ctx, "已清空拦截记录", Toast.LENGTH_SHORT).show()
                        reload()
                    }
                }
            }
        }
        dialog.show()
        reload()
    }
}
