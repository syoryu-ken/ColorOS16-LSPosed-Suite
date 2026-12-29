package io.github.volumepro.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import io.github.volumepro.BuildConfig
import io.github.volumepro.R
import io.github.volumepro.model.AppVolumeRule
import io.github.volumepro.model.VolumeConfig
import io.github.volumepro.model.VolumeMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val repository: VolumeProRepository
        get() = VolumeProApp.instance.repository

    private lateinit var rootCoordinator: CoordinatorLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var tvVersionBadge: TextView

    // Hero Simulator
    private lateinit var tvAcousticTier: TextView
    private lateinit var tvSimReadout: TextView
    private lateinit var tvSimGranularity: TextView
    private lateinit var stepVisualizer: FineStepVisualizerView
    private lateinit var btnSimMinus: MaterialButton
    private lateinit var sliderSimVolume: Slider
    private lateinit var btnSimPlus: MaterialButton
    private lateinit var tvDeviceCurrentMax: TextView

    // Status & Scope
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var tvStatusPill: TextView
    private lateinit var tvScopeSystem: TextView
    private lateinit var tvScopeSystemUi: TextView
    private lateinit var btnRequestScopes: MaterialButton
    private lateinit var switchMasterEnabled: MaterialSwitch

    // Media & Hardware Keys
    private lateinit var toggleGroupSteps: MaterialButtonToggleGroup
    private lateinit var switchForceMedia: MaterialSwitch
    private lateinit var switchDisableSafe: MaterialSwitch

    // Volume Dialog Timeout
    private lateinit var switchDialogTimeout: MaterialSwitch
    private lateinit var layoutTimeoutControls: LinearLayout
    private lateinit var tvTimeoutValue: TextView
    private lateinit var sliderDialogTimeout: Slider
    private lateinit var btnTimeout1200: MaterialButton
    private lateinit var btnTimeout1800: MaterialButton
    private lateinit var btnTimeout3000: MaterialButton
    private lateinit var btnTimeout5000: MaterialButton

    // Per-App Rules
    private lateinit var tvRuleCountBadge: TextView
    private lateinit var switchAppProfiles: MaterialSwitch
    private lateinit var switchRestoreExit: MaterialSwitch
    private lateinit var switchSmoothRamp: MaterialSwitch
    private lateinit var tvEmptyRules: TextView
    private lateinit var layoutAppRulesContainer: LinearLayout
    private lateinit var btnAddAppRule: MaterialButton

    // Tools
    private lateinit var btnRestartSystemUi: MaterialButton
    private lateinit var btnViewLogs: MaterialButton
    private lateinit var switchHideIcon: MaterialSwitch

    private var isBindingUi = false
    private var simMaxSteps = VolumeMath.DEFAULT_MEDIA_STEPS
    private var simStep = 14
    private var isDraggingTimeout = false
    private val appIconCache = HashMap<String, Drawable?>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        setupListeners()
        observeState()

        tvVersionBadge.text = "v${BuildConfig.VERSION_NAME}"
        updateDeviceVolumeSummary(repository.config.value)
        renderSimulator()
    }

    override fun onResume() {
        super.onResume()
        repository.refreshScopes()
        updateDeviceVolumeSummary(repository.config.value)
        syncHideIconSwitch()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            rootCoordinator.postDelayed({
                updateDeviceVolumeSummary(repository.config.value)
            }, 80L)
        }
        return handled
    }

    private fun bindViews() {
        rootCoordinator = findViewById(R.id.rootCoordinator)
        contentContainer = findViewById(R.id.contentContainer)
        tvVersionBadge = findViewById(R.id.tvVersionBadge)

        tvAcousticTier = findViewById(R.id.tvAcousticTier)
        tvSimReadout = findViewById(R.id.tvSimReadout)
        tvSimGranularity = findViewById(R.id.tvSimGranularity)
        stepVisualizer = findViewById(R.id.stepVisualizer)
        btnSimMinus = findViewById(R.id.btnSimMinus)
        sliderSimVolume = findViewById(R.id.sliderSimVolume)
        btnSimPlus = findViewById(R.id.btnSimPlus)
        tvDeviceCurrentMax = findViewById(R.id.tvDeviceCurrentMax)

        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        tvStatusPill = findViewById(R.id.tvStatusPill)
        tvScopeSystem = findViewById(R.id.tvScopeSystem)
        tvScopeSystemUi = findViewById(R.id.tvScopeSystemUi)
        btnRequestScopes = findViewById(R.id.btnRequestScopes)
        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)

        toggleGroupSteps = findViewById(R.id.toggleGroupSteps)
        switchForceMedia = findViewById(R.id.switchForceMedia)
        switchDisableSafe = findViewById(R.id.switchDisableSafe)

        switchDialogTimeout = findViewById(R.id.switchDialogTimeout)
        layoutTimeoutControls = findViewById(R.id.layoutTimeoutControls)
        tvTimeoutValue = findViewById(R.id.tvTimeoutValue)
        sliderDialogTimeout = findViewById(R.id.sliderDialogTimeout)
        btnTimeout1200 = findViewById(R.id.btnTimeout1200)
        btnTimeout1800 = findViewById(R.id.btnTimeout1800)
        btnTimeout3000 = findViewById(R.id.btnTimeout3000)
        btnTimeout5000 = findViewById(R.id.btnTimeout5000)

        tvRuleCountBadge = findViewById(R.id.tvRuleCountBadge)
        switchAppProfiles = findViewById(R.id.switchAppProfiles)
        switchRestoreExit = findViewById(R.id.switchRestoreExit)
        switchSmoothRamp = findViewById(R.id.switchSmoothRamp)
        tvEmptyRules = findViewById(R.id.tvEmptyRules)
        layoutAppRulesContainer = findViewById(R.id.layoutAppRulesContainer)
        btnAddAppRule = findViewById(R.id.btnAddAppRule)

        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)
        btnViewLogs = findViewById(R.id.btnViewLogs)
        switchHideIcon = findViewById(R.id.switchHideIcon)
    }

    private fun applyEdgeToEdgeInsets() {
        val baseTop = dpToPx(16)
        val baseBottom = dpToPx(28)
        ViewCompat.setOnApplyWindowInsetsListener(contentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                top = bars.top + baseTop,
                bottom = bars.bottom + baseBottom
            )
            insets
        }
    }

    private fun setupListeners() {
        // Simulator controls
        sliderSimVolume.addOnChangeListener { view, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val next = value.toInt().coerceIn(0, simMaxSteps)
            if (next != simStep) {
                simStep = next
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                renderSimulator()
            }
        }

        btnSimMinus.setOnClickListener { v ->
            if (simStep > 0) {
                simStep -= 1
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                renderSimulator()
            }
        }

        btnSimPlus.setOnClickListener { v ->
            if (simStep < simMaxSteps) {
                simStep += 1
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                renderSimulator()
            }
        }

        // Scope request
        btnRequestScopes.setOnClickListener {
            repository.requestMissingScopes(
                onApproved = { approved ->
                    runOnUiThread {
                        val text = if (approved.isEmpty()) {
                            "全部所需作用域均已授予"
                        } else {
                            "已授予作用域：${approved.joinToString(", ")}，重启后生效"
                        }
                        showSnackbar(text)
                    }
                },
                onFailed = { msg ->
                    runOnUiThread {
                        showSnackbar("作用域申请未完成：$msg")
                    }
                }
            )
        }

        // Master switch
        switchMasterEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) repository.setMasterEnabled(isChecked)
        }

        // Fine steps toggle group
        toggleGroupSteps.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (!isChecked || isBindingUi) return@addOnButtonCheckedListener
            val steps = when (checkedId) {
                R.id.btnStep15 -> 15
                R.id.btnStep30 -> 30
                R.id.btnStep45 -> 45
                R.id.btnStep60 -> 60
                else -> VolumeMath.DEFAULT_MEDIA_STEPS
            }
            group.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            repository.setMediaSteps(steps)
        }

        switchForceMedia.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) repository.setForceMediaDefault(isChecked)
        }

        switchDisableSafe.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) repository.setDisableSafeVolume(isChecked)
        }

        // Dialog timeout controls
        switchDialogTimeout.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) repository.setDialogTimeoutEnabled(isChecked)
        }

        sliderDialogTimeout.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val ms = VolumeMath.clampDialogTimeoutMs(value.toInt())
            updateTimeoutReadout(ms)
        }

        sliderDialogTimeout.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {
                isDraggingTimeout = true
            }

            override fun onStopTrackingTouch(slider: Slider) {
                isDraggingTimeout = false
                val ms = VolumeMath.clampDialogTimeoutMs(slider.value.toInt())
                repository.setDialogTimeoutMs(ms)
            }
        })

        val presetClick: (Int) -> View.OnClickListener = { ms ->
            View.OnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                repository.setDialogTimeoutMs(ms)
            }
        }
        btnTimeout1200.setOnClickListener(presetClick(1200))
        btnTimeout1800.setOnClickListener(presetClick(1800))
        btnTimeout3000.setOnClickListener(presetClick(3000))
        btnTimeout5000.setOnClickListener(presetClick(5000))

        // Per-app rules switches & add button
        switchAppProfiles.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) repository.setAppProfilesEnabled(isChecked)
        }

        switchRestoreExit.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) repository.setRestoreVolumeOnExit(isChecked)
        }

        switchSmoothRamp.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) repository.setSmoothTransition(isChecked)
        }

        btnAddAppRule.setOnClickListener {
            showAppPickerDialog()
        }

        // Tools
        btnRestartSystemUi.setOnClickListener {
            confirmRestartSystemUi()
        }

        btnViewLogs.setOnClickListener {
            showLogsDialog()
        }

        syncHideIconSwitch()
        switchHideIcon.setOnCheckedChangeListener { _, isChecked ->
            if (!isBindingUi) {
                setLauncherIconHidden(isChecked)
                showSnackbar(
                    if (isChecked) "已隐藏桌面图标，可从 LSPosed 模块列表打开"
                    else "已恢复桌面启动图标"
                )
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    repository.serviceState.collect { state ->
                        renderServiceState(state)
                    }
                }
                launch {
                    repository.config.collect { cfg ->
                        renderConfig(cfg)
                    }
                }
            }
        }
    }

    private fun renderServiceState(state: ServiceState) {
        if (state.isBound) {
            tvStatusTitle.setText(R.string.status_active_title)
            tvStatusDetail.text = String.format(
                Locale.US,
                "%s %s · API %d · RemotePreferences 实时同步已就绪",
                state.frameworkName.ifBlank { "LSPosed" },
                state.frameworkVersion,
                state.apiVersion
            )
            tvStatusPill.text = "已激活"
            tvStatusPill.setBackgroundResource(R.drawable.bg_pill_ok)
            tvStatusPill.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))
        } else {
            tvStatusTitle.setText(R.string.status_inactive_title)
            tvStatusDetail.setText(R.string.status_inactive_detail)
            tvStatusPill.text = "未激活"
            tvStatusPill.setBackgroundResource(R.drawable.bg_pill_warn)
            tvStatusPill.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
        }

        applyScopeBadge(
            view = tvScopeSystem,
            name = "system",
            granted = state.isBound && state.hasSystemScope
        )
        applyScopeBadge(
            view = tvScopeSystemUi,
            name = "SystemUI",
            granted = state.isBound && state.hasSystemUiScope
        )

        btnRequestScopes.visibility =
            if (state.isBound && state.missingRequiredScopes.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun applyScopeBadge(view: TextView, name: String, granted: Boolean) {
        val statusText = getString(if (granted) R.string.scope_granted else R.string.scope_missing)
        view.text = "$name · $statusText"
        view.setBackgroundResource(if (granted) R.drawable.bg_pill_ok else R.drawable.bg_pill_warn)
        view.setTextColor(
            ContextCompat.getColor(
                this,
                if (granted) R.color.status_ok_fg else R.color.status_warn_fg
            )
        )
    }

    private fun renderConfig(cfg: VolumeConfig) {
        isBindingUi = true
        try {
            if (switchMasterEnabled.isChecked != cfg.masterEnabled) {
                switchMasterEnabled.isChecked = cfg.masterEnabled
            }

            val stepButtonId = when (VolumeMath.sanitizeSteps(cfg.mediaSteps)) {
                15 -> R.id.btnStep15
                30 -> R.id.btnStep30
                45 -> R.id.btnStep45
                60 -> R.id.btnStep60
                else -> R.id.btnStep30
            }
            if (toggleGroupSteps.checkedButtonId != stepButtonId) {
                toggleGroupSteps.check(stepButtonId)
            }

            if (simMaxSteps != cfg.mediaSteps) {
                simStep = VolumeMath.scaleIndex(simStep, simMaxSteps, cfg.mediaSteps)
                simMaxSteps = cfg.mediaSteps
            }
            renderSimulator()

            if (switchForceMedia.isChecked != cfg.forceMediaDefault) {
                switchForceMedia.isChecked = cfg.forceMediaDefault
            }
            if (switchDisableSafe.isChecked != cfg.disableSafeVolume) {
                switchDisableSafe.isChecked = cfg.disableSafeVolume
            }

            if (switchDialogTimeout.isChecked != cfg.dialogTimeoutEnabled) {
                switchDialogTimeout.isChecked = cfg.dialogTimeoutEnabled
            }
            layoutTimeoutControls.alpha = if (cfg.dialogTimeoutEnabled) 1f else 0.45f
            sliderDialogTimeout.isEnabled = cfg.dialogTimeoutEnabled
            btnTimeout1200.isEnabled = cfg.dialogTimeoutEnabled
            btnTimeout1800.isEnabled = cfg.dialogTimeoutEnabled
            btnTimeout3000.isEnabled = cfg.dialogTimeoutEnabled
            btnTimeout5000.isEnabled = cfg.dialogTimeoutEnabled

            if (!isDraggingTimeout) {
                val clampedMs = VolumeMath.clampDialogTimeoutMs(cfg.dialogTimeoutMs)
                val steppedMs = ((clampedMs + 50) / 100) * 100
                sliderDialogTimeout.value = steppedMs.toFloat().coerceIn(
                    sliderDialogTimeout.valueFrom,
                    sliderDialogTimeout.valueTo
                )
                updateTimeoutReadout(clampedMs)
            }

            if (switchAppProfiles.isChecked != cfg.appProfilesEnabled) {
                switchAppProfiles.isChecked = cfg.appProfilesEnabled
            }
            if (switchRestoreExit.isChecked != cfg.restoreVolumeOnExit) {
                switchRestoreExit.isChecked = cfg.restoreVolumeOnExit
            }
            if (switchSmoothRamp.isChecked != cfg.smoothTransition) {
                switchSmoothRamp.isChecked = cfg.smoothTransition
            }
            switchRestoreExit.isEnabled = cfg.appProfilesEnabled
            switchSmoothRamp.isEnabled = cfg.appProfilesEnabled

            renderAppRules(cfg)
            updateDeviceVolumeSummary(cfg)
        } finally {
            isBindingUi = false
        }
    }

    private fun renderSimulator() {
        val safeMax = simMaxSteps.coerceAtLeast(1)
        val safeStep = simStep.coerceIn(0, safeMax)
        simStep = safeStep

        // Keep slider value <= valueTo BEFORE shrinking valueTo to prevent Material Slider crash
        if (sliderSimVolume.value > safeMax.toFloat()) {
            sliderSimVolume.value = safeStep.toFloat()
        }
        if (sliderSimVolume.valueTo != safeMax.toFloat()) {
            sliderSimVolume.valueTo = safeMax.toFloat()
        }
        if (sliderSimVolume.value != safeStep.toFloat()) {
            sliderSimVolume.value = safeStep.toFloat()
        }

        val percent = VolumeMath.indexToPercent(safeStep, safeMax)
        tvSimReadout.text = String.format(Locale.US, "%d / %d · %d%%", safeStep, safeMax, percent)
        tvAcousticTier.text = VolumeMath.acousticLevelLabel(percent)
        tvSimGranularity.text = getString(
            R.string.hero_hint_format,
            VolumeMath.stepGranularityPercent(safeMax),
            safeMax / 15.0
        )
        stepVisualizer.setProgress(safeStep, safeMax)
        btnSimMinus.isEnabled = safeStep > 0
        btnSimPlus.isEnabled = safeStep < safeMax
    }

    private fun updateDeviceVolumeSummary(cfg: VolumeConfig) {
        val audioManager = getSystemService(AudioManager::class.java)
        if (audioManager == null) {
            tvDeviceCurrentMax.text = "本机当前系统媒体步进：不可用"
            return
        }
        val cur = runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        val max = runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15)
        val aligned = if (max == cfg.mediaSteps) "已对齐" else "配置目标 ${cfg.mediaSteps} 级"
        tvDeviceCurrentMax.text = String.format(
            Locale.US,
            "本机当前系统媒体步进：%d / %d 级（%s）",
            cur,
            max,
            aligned
        )
    }

    private fun updateTimeoutReadout(timeoutMs: Int) {
        tvTimeoutValue.text = String.format(
            Locale.US,
            "%.1f 秒 · %d ms",
            timeoutMs / 1000.0,
            timeoutMs
        )
    }

    private fun renderAppRules(cfg: VolumeConfig) {
        val rules = cfg.appRules
        tvRuleCountBadge.text = "${rules.size} 条规则"
        tvEmptyRules.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE

        layoutAppRulesContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val maxSteps = VolumeMath.sanitizeSteps(cfg.mediaSteps)

        for (rule in rules) {
            val itemView = inflater.inflate(R.layout.item_app_rule, layoutAppRulesContainer, false)
            val ivIcon = itemView.findViewById<ImageView>(R.id.ivRuleAppIcon)
            val tvName = itemView.findViewById<TextView>(R.id.tvRuleAppName)
            val tvPkg = itemView.findViewById<TextView>(R.id.tvRulePackage)
            val tvBadge = itemView.findViewById<TextView>(R.id.tvRuleTargetBadge)
            val swEnabled = itemView.findViewById<MaterialSwitch>(R.id.switchRuleEnabled)
            val btnDelete = itemView.findViewById<ImageButton>(R.id.btnDeleteRule)

            val icon = loadAppIconCached(rule.packageName)
            if (icon != null) {
                ivIcon.setImageDrawable(icon)
            } else {
                ivIcon.setImageResource(R.drawable.ic_app_placeholder)
            }

            tvName.text = rule.appLabel
            tvPkg.text = rule.packageName
            val stepIdx = VolumeMath.percentToIndex(rule.volumePercent, maxSteps)
            tvBadge.text = if (rule.volumePercent == 0) {
                "静音 · 0/$maxSteps 级"
            } else {
                "${rule.volumePercent}% · $stepIdx/$maxSteps 级"
            }

            itemView.alpha = if (rule.enabled) 1f else 0.6f
            swEnabled.isChecked = rule.enabled
            swEnabled.setOnCheckedChangeListener { _, isChecked ->
                repository.setAppRuleEnabled(rule.packageName, isChecked)
            }

            itemView.setOnClickListener {
                showRuleEditorDialog(
                    packageName = rule.packageName,
                    appLabel = rule.appLabel,
                    icon = icon,
                    initialPercent = rule.volumePercent,
                    initialEnabled = rule.enabled
                )
            }

            btnDelete.setOnClickListener {
                val removed = repository.removeAppRule(rule.packageName)
                if (removed != null) {
                    Snackbar.make(rootCoordinator, "已删除「${removed.appLabel}」规则", Snackbar.LENGTH_LONG)
                        .setAction("撤销") {
                            repository.upsertAppRule(removed)
                        }
                        .show()
                }
            }

            layoutAppRulesContainer.addView(itemView)
        }
    }

    private fun showAppPickerDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_app_picker, null)
        val etSearch = dialogView.findViewById<TextInputEditText>(R.id.etSearchApp)
        val tvStatus = dialogView.findViewById<TextView>(R.id.tvPickerStatus)
        val lvApps = dialogView.findViewById<ListView>(R.id.lvInstalledApps)

        val adapter = AppPickerAdapter()
        lvApps.adapter = adapter

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("选择应用配置自动音量")
            .setView(dialogView)
            .setNegativeButton("取消", null)
            .create()

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                adapter.filter(s?.toString().orEmpty())
                tvStatus.text = "匹配到 ${adapter.count} 个应用（点击配置目标音量）"
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        lvApps.setOnItemClickListener { _, _, position, _ ->
            val selected = adapter.getItem(position)
            dialog.dismiss()
            val existing = repository.config.value.appRules.firstOrNull {
                it.packageName == selected.packageName
            }
            showRuleEditorDialog(
                packageName = selected.packageName,
                appLabel = selected.label,
                icon = selected.icon,
                initialPercent = existing?.volumePercent ?: 30,
                initialEnabled = existing?.enabled ?: true
            )
        }

        dialog.show()

        val configuredSet = repository.config.value.appRules.map { it.packageName }.toSet()
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) {
                queryLaunchableApps(configuredSet)
            }
            if (!dialog.isShowing) return@launch
            adapter.submitList(apps)
            tvStatus.text = if (apps.isEmpty()) {
                "未读取到可用应用列表"
            } else {
                "共 ${apps.size} 个应用（点击配置目标音量）"
            }
        }
    }

    private fun queryLaunchableApps(configuredPackages: Set<String>): List<InstalledAppInfo> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())

        val seen = LinkedHashMap<String, InstalledAppInfo>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == packageName || seen.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm)?.toString() }.getOrNull()
                ?.trim()
                ?.ifEmpty { pkg }
                ?: pkg
            val icon = runCatching { ri.loadIcon(pm) }.getOrNull()
            if (icon != null) {
                synchronized(appIconCache) {
                    appIconCache[pkg] = icon
                }
            }
            seen[pkg] = InstalledAppInfo(
                packageName = pkg,
                label = label,
                icon = icon,
                alreadyConfigured = pkg in configuredPackages
            )
        }

        return seen.values.sortedWith(
            compareByDescending<InstalledAppInfo> { it.alreadyConfigured }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }
        )
    }

    private fun showRuleEditorDialog(
        packageName: String,
        appLabel: String,
        icon: Drawable?,
        initialPercent: Int,
        initialEnabled: Boolean
    ) {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_app_rule_editor, null)
        val ivIcon = view.findViewById<ImageView>(R.id.ivEditorAppIcon)
        val tvName = view.findViewById<TextView>(R.id.tvEditorAppName)
        val tvPkg = view.findViewById<TextView>(R.id.tvEditorPackageName)
        val tvReadout = view.findViewById<TextView>(R.id.tvEditorReadout)
        val tvTier = view.findViewById<TextView>(R.id.tvEditorTier)
        val slider = view.findViewById<Slider>(R.id.sliderRulePercent)
        val btn0 = view.findViewById<MaterialButton>(R.id.btnPreset0)
        val btn25 = view.findViewById<MaterialButton>(R.id.btnPreset25)
        val btn40 = view.findViewById<MaterialButton>(R.id.btnPreset40)
        val btn60 = view.findViewById<MaterialButton>(R.id.btnPreset60)
        val btn80 = view.findViewById<MaterialButton>(R.id.btnPreset80)

        if (icon != null) {
            ivIcon.setImageDrawable(icon)
        } else {
            ivIcon.setImageResource(R.drawable.ic_app_placeholder)
        }
        tvName.text = appLabel
        tvPkg.text = packageName

        val maxSteps = VolumeMath.sanitizeSteps(repository.config.value.mediaSteps)
        val startPercent = VolumeMath.clampPercent(initialPercent)

        fun updateReadout(pct: Int) {
            val clamped = VolumeMath.clampPercent(pct)
            val idx = VolumeMath.percentToIndex(clamped, maxSteps)
            tvReadout.text = if (clamped == 0) {
                "静音 · 0 / $maxSteps 级"
            } else {
                "$clamped% · $idx / $maxSteps 级"
            }
            tvTier.text = VolumeMath.acousticLevelLabel(clamped)
        }

        slider.value = startPercent.toFloat()
        updateReadout(startPercent)

        slider.addOnChangeListener { _, value, _ ->
            updateReadout(value.toInt())
        }

        val bindPreset: (MaterialButton, Int) -> Unit = { btn, pct ->
            btn.setOnClickListener { v ->
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                slider.value = pct.toFloat()
            }
        }
        bindPreset(btn0, 0)
        bindPreset(btn25, 25)
        bindPreset(btn40, 40)
        bindPreset(btn60, 60)
        bindPreset(btn80, 80)

        MaterialAlertDialogBuilder(this)
            .setTitle("配置应用自动音量")
            .setView(view)
            .setPositiveButton("保存规则") { _, _ ->
                val pct = VolumeMath.clampPercent(slider.value.toInt())
                repository.upsertAppRule(
                    AppVolumeRule(
                        packageName = packageName,
                        appLabel = appLabel,
                        volumePercent = pct,
                        enabled = initialEnabled
                    )
                )
                showSnackbar("已保存「$appLabel」规则：$pct%")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmRestartSystemUi() {
        MaterialAlertDialogBuilder(this)
            .setTitle("重启系统界面 (SystemUI)")
            .setMessage("将通过 Root 权限重启 com.android.systemui 以立即应用音量面板与刻度变更，屏幕会短暂闪黑 1–2 秒。是否继续？")
            .setPositiveButton("立即重启") { _, _ ->
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runRootCommand("killall com.android.systemui || pkill -f com.android.systemui")
                    }
                    showSnackbar(
                        if (ok) "已发送 SystemUI 重启指令"
                        else "重启失败：请确认已授予 Root 权限"
                    )
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showLogsDialog() {
        lifecycleScope.launch {
            val logText = withContext(Dispatchers.IO) {
                readModuleLogs()
            }
            val tv = TextView(this@MainActivity).apply {
                text = logText
                typeface = Typeface.MONOSPACE
                textSize = 11f
                setTextIsSelectable(true)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                val pad = dpToPx(16)
                setPadding(pad, pad, pad, pad)
            }
            val scroll = ScrollView(this@MainActivity).apply {
                addView(tv)
            }
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("VolumePro 运行日志")
                .setView(scroll)
                .setPositiveButton("复制日志") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("VolumePro Logs", logText))
                    showSnackbar("日志已复制到剪贴板")
                }
                .setNegativeButton("关闭", null)
                .show()
        }
    }

    private fun runRootCommand(cmd: String): Boolean {
        return try {
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(5, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false
            } else {
                proc.exitValue() == 0
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun readModuleLogs(): String {
        val logCmd = "logcat -d -t 200 -v time -s VolumePro:V VolumeProModule:V AudioServiceHook:V AppVolumeTracker:V VolumeDialogHook:V VolumeProRepo:V"
        val rootOut = runCaptureCommand(listOf("su", "-c", logCmd))
        if (!rootOut.isNullOrBlank()) return rootOut
        val localOut = runCaptureCommand(listOf("sh", "-c", logCmd))
        if (!localOut.isNullOrBlank()) return localOut
        return "暂无可读取日志。\n若需查看 system_server 与 SystemUI 注入日志，请授予本应用 Root 权限或在 LSPosed 管理器日志页查看。"
    }

    private fun runCaptureCommand(command: List<String>): String? {
        return try {
            val proc = ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
            val sb = StringBuilder()
            BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    sb.append(line).append('\n')
                }
            }
            val finished = proc.waitFor(4, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return null
            }
            if (proc.exitValue() == 0) sb.toString().trim() else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadAppIconCached(pkg: String): Drawable? {
        synchronized(appIconCache) {
            if (appIconCache.containsKey(pkg)) return appIconCache[pkg]
        }
        val drawable = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
        synchronized(appIconCache) {
            appIconCache[pkg] = drawable
        }
        return drawable
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(this, "$packageName.MainActivityLauncher")

    private fun isLauncherIconHidden(): Boolean {
        val state = runCatching {
            packageManager.getComponentEnabledSetting(launcherAliasComponent())
        }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun setLauncherIconHidden(hidden: Boolean) {
        val newState = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        runCatching {
            packageManager.setComponentEnabledSetting(
                launcherAliasComponent(),
                newState,
                PackageManager.DONT_KILL_APP
            )
        }
    }

    private fun syncHideIconSwitch() {
        isBindingUi = true
        try {
            switchHideIcon.isChecked = isLauncherIconHidden()
        } finally {
            isBindingUi = false
        }
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(rootCoordinator, message, Snackbar.LENGTH_SHORT).show()
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).toInt()
}
