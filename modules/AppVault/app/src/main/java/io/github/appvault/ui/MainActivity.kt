package io.github.appvault.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.appvault.R
import io.github.appvault.data.AppVaultRepository
import io.github.appvault.model.AppRule
import io.github.appvault.model.AppSearchFilter
import io.github.appvault.model.AppVaultConfig
import io.github.appvault.model.PresetLibrary
import io.github.appvault.model.RecentsPrivacyMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Main configuration & diagnostics screen for **AppVault (应用瞬启与隐私沙盒)**.
 */
class MainActivity : AppCompatActivity() {

    private data class InstalledAppInfo(
        val packageName: String,
        val label: String,
        val isSystemApp: Boolean
    )

    private lateinit var app: AppVaultApp
    private lateinit var repository: AppVaultRepository
    private lateinit var adapter: AppRuleAdapter

    private lateinit var toolbar: MaterialToolbar
    private lateinit var tvStatusPill: TextView
    private lateinit var tvScopeSummary: TextView
    private lateinit var tvRuleStats: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var switchGlobalEnabled: MaterialSwitch

    private lateinit var btnFeaturePrivacy: LinearLayout
    private lateinit var ivFeaturePrivacy: ImageView
    private lateinit var tvFeaturePrivacy: TextView
    private lateinit var btnFeatureAwake: LinearLayout
    private lateinit var ivFeatureAwake: ImageView
    private lateinit var tvFeatureAwake: TextView
    private lateinit var btnFeatureRefresh: LinearLayout
    private lateinit var ivFeatureRefresh: ImageView
    private lateinit var tvFeatureRefresh: TextView

    private lateinit var tvPrivacyModeBadge: TextView
    private lateinit var tvDefaultHzBadge: TextView

    private lateinit var chipPresetPrivacy: Chip
    private lateinit var chipPresetReading: Chip
    private lateinit var chipPresetAll120Hz: Chip

    private lateinit var etSearch: EditText
    private lateinit var btnClearSearch: TextView
    private lateinit var chipGroupFilter: ChipGroup
    private lateinit var rvApps: RecyclerView
    private lateinit var layoutLoading: View
    private lateinit var tvEmpty: TextView

    private var installedApps: Map<String, InstalledAppInfo> = emptyMap()
    private var currentQuery: String = ""
    private var currentTab: AppSearchFilter.FilterTab = AppSearchFilter.FilterTab.ALL
    private var showSystemApps: Boolean = false
    private var appsLoaded: Boolean = false
    private var bindingUi: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        app = application as AppVaultApp
        repository = app.repository
        showSystemApps = repository.isShowSystemApps()

        bindViews()
        applyEdgeToEdgeInsets()
        setupToolbar()
        setupControls()
        setupRecyclerView()
        observeState()
        loadInstalledApps()
    }

    override fun onResume() {
        super.onResume()
        app.refreshServiceState()
        syncMenuChecks()
    }

    private fun bindViews() {
        toolbar = findViewById(R.id.toolbar)
        tvStatusPill = findViewById(R.id.tvStatusPill)
        tvScopeSummary = findViewById(R.id.tvScopeSummary)
        tvRuleStats = findViewById(R.id.tvRuleStats)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        switchGlobalEnabled = findViewById(R.id.switchGlobalEnabled)

        btnFeaturePrivacy = findViewById(R.id.btnFeaturePrivacy)
        ivFeaturePrivacy = findViewById(R.id.ivFeaturePrivacy)
        tvFeaturePrivacy = findViewById(R.id.tvFeaturePrivacy)
        btnFeatureAwake = findViewById(R.id.btnFeatureAwake)
        ivFeatureAwake = findViewById(R.id.ivFeatureAwake)
        tvFeatureAwake = findViewById(R.id.tvFeatureAwake)
        btnFeatureRefresh = findViewById(R.id.btnFeatureRefresh)
        ivFeatureRefresh = findViewById(R.id.ivFeatureRefresh)
        tvFeatureRefresh = findViewById(R.id.tvFeatureRefresh)

        tvPrivacyModeBadge = findViewById(R.id.tvPrivacyModeBadge)
        tvDefaultHzBadge = findViewById(R.id.tvDefaultHzBadge)

        chipPresetPrivacy = findViewById(R.id.chipPresetPrivacy)
        chipPresetReading = findViewById(R.id.chipPresetReading)
        chipPresetAll120Hz = findViewById(R.id.chipPresetAll120Hz)

        etSearch = findViewById(R.id.etSearch)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        chipGroupFilter = findViewById(R.id.chipGroupFilter)
        rvApps = findViewById(R.id.rvApps)
        layoutLoading = findViewById(R.id.layoutLoading)
        tvEmpty = findViewById(R.id.tvEmpty)
    }

    private fun applyEdgeToEdgeInsets() {
        val root = findViewById<View>(R.id.rootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.setPadding(
                toolbar.paddingLeft,
                sysBars.top,
                toolbar.paddingRight,
                toolbar.paddingBottom
            )
            rvApps.setPadding(
                rvApps.paddingLeft,
                rvApps.paddingTop,
                rvApps.paddingRight,
                sysBars.bottom + (24 * resources.displayMetrics.density).toInt()
            )
            insets
        }
    }

    private fun setupToolbar() {
        syncMenuChecks()
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_diagnostics -> {
                    showDiagnosticsDialog()
                    true
                }
                R.id.action_show_system_apps -> {
                    showSystemApps = !showSystemApps
                    repository.setShowSystemApps(showSystemApps)
                    item.isChecked = showSystemApps
                    refreshFilteredList(repository.currentConfig)
                    true
                }
                R.id.action_verbose_log -> {
                    val next = !repository.currentConfig.verboseLog
                    repository.updateConfig { it.copy(verboseLog = next) }
                    item.isChecked = next
                    Toast.makeText(
                        this,
                        if (next) "已开启详细 Hook 日志" else "已关闭详细 Hook 日志",
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
                R.id.action_hide_launcher_icon -> {
                    toggleLauncherIcon()
                    syncMenuChecks()
                    true
                }
                R.id.action_reset_rules -> {
                    confirmResetRules()
                    true
                }
                else -> false
            }
        }
    }

    private fun syncMenuChecks() {
        val menu = toolbar.menu
        menu.findItem(R.id.action_show_system_apps)?.isChecked = showSystemApps
        menu.findItem(R.id.action_verbose_log)?.isChecked = repository.currentConfig.verboseLog
        menu.findItem(R.id.action_hide_launcher_icon)?.isChecked = isLauncherIconHidden()
    }

    private fun setupControls() {
        switchGlobalEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            repository.updateConfig { it.copy(globalEnabled = isChecked) }
        }

        btnRequestScope.setOnClickListener {
            app.requestMissingScope { _, message ->
                runOnUiThread {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }

        btnFeaturePrivacy.setOnClickListener {
            repository.updateConfig { it.copy(recentsPrivacyEnabled = !it.recentsPrivacyEnabled) }
        }
        btnFeatureAwake.setOnClickListener {
            repository.updateConfig { it.copy(keepAwakeEnabled = !it.keepAwakeEnabled) }
        }
        btnFeatureRefresh.setOnClickListener {
            repository.updateConfig { it.copy(refreshRateEnabled = !it.refreshRateEnabled) }
        }

        tvPrivacyModeBadge.setOnClickListener { showPrivacyModeDialog() }
        tvDefaultHzBadge.setOnClickListener { showDefaultHzDialog() }

        chipPresetPrivacy.setOnClickListener {
            val res = repository.applyPreset(PresetLibrary.PresetType.PRIVACY_COMMON, installedApps.keys)
            Toast.makeText(
                this,
                "已为 ${res.matchedPackages.size} 个常用隐私应用启用遮罩（新增 ${res.newlyEnabledCount} 个）",
                Toast.LENGTH_SHORT
            ).show()
        }
        chipPresetReading.setOnClickListener {
            val res = repository.applyPreset(PresetLibrary.PresetType.READING_KEEP_AWAKE, installedApps.keys)
            Toast.makeText(
                this,
                "已为 ${res.matchedPackages.size} 个阅读/地图应用启用保持常亮（新增 ${res.newlyEnabledCount} 个）",
                Toast.LENGTH_SHORT
            ).show()
        }
        chipPresetAll120Hz.setOnClickListener {
            val res = repository.applyPreset(PresetLibrary.PresetType.ALL_APPS_120HZ, installedApps.keys)
            val enabled = res.globalToggleState == true
            Toast.makeText(
                this,
                if (enabled) "已开启全应用 ${res.config.defaultTargetHz}Hz（自动排除相机与输入法）" else "已关闭全应用高刷模式",
                Toast.LENGTH_SHORT
            ).show()
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                currentQuery = s?.toString().orEmpty()
                btnClearSearch.visibility = if (currentQuery.isEmpty()) View.GONE else View.VISIBLE
                refreshFilteredList(repository.currentConfig)
            }
        })
        btnClearSearch.setOnClickListener {
            etSearch.setText("")
        }

        chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: R.id.chipTabAll
            currentTab = when (checkedId) {
                R.id.chipTabConfigured -> AppSearchFilter.FilterTab.CONFIGURED
                R.id.chipTabPrivacy -> AppSearchFilter.FilterTab.RECENTS_PRIVACY
                R.id.chipTabKeepAwake -> AppSearchFilter.FilterTab.KEEP_AWAKE
                R.id.chipTabHighRefresh -> AppSearchFilter.FilterTab.HIGH_REFRESH
                else -> AppSearchFilter.FilterTab.ALL
            }
            refreshFilteredList(repository.currentConfig)
        }
    }

    private fun setupRecyclerView() {
        adapter = AppRuleAdapter(
            packageManager = packageManager,
            uiScope = lifecycleScope,
            onTogglePrivacy = { entry -> repository.toggleRecentsPrivacy(entry.packageName) },
            onToggleKeepAwake = { entry -> repository.toggleKeepAwake(entry.packageName) },
            onToggleHighRefresh = { entry -> repository.toggleHighRefreshRate(entry.packageName) },
            onOpenDetail = { entry -> showAppRuleDetailDialog(entry) }
        )
        rvApps.layoutManager = LinearLayoutManager(this)
        rvApps.adapter = adapter
        rvApps.itemAnimator = null
    }

    private fun observeState() {
        lifecycleScope.launch {
            app.serviceState.collect { state ->
                renderServiceState(state)
            }
        }
        lifecycleScope.launch {
            repository.configFlow.collect { cfg ->
                renderConfig(cfg)
            }
        }
    }

    private fun renderServiceState(state: XposedServiceState) {
        val pillBg = tvStatusPill.background?.mutate() as? GradientDrawable
        if (state.connected) {
            tvStatusPill.text = getString(
                R.string.status_active_format,
                state.frameworkName.ifBlank { "LSPosed" },
                state.frameworkVersion,
                state.apiVersion
            )
            pillBg?.setColor(ContextCompat.getColor(this, R.color.status_ok_bg))
            tvStatusPill.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))

            if (state.isScopeComplete) {
                val targetNote = if (state.runningTargets.isNotEmpty()) {
                    " · ${state.runningTargets.size} 个系统进程已注入"
                } else {
                    ""
                }
                tvScopeSummary.text = getString(R.string.status_scope_ready) + targetNote
                btnRequestScope.visibility = View.GONE
            } else {
                tvScopeSummary.text = getString(
                    R.string.status_scope_missing,
                    state.missingScopes.joinToString(", ")
                )
                btnRequestScope.visibility = View.VISIBLE
            }
        } else {
            tvStatusPill.setText(R.string.status_inactive)
            pillBg?.setColor(ContextCompat.getColor(this, R.color.status_warn_bg))
            tvStatusPill.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
            tvScopeSummary.setText(R.string.status_waiting_hint)
            btnRequestScope.visibility = View.GONE
        }
        if (pillBg != null) {
            tvStatusPill.background = pillBg
        }
    }

    private fun renderConfig(cfg: AppVaultConfig) {
        bindingUi = true
        try {
            switchGlobalEnabled.isChecked = cfg.globalEnabled
            chipPresetAll120Hz.isChecked = cfg.global120HzAllApps
        } finally {
            bindingUi = false
        }

        val statsSuffix = if (cfg.global120HzAllApps) " (全局)" else ""
        tvRuleStats.text = getString(
            R.string.status_stats_format,
            cfg.recentsProtectedCount,
            cfg.keepAwakeCount,
            cfg.highRefreshCount
        ) + statsSuffix

        val masterAlpha = if (cfg.globalEnabled) 1f else 0.55f
        styleFeaturePill(
            container = btnFeaturePrivacy,
            icon = ivFeaturePrivacy,
            label = tvFeaturePrivacy,
            active = cfg.globalEnabled && cfg.recentsPrivacyEnabled,
            activeBgRes = R.color.toggle_privacy_bg,
            activeFgRes = R.color.toggle_privacy_fg,
            alpha = masterAlpha
        )
        styleFeaturePill(
            container = btnFeatureAwake,
            icon = ivFeatureAwake,
            label = tvFeatureAwake,
            active = cfg.globalEnabled && cfg.keepAwakeEnabled,
            activeBgRes = R.color.toggle_awake_bg,
            activeFgRes = R.color.toggle_awake_fg,
            alpha = masterAlpha
        )
        styleFeaturePill(
            container = btnFeatureRefresh,
            icon = ivFeatureRefresh,
            label = tvFeatureRefresh,
            active = cfg.globalEnabled && cfg.refreshRateEnabled,
            activeBgRes = R.color.toggle_hz_bg,
            activeFgRes = R.color.toggle_hz_fg,
            alpha = masterAlpha
        )

        tvPrivacyModeBadge.text = "隐私策略: ${cfg.recentsPrivacyMode.displayName}"
        tvDefaultHzBadge.text = "默认 ${cfg.defaultTargetHz}Hz"

        adapter.updatePolicyHints(cfg)
        syncMenuChecks()
        refreshFilteredList(cfg)
    }

    private fun styleFeaturePill(
        container: LinearLayout,
        icon: ImageView,
        label: TextView,
        active: Boolean,
        activeBgRes: Int,
        activeFgRes: Int,
        alpha: Float
    ) {
        val bgColor = ContextCompat.getColor(
            this,
            if (active) activeBgRes else R.color.toggle_inactive_bg
        )
        val fgColor = ContextCompat.getColor(
            this,
            if (active) activeFgRes else R.color.toggle_inactive_fg
        )
        val bg = container.background?.mutate() as? GradientDrawable
        if (bg != null) {
            bg.setColor(bgColor)
            container.background = bg
        }
        container.alpha = alpha
        label.setTextColor(fgColor)
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(fgColor))
    }

    private fun loadInstalledApps() {
        layoutLoading.visibility = View.VISIBLE
        tvEmpty.visibility = View.GONE

        lifecycleScope.launch(Dispatchers.IO) {
            val pm = packageManager
            val map = LinkedHashMap<String, InstalledAppInfo>()

            // 1. Launcher apps (explicitly visible via <queries> on Android 11-16)
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = runCatching {
                pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            }.getOrDefault(emptyList())

            for (ri in activities) {
                val ai = ri.activityInfo?.applicationInfo ?: continue
                val pkg = ai.packageName ?: continue
                if (pkg == packageName || map.containsKey(pkg)) continue
                val label = runCatching { ri.loadLabel(pm).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                map[pkg] = InstalledAppInfo(pkg, label, isSystem)
            }

            // 2. Supplement with visible installed applications
            val apps = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
            for (ai in apps) {
                val pkg = ai.packageName ?: continue
                if (pkg == packageName || map.containsKey(pkg)) continue
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                    (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                val label = runCatching { pm.getApplicationLabel(ai).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: pkg
                map[pkg] = InstalledAppInfo(pkg, label, isSystem)
            }

            withContext(Dispatchers.Main) {
                installedApps = map
                appsLoaded = true
                layoutLoading.visibility = View.GONE
                refreshFilteredList(repository.currentConfig)
            }
        }
    }

    private fun refreshFilteredList(cfg: AppVaultConfig) {
        if (!appsLoaded) return

        val entries = ArrayList<AppSearchFilter.AppListEntry>(installedApps.size + cfg.rules.size)
        for ((pkg, info) in installedApps) {
            entries.add(
                AppSearchFilter.AppListEntry(
                    packageName = pkg,
                    label = info.label,
                    isSystemApp = info.isSystemApp,
                    rule = cfg.ruleFor(pkg),
                    isInstalled = true
                )
            )
        }
        // Include preset / configured rules whose target app is not yet installed
        for ((pkg, rule) in cfg.rules) {
            if (!installedApps.containsKey(pkg) && rule.hasAnyRule) {
                entries.add(
                    AppSearchFilter.AppListEntry(
                        packageName = pkg,
                        label = pkg.substringAfterLast('.'),
                        isSystemApp = false,
                        rule = rule,
                        isInstalled = false
                    )
                )
            }
        }

        val filtered = AppSearchFilter.filterAndSort(
            entries = entries,
            query = currentQuery,
            tab = currentTab,
            showSystemApps = showSystemApps
        )
        adapter.submitList(filtered)
        tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showPrivacyModeDialog() {
        val modes = RecentsPrivacyMode.entries
        val labels = modes.map { "${it.displayName}\n${it.description}" }.toTypedArray()
        val currentIdx = modes.indexOf(repository.currentConfig.recentsPrivacyMode).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.label_privacy_mode)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val selected = modes[which]
                repository.updateConfig { it.copy(recentsPrivacyMode = selected) }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showDefaultHzDialog() {
        val rates = AppVaultConfig.SUPPORTED_REFRESH_RATES
        val labels = rates.map { "${it}Hz" }.toTypedArray()
        val currentIdx = rates.indexOf(repository.currentConfig.defaultTargetHz).coerceAtLeast(1)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.label_default_hz)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val hz = rates[which]
                repository.updateConfig { it.copy(defaultTargetHz = hz) }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showAppRuleDetailDialog(entry: AppSearchFilter.AppListEntry) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_app_rule_detail, null)
        val tvDetailPkg = view.findViewById<TextView>(R.id.tvDetailPkg)
        val switchPrivacy = view.findViewById<MaterialSwitch>(R.id.switchDetailPrivacy)
        val switchAwake = view.findViewById<MaterialSwitch>(R.id.switchDetailAwake)
        val switchHz = view.findViewById<MaterialSwitch>(R.id.switchDetailHz)
        val chipGroupHz = view.findViewById<ChipGroup>(R.id.chipGroupDetailHz)
        val chipHzGlobal = view.findViewById<Chip>(R.id.chipHzGlobal)

        val currentCfg = repository.currentConfig
        val rule = currentCfg.ruleFor(entry.packageName)

        tvDetailPkg.text = entry.packageName
        switchPrivacy.isChecked = rule.recentsPrivacy
        switchAwake.isChecked = rule.keepAwake
        switchHz.isChecked = rule.highRefreshRate
        chipHzGlobal.text = getString(R.string.dialog_rule_hz_follow_global, currentCfg.defaultTargetHz)

        val initialChipId = when (rule.preferredHz) {
            90 -> R.id.chipHz90
            120 -> R.id.chipHz120
            144 -> R.id.chipHz144
            else -> R.id.chipHzGlobal
        }
        chipGroupHz.check(initialChipId)
        chipGroupHz.visibility = if (rule.highRefreshRate) View.VISIBLE else View.GONE

        switchHz.setOnCheckedChangeListener { _, checked ->
            chipGroupHz.visibility = if (checked) View.VISIBLE else View.GONE
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(entry.label)
            .setView(view)
            .setPositiveButton(R.string.dialog_save) { _, _ ->
                val selectedHz = when (chipGroupHz.checkedChipId) {
                    R.id.chipHz90 -> 90
                    R.id.chipHz120 -> 120
                    R.id.chipHz144 -> 144
                    else -> 0
                }
                val nextRule = AppRule(
                    packageName = entry.packageName,
                    recentsPrivacy = switchPrivacy.isChecked,
                    keepAwake = switchAwake.isChecked,
                    highRefreshRate = switchHz.isChecked,
                    preferredHz = if (switchHz.isChecked) selectedHz else 0
                )
                repository.updateRule(nextRule)
            }
            .setNeutralButton(R.string.dialog_clear_rule) { _, _ ->
                repository.updateRule(AppRule(packageName = entry.packageName))
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showDiagnosticsDialog() {
        val report = app.buildDiagnosticsReport()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_diagnostics_title)
            .setMessage(report)
            .setPositiveButton(R.string.dialog_copy) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("AppVault Diagnostics", report))
                Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.dialog_close, null)
            .show()
    }

    private fun confirmResetRules() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_reset_title)
            .setMessage(R.string.dialog_reset_message)
            .setPositiveButton(R.string.dialog_reset_confirm) { _, _ ->
                repository.clearAllRules()
                Toast.makeText(this, R.string.toast_rules_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(this, "$packageName.MainActivityLauncher")

    private fun isLauncherIconHidden(): Boolean {
        val state = packageManager.getComponentEnabledSetting(launcherAliasComponent())
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun toggleLauncherIcon() {
        val hide = !isLauncherIconHidden()
        val newState = if (hide) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        packageManager.setComponentEnabledSetting(
            launcherAliasComponent(),
            newState,
            PackageManager.DONT_KILL_APP
        )
        Toast.makeText(
            this,
            if (hide) R.string.toast_launcher_hidden else R.string.toast_launcher_shown,
            Toast.LENGTH_LONG
        ).show()
    }
}
