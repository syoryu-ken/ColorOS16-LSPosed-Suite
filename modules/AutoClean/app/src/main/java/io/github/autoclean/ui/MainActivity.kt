package io.github.autoclean.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.autoclean.R
import io.github.autoclean.model.AutoCleanConfig
import io.github.autoclean.model.CustomFilterRule
import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.MatchMode
import io.github.autoclean.model.NotificationFilterEngine
import io.github.autoclean.model.NotificationHistoryJournal
import io.github.autoclean.model.NotificationHistoryRecord
import io.github.autoclean.model.NotificationPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), AutoCleanRepository.StateObserver {

    private lateinit var repo: AutoCleanRepository
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Header & Navigation
    private lateinit var rootContainer: View
    private lateinit var topHeader: View
    private lateinit var tvServiceBadge: TextView
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var panelRules: View
    private lateinit var panelBlackbox: View
    private lateinit var panelSandbox: View

    // Panel 1: Rules
    private lateinit var switchMaster: MaterialSwitch
    private lateinit var switchHistory: MaterialSwitch
    private lateinit var tvMetricProcessed: TextView
    private lateinit var tvMetricDropped: TextView
    private lateinit var tvMetricMuted: TextView
    private lateinit var tvNagCountBadge: TextView
    private lateinit var switchNagUsb: MaterialSwitch
    private lateinit var switchNagIme: MaterialSwitch
    private lateinit var switchNagVpn: MaterialSwitch
    private lateinit var switchNagBg: MaterialSwitch
    private lateinit var switchNagOta: MaterialSwitch
    private lateinit var tvCustomRulesTitle: TextView
    private lateinit var btnImportPresets: MaterialButton
    private lateinit var btnEmptyImportPresets: MaterialButton
    private lateinit var btnAddRule: MaterialButton
    private lateinit var cardRulesEmpty: View
    private lateinit var rvRules: RecyclerView
    private lateinit var ruleAdapter: RuleAdapter

    // Panel 2: Blackbox History
    private lateinit var etHistorySearch: TextInputEditText
    private lateinit var chipGroupHistoryFilter: ChipGroup
    private lateinit var chipFilterAll: Chip
    private lateinit var chipFilterDrop: Chip
    private lateinit var chipFilterMute: Chip
    private lateinit var chipFilterAllow: Chip
    private lateinit var tvHistorySummary: TextView
    private lateinit var tvHistorySource: TextView
    private lateinit var btnRefreshHistory: MaterialButton
    private lateinit var btnClearHistory: MaterialButton
    private lateinit var cardHistoryEmpty: View
    private lateinit var tvHistoryEmptyTitle: TextView
    private lateinit var tvHistoryEmptyDesc: TextView
    private lateinit var rvHistory: RecyclerView
    private lateinit var historyAdapter: HistoryAdapter

    // Panel 3: Sandbox & Status
    private lateinit var chipSampleUsb: Chip
    private lateinit var chipSampleOta: Chip
    private lateinit var chipSamplePromo: Chip
    private lateinit var chipSampleLoan: Chip
    private lateinit var chipSampleChat: Chip
    private lateinit var etSandboxPkg: TextInputEditText
    private lateinit var etSandboxChannel: TextInputEditText
    private lateinit var etSandboxTitle: TextInputEditText
    private lateinit var etSandboxText: TextInputEditText
    private lateinit var btnResetSandbox: MaterialButton
    private lateinit var btnRunSandbox: MaterialButton
    private lateinit var layoutSandboxResult: View
    private lateinit var tvSandboxVerdict: TextView
    private lateinit var tvSandboxReason: TextView
    private lateinit var btnRefreshStatus: MaterialButton
    private lateinit var tvFrameworkInfo: TextView
    private lateinit var tvScopeInfo: TextView
    private lateinit var tvHooksInfo: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var switchLauncherIcon: MaterialSwitch
    private lateinit var btnCopyLogs: MaterialButton
    private lateinit var tvEngineLogs: TextView

    // Local UI state
    private var suppressSwitchCallbacks = false
    private var allHistoryRecords: List<NotificationHistoryRecord> = emptyList()
    private var lastSnapshot: SystemBlackboxSnapshot? = null
    private var activeHistoryFilterAction: String? = null // null = all, "drop", "mute", "allow"

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = AutoCleanApp.instance.repository

        bindViews()
        applyWindowInsets()
        setupRulesPanel()
        setupBlackboxPanel()
        setupSandboxPanel()
        setupBottomNavigation()

        repo.addObserver(this)
        refreshSystemBlackbox(showFeedback = false)
    }

    override fun onDestroy() {
        repo.removeObserver(this)
        uiScope.cancel()
        super.onDestroy()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        topHeader = findViewById(R.id.topHeader)
        tvServiceBadge = findViewById(R.id.tvServiceBadge)
        bottomNav = findViewById(R.id.bottomNav)
        panelRules = findViewById(R.id.panelRules)
        panelBlackbox = findViewById(R.id.panelBlackbox)
        panelSandbox = findViewById(R.id.panelSandbox)

        // Rules panel
        switchMaster = findViewById(R.id.switchMaster)
        switchHistory = findViewById(R.id.switchHistory)
        tvMetricProcessed = findViewById(R.id.tvMetricProcessed)
        tvMetricDropped = findViewById(R.id.tvMetricDropped)
        tvMetricMuted = findViewById(R.id.tvMetricMuted)
        tvNagCountBadge = findViewById(R.id.tvNagCountBadge)
        switchNagUsb = findViewById(R.id.switchNagUsb)
        switchNagIme = findViewById(R.id.switchNagIme)
        switchNagVpn = findViewById(R.id.switchNagVpn)
        switchNagBg = findViewById(R.id.switchNagBg)
        switchNagOta = findViewById(R.id.switchNagOta)
        tvCustomRulesTitle = findViewById(R.id.tvCustomRulesTitle)
        btnImportPresets = findViewById(R.id.btnImportPresets)
        btnEmptyImportPresets = findViewById(R.id.btnEmptyImportPresets)
        btnAddRule = findViewById(R.id.btnAddRule)
        cardRulesEmpty = findViewById(R.id.cardRulesEmpty)
        rvRules = findViewById(R.id.rvRules)

        // Blackbox panel
        etHistorySearch = findViewById(R.id.etHistorySearch)
        chipGroupHistoryFilter = findViewById(R.id.chipGroupHistoryFilter)
        chipFilterAll = findViewById(R.id.chipFilterAll)
        chipFilterDrop = findViewById(R.id.chipFilterDrop)
        chipFilterMute = findViewById(R.id.chipFilterMute)
        chipFilterAllow = findViewById(R.id.chipFilterAllow)
        tvHistorySummary = findViewById(R.id.tvHistorySummary)
        tvHistorySource = findViewById(R.id.tvHistorySource)
        btnRefreshHistory = findViewById(R.id.btnRefreshHistory)
        btnClearHistory = findViewById(R.id.btnClearHistory)
        cardHistoryEmpty = findViewById(R.id.cardHistoryEmpty)
        tvHistoryEmptyTitle = findViewById(R.id.tvHistoryEmptyTitle)
        tvHistoryEmptyDesc = findViewById(R.id.tvHistoryEmptyDesc)
        rvHistory = findViewById(R.id.rvHistory)

        // Sandbox & Status panel
        chipSampleUsb = findViewById(R.id.chipSampleUsb)
        chipSampleOta = findViewById(R.id.chipSampleOta)
        chipSamplePromo = findViewById(R.id.chipSamplePromo)
        chipSampleLoan = findViewById(R.id.chipSampleLoan)
        chipSampleChat = findViewById(R.id.chipSampleChat)
        etSandboxPkg = findViewById(R.id.etSandboxPkg)
        etSandboxChannel = findViewById(R.id.etSandboxChannel)
        etSandboxTitle = findViewById(R.id.etSandboxTitle)
        etSandboxText = findViewById(R.id.etSandboxText)
        btnResetSandbox = findViewById(R.id.btnResetSandbox)
        btnRunSandbox = findViewById(R.id.btnRunSandbox)
        layoutSandboxResult = findViewById(R.id.layoutSandboxResult)
        tvSandboxVerdict = findViewById(R.id.tvSandboxVerdict)
        tvSandboxReason = findViewById(R.id.tvSandboxReason)
        btnRefreshStatus = findViewById(R.id.btnRefreshStatus)
        tvFrameworkInfo = findViewById(R.id.tvFrameworkInfo)
        tvScopeInfo = findViewById(R.id.tvScopeInfo)
        tvHooksInfo = findViewById(R.id.tvHooksInfo)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        switchLauncherIcon = findViewById(R.id.switchLauncherIcon)
        btnCopyLogs = findViewById(R.id.btnCopyLogs)
        tvEngineLogs = findViewById(R.id.tvEngineLogs)
    }

    private fun applyWindowInsets() {
        val initialTopPad = topHeader.paddingTop
        val initialBottomPad = bottomNav.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topHeader.updatePadding(top = initialTopPad + sysBars.top)
            bottomNav.updatePadding(bottom = initialBottomPad + sysBars.bottom)
            insets
        }
    }

    private fun setupBottomNavigation() {
        bottomNav.setOnItemSelectedListener { item ->
            panelRules.visibility = if (item.itemId == R.id.nav_rules) View.VISIBLE else View.GONE
            panelBlackbox.visibility = if (item.itemId == R.id.nav_blackbox) View.VISIBLE else View.GONE
            panelSandbox.visibility = if (item.itemId == R.id.nav_sandbox) View.VISIBLE else View.GONE

            if (item.itemId == R.id.nav_blackbox || item.itemId == R.id.nav_sandbox) {
                refreshSystemBlackbox(showFeedback = false)
            }
            if (item.itemId == R.id.nav_sandbox) {
                evaluateSandboxNow()
            }
            true
        }
    }

    private fun setupRulesPanel() {
        switchMaster.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) {
                repo.updateConfig { it.copy(masterEnabled = checked) }
            }
        }
        switchHistory.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) {
                repo.updateConfig { it.copy(historyEnabled = checked) }
            }
        }
        switchNagUsb.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) {
                repo.updateConfig { it.copy(hideUsbDebugging = checked) }
            }
        }
        switchNagIme.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) {
                repo.updateConfig { it.copy(hideImeSwitcher = checked) }
            }
        }
        switchNagVpn.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) {
                repo.updateConfig { it.copy(hideVpnActive = checked) }
            }
        }
        switchNagBg.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) {
                repo.updateConfig { it.copy(hideBackgroundOverlay = checked) }
            }
        }
        switchNagOta.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitchCallbacks) {
                repo.updateConfig { it.copy(hideSystemUpdate = checked) }
            }
        }

        val importPresetsAction = View.OnClickListener {
            val added = repo.importPresetTemplates()
            val msg = if (added > 0) "已导入 $added 条推荐降噪模板" else "所有推荐模板均已存在"
            showSnack(msg)
        }
        btnImportPresets.setOnClickListener(importPresetsAction)
        btnEmptyImportPresets.setOnClickListener(importPresetsAction)
        btnAddRule.setOnClickListener { showRuleEditorDialog(existingRule = null) }

        ruleAdapter = RuleAdapter(
            resolveAppLabel = { pkg -> repo.resolveAppLabel(pkg) },
            onToggle = { rule, enabled -> repo.toggleCustomRule(rule.id, enabled) },
            onEdit = { rule -> showRuleEditorDialog(existingRule = rule) },
            onDelete = { rule -> confirmDeleteRule(rule) }
        )
        rvRules.layoutManager = LinearLayoutManager(this)
        rvRules.adapter = ruleAdapter
    }

    private fun setupBlackboxPanel() {
        historyAdapter = HistoryAdapter(
            resolveAppLabel = { pkg -> repo.resolveAppLabel(pkg) },
            onInspect = { record -> showHistoryDetailDialog(record) },
            onCopy = { record -> copyHistoryRecord(record) },
            onCreateRule = { record -> openRuleEditorFromRecord(record) }
        )
        rvHistory.layoutManager = LinearLayoutManager(this)
        rvHistory.adapter = historyAdapter

        etHistorySearch.addTextChangedListener(SimpleTextWatcher {
            applyHistoryFilter()
        })

        chipGroupHistoryFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            activeHistoryFilterAction = when (checkedIds.firstOrNull()) {
                R.id.chipFilterDrop -> NotificationHistoryRecord.ACTION_DROP
                R.id.chipFilterMute -> NotificationHistoryRecord.ACTION_MUTE
                R.id.chipFilterAllow -> NotificationHistoryRecord.ACTION_ALLOW
                else -> null
            }
            applyHistoryFilter()
        }

        btnRefreshHistory.setOnClickListener {
            refreshSystemBlackbox(showFeedback = true)
        }

        btnClearHistory.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("清空通知黑匣子")
                .setMessage("确定要清空最近 250 条通知历史记录吗？该操作将通知 system_server 异步清空内存与磁盘日志。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确定清空") { _, _ ->
                    uiScope.launch {
                        val sent = repo.clearBlackboxHistory()
                        if (sent) {
                            showSnack("已发送清空黑匣子指令")
                            delay(450L)
                            refreshSystemBlackbox(showFeedback = false)
                        } else {
                            showSnack("未能发送清空指令，请检查模块激活或 Root 权限")
                        }
                    }
                }
                .show()
        }
    }

    private fun setupSandboxPanel() {
        val liveWatcher = SimpleTextWatcher { evaluateSandboxNow() }
        etSandboxPkg.addTextChangedListener(liveWatcher)
        etSandboxChannel.addTextChangedListener(liveWatcher)
        etSandboxTitle.addTextChangedListener(liveWatcher)
        etSandboxText.addTextChangedListener(liveWatcher)

        chipSampleUsb.setOnClickListener {
            fillSandbox("android", "adb", "正在通过 USB 调试", "点按即可关闭 USB 调试。")
        }
        chipSampleOta.setOnClickListener {
            fillSandbox("com.oplus.ota", "ota_update", "发现新版本 ColorOS 16", "系统更新可用，建议连接 WLAN 夜间安装。")
        }
        chipSamplePromo.setOnClickListener {
            fillSandbox("com.taobao.taobao", "promo", "双11大促狂欢", "限时秒杀！领券立减 50 元，全场满减折上折。")
        }
        chipSampleLoan.setOnClickListener {
            fillSandbox("com.eg.android.AlipayGphone", "marketing", "您的专属额度已更新", "日息低至 0.02%，极速放款，最高可借 20 万。")
        }
        chipSampleChat.setOnClickListener {
            fillSandbox("com.tencent.mm", "message_channel_new_id", "张三", "晚上七点一起吃饭吗？")
        }

        btnRunSandbox.setOnClickListener { evaluateSandboxNow() }
        btnResetSandbox.setOnClickListener {
            fillSandbox("", "", "", "")
        }

        btnRefreshStatus.setOnClickListener {
            repo.refreshServiceState()
            refreshSystemBlackbox(showFeedback = true)
        }

        btnRequestScope.setOnClickListener {
            repo.requestRecommendedScopes { ok, msg ->
                showSnack(msg)
                if (ok) {
                    repo.refreshServiceState()
                }
            }
        }

        // Launcher icon alias toggle
        switchLauncherIcon.isChecked = isLauncherIconVisible()
        switchLauncherIcon.setOnCheckedChangeListener { _, isChecked ->
            setLauncherIconVisible(isChecked)
            showSnack(if (isChecked) "已恢复桌面图标" else "已隐藏桌面图标，可从 LSPosed 管理器打开")
        }

        btnCopyLogs.setOnClickListener {
            val logs = tvEngineLogs.text?.toString().orEmpty()
            if (logs.isNotBlank()) {
                copyTextToClipboard("AutoClean Engine Logs", logs)
                showSnack("已复制引擎日志")
            }
        }

        evaluateSandboxNow()
    }

    override fun onConfigChanged(config: AutoCleanConfig) {
        suppressSwitchCallbacks = true
        try {
            switchMaster.isChecked = config.masterEnabled
            switchHistory.isChecked = config.historyEnabled
            switchNagUsb.isChecked = config.hideUsbDebugging
            switchNagIme.isChecked = config.hideImeSwitcher
            switchNagVpn.isChecked = config.hideVpnActive
            switchNagBg.isChecked = config.hideBackgroundOverlay
            switchNagOta.isChecked = config.hideSystemUpdate
        } finally {
            suppressSwitchCallbacks = false
        }

        tvNagCountBadge.text = "已开启 ${config.enabledNagCount()}/5"
        tvNagCountBadge.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (config.enabledNagCount() > 0) R.color.status_info_bg else R.color.code_bg
            )
        )

        val rules = config.customRules
        tvCustomRulesTitle.text = "自定义过滤规则 (${rules.size})"
        if (rules.isEmpty()) {
            cardRulesEmpty.visibility = View.VISIBLE
            rvRules.visibility = View.GONE
        } else {
            cardRulesEmpty.visibility = View.GONE
            rvRules.visibility = View.VISIBLE
            ruleAdapter.submitList(rules)
        }

        evaluateSandboxNow()
    }

    override fun onServiceStateChanged(state: ServiceConnectionState) {
        if (state.isBound) {
            tvServiceBadge.text = "API ${state.apiVersion} 已激活"
            tvServiceBadge.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.status_ok_bg)
            )
            tvServiceBadge.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))
        } else {
            tvServiceBadge.text = "未激活"
            tvServiceBadge.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.status_mute_bg)
            )
            tvServiceBadge.setTextColor(ContextCompat.getColor(this, R.color.status_mute_fg))
        }
        renderStatusPanel(state, lastSnapshot)
    }

    private fun refreshSystemBlackbox(showFeedback: Boolean) {
        uiScope.launch {
            val snapshot = repo.readBlackboxSnapshot()
            lastSnapshot = snapshot
            allHistoryRecords = snapshot.historyNewestFirst

            // Update telemetry counters on Rules tab
            val status = snapshot.status
            tvMetricProcessed.text = (status?.totalProcessed ?: 0L).toString()
            tvMetricDropped.text = (status?.totalDropped ?: 0L).toString()
            tvMetricMuted.text = (status?.totalMuted ?: 0L).toString()

            // Update History tab counts & source info
            val dropCount = allHistoryRecords.count { it.action == NotificationHistoryRecord.ACTION_DROP }
            val muteCount = allHistoryRecords.count { it.action == NotificationHistoryRecord.ACTION_MUTE }
            val allowCount = allHistoryRecords.count { it.action == NotificationHistoryRecord.ACTION_ALLOW }
            chipFilterAll.text = "全部 (${allHistoryRecords.size})"
            chipFilterDrop.text = "已拦截 ($dropCount)"
            chipFilterMute.text = "已静默 ($muteCount)"
            chipFilterAllow.text = "已放行 ($allowCount)"

            tvHistorySummary.text = "黑匣子 ${allHistoryRecords.size} / ${NotificationHistoryJournal.DEFAULT_MAX_ENTRIES} 条"
            tvHistorySource.text = when (snapshot.source) {
                BlackboxReadSource.DIRECT -> "数据源：直接读取 system_server 黑匣子"
                BlackboxReadSource.ROOT -> "数据源：Root 通道已同步最新黑匣子"
                BlackboxReadSource.UNAVAILABLE -> "数据源：待连接（需 Root 读取 /data/system/users/0/autoclean）"
            }

            applyHistoryFilter()
            renderStatusPanel(repo.serviceState, snapshot)

            if (showFeedback) {
                val msg = when (snapshot.source) {
                    BlackboxReadSource.UNAVAILABLE -> "无法读取黑匣子文件，请检查 Root 权限或模块激活状态"
                    else -> "已刷新：读取到 ${allHistoryRecords.size} 条黑匣子记录"
                }
                showSnack(msg)
            }
        }
    }

    private fun applyHistoryFilter() {
        val query = etHistorySearch.text?.toString()?.trim().orEmpty().lowercase(Locale.ROOT)
        val filtered = allHistoryRecords.filter { rec ->
            val matchesAction = activeHistoryFilterAction == null || rec.action == activeHistoryFilterAction
            if (!matchesAction) return@filter false
            if (query.isEmpty()) return@filter true

            val appName = repo.resolveAppLabel(rec.packageName).lowercase(Locale.ROOT)
            appName.contains(query) ||
                rec.packageName.lowercase(Locale.ROOT).contains(query) ||
                rec.title.lowercase(Locale.ROOT).contains(query) ||
                rec.text.lowercase(Locale.ROOT).contains(query) ||
                rec.channelId.lowercase(Locale.ROOT).contains(query) ||
                rec.reason.lowercase(Locale.ROOT).contains(query)
        }

        if (filtered.isEmpty()) {
            cardHistoryEmpty.visibility = View.VISIBLE
            rvHistory.visibility = View.GONE
            val snap = lastSnapshot
            if (allHistoryRecords.isEmpty() && snap?.source == BlackboxReadSource.UNAVAILABLE) {
                tvHistoryEmptyTitle.text = "暂未读取到黑匣子数据"
                tvHistoryEmptyDesc.text = snap.diagnosticNote
            } else if (query.isNotEmpty() || activeHistoryFilterAction != null) {
                tvHistoryEmptyTitle.text = "无匹配的通知记录"
                tvHistoryEmptyDesc.text = "尝试清除搜索关键词或切换筛选标签。"
            } else {
                tvHistoryEmptyTitle.text = "黑匣子暂无记录"
                tvHistoryEmptyDesc.text = "确认「通知防撤回黑匣子」开关已启用，收到新通知后点击「刷新」即可查看。"
            }
        } else {
            cardHistoryEmpty.visibility = View.GONE
            rvHistory.visibility = View.VISIBLE
            historyAdapter.submitList(filtered)
        }
    }

    private fun renderStatusPanel(state: ServiceConnectionState, snapshot: SystemBlackboxSnapshot?) {
        if (state.isBound) {
            tvFrameworkInfo.text =
                "框架服务：${state.frameworkName} ${state.frameworkVersion} (Code ${state.frameworkVersionCode} · API ${state.apiVersion})"
            val scopeText = if (state.scopes.isEmpty()) "（未勾选作用域）" else state.scopes.joinToString(", ")
            val targetsText = if (state.runningTargets.isNotEmpty()) {
                "\n运行中目标：" + state.runningTargets.joinToString(", ") { "${it.processName} (${it.state})" }
            } else {
                ""
            }
            tvScopeInfo.text = "已激活作用域：$scopeText$targetsText"
            btnRequestScope.visibility = if (state.hasRequiredScopes()) View.GONE else View.VISIBLE
        } else {
            tvFrameworkInfo.text = "框架服务：尚未绑定 XposedService（请在 LSPosed 管理器中启用 AutoClean）"
            tvScopeInfo.text = "推荐作用域：system（系统框架）、com.android.systemui（系统界面）"
            btnRequestScope.visibility = View.GONE
        }

        val engine = snapshot?.status
        if (engine != null) {
            val hooks = if (engine.installedHooks.isEmpty()) "无" else engine.installedHooks.joinToString("\n  • ")
            val updated = if (engine.updatedAtMs > 0L) {
                SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(engine.updatedAtMs))
            } else {
                "-"
            }
            tvHooksInfo.text =
                "system_server 统计：处理 ${engine.totalProcessed} / 拦截 ${engine.totalDropped} / 静默 ${engine.totalMuted} / 黑匣子 ${engine.historyCount}\n" +
                    "最后心跳：$updated\n已装载 Hook：\n  • $hooks"
        } else {
            tvHooksInfo.text = snapshot?.diagnosticNote?.takeIf { it.isNotBlank() }
                ?: "已装载 Hook：等待 system_server 写入 status.json"
        }

        tvEngineLogs.text = snapshot?.engineLogTail?.takeIf { it.isNotBlank() }
            ?: "暂无引擎日志（/data/system/users/0/autoclean/engine.log）。"
    }

    private fun fillSandbox(pkg: String, channel: String, title: String, text: String) {
        etSandboxPkg.setText(pkg)
        etSandboxChannel.setText(channel)
        etSandboxTitle.setText(title)
        etSandboxText.setText(text)
        evaluateSandboxNow()
    }

    private fun evaluateSandboxNow() {
        val pkg = etSandboxPkg.text?.toString()?.trim().orEmpty().ifEmpty { "com.example.demo" }
        val channel = etSandboxChannel.text?.toString()?.trim().orEmpty()
        val title = etSandboxTitle.text?.toString()?.trim().orEmpty()
        val text = etSandboxText.text?.toString()?.trim().orEmpty()

        val payload = NotificationPayload(
            packageName = pkg,
            channelId = channel,
            title = title,
            text = text
        )
        val decision = NotificationFilterEngine.evaluate(payload, repo.currentConfig)

        val (verdict, bgRes, fgRes) = when (decision.action) {
            FilterAction.DROP -> Triple("评估结果：拦截丢弃 (DROP)", R.color.status_drop_bg, R.color.status_drop_fg)
            FilterAction.MUTE -> Triple("评估结果：静默折叠 (MUTE)", R.color.status_mute_bg, R.color.status_mute_fg)
            null -> Triple("评估结果：正常放行 (ALLOW)", R.color.status_ok_bg, R.color.status_ok_fg)
        }
        layoutSandboxResult.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        tvSandboxVerdict.text = verdict
        tvSandboxVerdict.setTextColor(ContextCompat.getColor(this, fgRes))
        tvSandboxReason.text = if (!repo.currentConfig.masterEnabled) {
            "总开关已关闭，当前所有通知均放行。"
        } else if (decision.isFiltered) {
            decision.reason
        } else {
            "未命中已启用的系统常驻降噪或自定义规则。"
        }
    }

    private fun showRuleEditorDialog(
        existingRule: CustomFilterRule?,
        prefillPkg: String = "",
        prefillPattern: String = "",
        prefillName: String = ""
    ) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_edit_rule, null)
        val etRuleName = dialogView.findViewById<TextInputEditText>(R.id.etRuleName)
        val etRulePkg = dialogView.findViewById<TextInputEditText>(R.id.etRulePkg)
        val btnPickApp = dialogView.findViewById<MaterialButton>(R.id.btnPickApp)
        val toggleMatchMode = dialogView.findViewById<MaterialButtonToggleGroup>(R.id.toggleMatchMode)
        val tilRulePattern = dialogView.findViewById<TextInputLayout>(R.id.tilRulePattern)
        val etRulePattern = dialogView.findViewById<TextInputEditText>(R.id.etRulePattern)
        val toggleRuleAction = dialogView.findViewById<MaterialButtonToggleGroup>(R.id.toggleRuleAction)
        val switchEnabled = dialogView.findViewById<MaterialSwitch>(R.id.switchDialogRuleEnabled)

        if (existingRule != null) {
            etRuleName.setText(existingRule.name)
            etRulePkg.setText(existingRule.packageFilter)
            etRulePattern.setText(existingRule.pattern)
            toggleMatchMode.check(
                if (existingRule.matchMode == MatchMode.REGEX) R.id.btnModeRegex else R.id.btnModeKeyword
            )
            toggleRuleAction.check(
                if (existingRule.action == FilterAction.MUTE) R.id.btnActionMute else R.id.btnActionDrop
            )
            switchEnabled.isChecked = existingRule.enabled
        } else {
            etRuleName.setText(prefillName)
            etRulePkg.setText(prefillPkg)
            etRulePattern.setText(prefillPattern)
        }

        fun validatePatternInput(): Boolean {
            val raw = etRulePattern.text?.toString().orEmpty()
            if (raw.isBlank()) {
                tilRulePattern.error = "匹配内容不能为空"
                return false
            }
            val isRegex = toggleMatchMode.checkedButtonId == R.id.btnModeRegex
            if (isRegex) {
                val regexErr = NotificationFilterEngine.validateRegex(raw)
                tilRulePattern.error = regexErr
                return regexErr == null
            }
            tilRulePattern.error = null
            return true
        }

        etRulePattern.addTextChangedListener(SimpleTextWatcher {
            if (!etRulePattern.text.isNullOrEmpty()) {
                validatePatternInput()
            } else {
                tilRulePattern.error = null
            }
        })
        toggleMatchMode.addOnButtonCheckedListener { _, _, _ ->
            if (!etRulePattern.text.isNullOrEmpty()) {
                validatePatternInput()
            }
        }

        btnPickApp.setOnClickListener {
            uiScope.launch {
                val apps = repo.loadLaunchableApps()
                if (apps.isEmpty()) {
                    Toast.makeText(this@MainActivity, "未读取到已安装应用列表，可手动输入包名", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val labels = apps.map { "${it.label}\n${it.packageName}" }.toTypedArray()
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle("选择目标应用")
                    .setItems(labels) { _, which ->
                        val chosen = apps[which]
                        etRulePkg.setText(chosen.packageName)
                        if (etRuleName.text.isNullOrBlank()) {
                            etRuleName.setText("${chosen.label} 降噪")
                        }
                    }
                    .setNeutralButton("清除（匹配全部）") { _, _ ->
                        etRulePkg.setText("")
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existingRule == null) "新建过滤规则" else "编辑过滤规则")
            .setView(dialogView)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!validatePatternInput()) return@setOnClickListener

                val pattern = etRulePattern.text?.toString()?.trim().orEmpty()
                val name = etRuleName.text?.toString()?.trim().orEmpty().ifBlank { pattern.take(24) }
                val pkg = etRulePkg.text?.toString()?.trim().orEmpty()
                val mode = if (toggleMatchMode.checkedButtonId == R.id.btnModeRegex) {
                    MatchMode.REGEX
                } else {
                    MatchMode.KEYWORD
                }
                val action = if (toggleRuleAction.checkedButtonId == R.id.btnActionMute) {
                    FilterAction.MUTE
                } else {
                    FilterAction.DROP
                }

                val saved = if (existingRule != null) {
                    existingRule.copy(
                        name = name,
                        packageFilter = pkg,
                        pattern = pattern,
                        matchMode = mode,
                        action = action,
                        enabled = switchEnabled.isChecked
                    )
                } else {
                    CustomFilterRule(
                        name = name,
                        packageFilter = pkg,
                        pattern = pattern,
                        matchMode = mode,
                        action = action,
                        enabled = switchEnabled.isChecked
                    )
                }
                repo.saveCustomRule(saved)
                dialog.dismiss()
                showSnack("规则「${saved.name}」已保存并同步")
            }
        }
        dialog.show()
    }

    private fun confirmDeleteRule(rule: CustomFilterRule) {
        MaterialAlertDialogBuilder(this)
            .setTitle("删除规则")
            .setMessage("确定要删除规则「${rule.name}」吗？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                repo.deleteCustomRule(rule.id)
                Snackbar.make(rootContainer, "已删除规则「${rule.name}」", Snackbar.LENGTH_LONG)
                    .setAction("撤销") { repo.saveCustomRule(rule) }
                    .show()
            }
            .show()
    }

    private fun openRuleEditorFromRecord(record: NotificationHistoryRecord) {
        val appName = repo.resolveAppLabel(record.packageName)
        val samplePattern = record.title.ifBlank { record.text }.take(32)
        showRuleEditorDialog(
            existingRule = null,
            prefillPkg = record.packageName,
            prefillPattern = samplePattern,
            prefillName = "$appName 降噪"
        )
    }

    private fun showHistoryDetailDialog(record: NotificationHistoryRecord) {
        val appName = repo.resolveAppLabel(record.packageName)
        val timeText = if (record.timestamp > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(record.timestamp))
        } else {
            "-"
        }
        val detail = buildString {
            appendLine("应用：$appName (${record.packageName})")
            appendLine("时间：$timeText")
            if (record.channelId.isNotBlank()) appendLine("渠道：${record.channelId}")
            appendLine("动作：${record.action}")
            if (record.reason.isNotBlank()) appendLine("原因：${record.reason}")
            appendLine()
            if (record.title.isNotBlank()) appendLine("标题：\n${record.title}\n")
            if (record.text.isNotBlank()) appendLine("内容：\n${record.text}")
        }.trim()

        MaterialAlertDialogBuilder(this)
            .setTitle("通知详情 · 黑匣子恢复")
            .setMessage(detail)
            .setPositiveButton("复制正文") { _, _ -> copyHistoryRecord(record) }
            .setNeutralButton("转为规则") { _, _ -> openRuleEditorFromRecord(record) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun copyHistoryRecord(record: NotificationHistoryRecord) {
        val text = listOf(record.title, record.text).filter { it.isNotBlank() }.joinToString("\n")
            .ifBlank { record.packageName }
        copyTextToClipboard("AutoClean Notification", text)
        showSnack("已复制通知文本")
    }

    private fun copyTextToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun isLauncherIconVisible(): Boolean {
        val comp = ComponentName(this, "io.github.autoclean.MainActivityLauncher")
        val state = packageManager.getComponentEnabledSetting(comp)
        return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun setLauncherIconVisible(visible: Boolean) {
        val comp = ComponentName(this, "io.github.autoclean.MainActivityLauncher")
        val newState = if (visible) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        packageManager.setComponentEnabledSetting(comp, newState, PackageManager.DONT_KILL_APP)
    }

    private fun showSnack(message: String) {
        Snackbar.make(rootContainer, message, Snackbar.LENGTH_SHORT).show()
    }

    private class SimpleTextWatcher(private val onChanged: (String) -> Unit) : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            onChanged(s?.toString().orEmpty())
        }
    }
}
