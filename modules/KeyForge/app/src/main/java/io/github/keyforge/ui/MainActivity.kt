package io.github.keyforge.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import io.github.keyforge.R
import io.github.keyforge.model.ActionExecutionPlan
import io.github.keyforge.model.ActionIntentResolver
import io.github.keyforge.model.HardwareKeyCodes
import io.github.keyforge.model.KeyAction
import io.github.keyforge.model.KeyActionStateMachine
import io.github.keyforge.model.KeyForgeConfig
import io.github.keyforge.model.TriggerType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val LAUNCHER_ALIAS_CLASS = "io.github.keyforge.MainActivityLauncher"
        private const val MAX_TESTER_LOG_LINES = 10
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Hero status card
    private lateinit var rootCoordinator: View
    private lateinit var toolbar: MaterialToolbar
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvFrameworkDetail: TextView
    private lateinit var tvScopeSummary: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var switchMasterEnabled: MaterialSwitch

    // Double Power card
    private lateinit var tvDoublePowerAction: TextView
    private lateinit var tvDoublePowerSubtitle: TextView
    private lateinit var btnDoublePowerPickApp: MaterialButton
    private lateinit var btnDoublePowerChoose: MaterialButton

    // Triple Power card
    private lateinit var switchTriplePowerEnabled: MaterialSwitch
    private lateinit var layoutTriplePowerActionRow: View
    private lateinit var tvTriplePowerAction: TextView
    private lateinit var tvTriplePowerSubtitle: TextView
    private lateinit var btnTriplePowerPickApp: MaterialButton
    private lateinit var btnTriplePowerChoose: MaterialButton
    private lateinit var switchProtectSos: MaterialSwitch

    // Volume Chord card
    private lateinit var switchVolumeChordEnabled: MaterialSwitch
    private lateinit var layoutVolumeChordActionRow: View
    private lateinit var tvVolumeChordAction: TextView
    private lateinit var tvVolumeChordSubtitle: TextView
    private lateinit var btnVolumeChordPickApp: MaterialButton
    private lateinit var btnVolumeChordChoose: MaterialButton
    private lateinit var switchVolumeAntiMistouch: MaterialSwitch

    // Interactive Tester card
    private lateinit var btnSimPower: MaterialButton
    private lateinit var btnSimVolUp: MaterialButton
    private lateinit var btnSimVolDown: MaterialButton
    private lateinit var btnDemoDoublePower: MaterialButton
    private lateinit var btnDemoTriplePower: MaterialButton
    private lateinit var btnDemoVolumeChord: MaterialButton
    private lateinit var btnClearTester: MaterialButton
    private lateinit var tvTesterStatus: TextView
    private lateinit var tvTesterLog: TextView

    // Timing & Feedback card
    private lateinit var tvTapTimeoutValue: TextView
    private lateinit var sliderTapTimeout: Slider
    private lateinit var tvChordWindowValue: TextView
    private lateinit var sliderChordWindow: Slider
    private lateinit var switchHaptic: MaterialSwitch
    private lateinit var switchSystemUiHud: MaterialSwitch
    private lateinit var switchScreenOffLaunch: MaterialSwitch
    private lateinit var switchHideLauncherIcon: MaterialSwitch

    // Diagnostics card
    private lateinit var tvTelemetrySummary: TextView
    private lateinit var btnLoadRootDiag: MaterialButton
    private lateinit var btnClearRootLog: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton
    private lateinit var tvEngineLog: TextView

    private var isBindingUi = false
    private var currentState = UiConfigState()
    private var currentServiceSnapshot = ServiceSnapshot()

    // Live interactive tester engine (exact same pure-Kotlin state machine as system_server)
    private val testerStateMachine = KeyActionStateMachine()
    private val testerHandler = Handler(Looper.getMainLooper())
    private var pendingTesterDeferred: Runnable? = null
    private var activeDemoJob: Job? = null
    private val testerLogLines = ArrayDeque<String>()
    private var testerStartMs: Long = 0L

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupToolbar()
        setupBindingControls()
        setupInteractiveTester()
        setupTuningControls()
        setupDiagnosticsControls()
        observeBridgeFlows()
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refresh()
        syncHideLauncherSwitch()
    }

    override fun onDestroy() {
        cancelTesterPending()
        activeDemoJob?.cancel()
        uiScope.cancel()
        super.onDestroy()
    }

    private fun bindViews() {
        rootCoordinator = findViewById(R.id.rootCoordinator)
        toolbar = findViewById(R.id.toolbar)
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvFrameworkDetail = findViewById(R.id.tvFrameworkDetail)
        tvScopeSummary = findViewById(R.id.tvScopeSummary)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)

        tvDoublePowerAction = findViewById(R.id.tvDoublePowerAction)
        tvDoublePowerSubtitle = findViewById(R.id.tvDoublePowerSubtitle)
        btnDoublePowerPickApp = findViewById(R.id.btnDoublePowerPickApp)
        btnDoublePowerChoose = findViewById(R.id.btnDoublePowerChoose)

        switchTriplePowerEnabled = findViewById(R.id.switchTriplePowerEnabled)
        layoutTriplePowerActionRow = findViewById(R.id.layoutTriplePowerActionRow)
        tvTriplePowerAction = findViewById(R.id.tvTriplePowerAction)
        tvTriplePowerSubtitle = findViewById(R.id.tvTriplePowerSubtitle)
        btnTriplePowerPickApp = findViewById(R.id.btnTriplePowerPickApp)
        btnTriplePowerChoose = findViewById(R.id.btnTriplePowerChoose)
        switchProtectSos = findViewById(R.id.switchProtectSos)

        switchVolumeChordEnabled = findViewById(R.id.switchVolumeChordEnabled)
        layoutVolumeChordActionRow = findViewById(R.id.layoutVolumeChordActionRow)
        tvVolumeChordAction = findViewById(R.id.tvVolumeChordAction)
        tvVolumeChordSubtitle = findViewById(R.id.tvVolumeChordSubtitle)
        btnVolumeChordPickApp = findViewById(R.id.btnVolumeChordPickApp)
        btnVolumeChordChoose = findViewById(R.id.btnVolumeChordChoose)
        switchVolumeAntiMistouch = findViewById(R.id.switchVolumeAntiMistouch)

        btnSimPower = findViewById(R.id.btnSimPower)
        btnSimVolUp = findViewById(R.id.btnSimVolUp)
        btnSimVolDown = findViewById(R.id.btnSimVolDown)
        btnDemoDoublePower = findViewById(R.id.btnDemoDoublePower)
        btnDemoTriplePower = findViewById(R.id.btnDemoTriplePower)
        btnDemoVolumeChord = findViewById(R.id.btnDemoVolumeChord)
        btnClearTester = findViewById(R.id.btnClearTester)
        tvTesterStatus = findViewById(R.id.tvTesterStatus)
        tvTesterLog = findViewById(R.id.tvTesterLog)

        tvTapTimeoutValue = findViewById(R.id.tvTapTimeoutValue)
        sliderTapTimeout = findViewById(R.id.sliderTapTimeout)
        tvChordWindowValue = findViewById(R.id.tvChordWindowValue)
        sliderChordWindow = findViewById(R.id.sliderChordWindow)
        switchHaptic = findViewById(R.id.switchHaptic)
        switchSystemUiHud = findViewById(R.id.switchSystemUiHud)
        switchScreenOffLaunch = findViewById(R.id.switchScreenOffLaunch)
        switchHideLauncherIcon = findViewById(R.id.switchHideLauncherIcon)

        tvTelemetrySummary = findViewById(R.id.tvTelemetrySummary)
        btnLoadRootDiag = findViewById(R.id.btnLoadRootDiag)
        btnClearRootLog = findViewById(R.id.btnClearRootLog)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)
        tvEngineLog = findViewById(R.id.tvEngineLog)
    }

    private fun setupToolbar() {
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_refresh -> {
                    ServiceBridge.refresh()
                    showToastSnack("已刷新 LSPosed 服务与配置状态")
                    true
                }
                R.id.action_reset_defaults -> {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.dialog_reset_title)
                        .setMessage(R.string.dialog_reset_message)
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.action_confirm) { _, _ ->
                            ServiceBridge.resetDefaults()
                            resetTester()
                            showToastSnack("已恢复默认配置")
                        }
                        .show()
                    true
                }
                else -> false
            }
        }
    }

    private fun setupBindingControls() {
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestMissingScopes { _, detail ->
                runOnUiThread { showToastSnack(detail) }
            }
        }

        switchMasterEnabled.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(enabled = checked) }
        }

        btnDoublePowerChoose.setOnClickListener {
            showActionPickerDialog(TriggerType.DOUBLE_POWER)
        }
        btnDoublePowerPickApp.setOnClickListener {
            showInstalledAppPickerDialog(TriggerType.DOUBLE_POWER)
        }

        switchTriplePowerEnabled.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            val nextAction = if (checked && currentState.config.triplePowerAction.isSystemDefault) {
                KeyAction.WECHAT_SCAN
            } else {
                currentState.config.triplePowerAction
            }
            updateConfig { it.copy(triplePowerEnabled = checked, triplePowerAction = nextAction) }
        }
        btnTriplePowerChoose.setOnClickListener {
            showActionPickerDialog(TriggerType.TRIPLE_POWER)
        }
        btnTriplePowerPickApp.setOnClickListener {
            showInstalledAppPickerDialog(TriggerType.TRIPLE_POWER)
        }
        switchProtectSos.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(protectEmergencySos = checked) }
        }

        switchVolumeChordEnabled.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(volumeChordEnabled = checked) }
        }
        btnVolumeChordChoose.setOnClickListener {
            showActionPickerDialog(TriggerType.VOLUME_CHORD)
        }
        btnVolumeChordPickApp.setOnClickListener {
            showInstalledAppPickerDialog(TriggerType.VOLUME_CHORD)
        }
        switchVolumeAntiMistouch.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(volumeAntiMistouchEnabled = checked) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupInteractiveTester() {
        val bindKeyButton: (MaterialButton, Int) -> Unit = { button, keyCode ->
            button.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        activeDemoJob?.cancel()
                        dispatchTesterKeyEvent(keyCode, isDown = true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        dispatchTesterKeyEvent(keyCode, isDown = false)
                    }
                }
                false
            }
        }

        bindKeyButton(btnSimPower, HardwareKeyCodes.KEYCODE_POWER)
        bindKeyButton(btnSimVolUp, HardwareKeyCodes.KEYCODE_VOLUME_UP)
        bindKeyButton(btnSimVolDown, HardwareKeyCodes.KEYCODE_VOLUME_DOWN)

        btnDemoDoublePower.setOnClickListener { runDemoDoublePower() }
        btnDemoTriplePower.setOnClickListener { runDemoTriplePower() }
        btnDemoVolumeChord.setOnClickListener { runDemoVolumeChord() }
        btnClearTester.setOnClickListener { resetTester() }
    }

    private fun setupTuningControls() {
        sliderTapTimeout.addOnChangeListener { _, value, fromUser ->
            val ms = value.toInt()
            tvTapTimeoutValue.text = "$ms ms"
            if (fromUser && !isBindingUi) {
                updateConfig { it.copy(tapTimeoutMs = ms) }
            }
        }

        sliderChordWindow.addOnChangeListener { _, value, fromUser ->
            val ms = value.toInt()
            tvChordWindowValue.text = "$ms ms"
            if (fromUser && !isBindingUi) {
                updateConfig { it.copy(chordWindowMs = ms) }
            }
        }

        switchHaptic.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(hapticFeedbackEnabled = checked) }
        }
        switchSystemUiHud.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(systemUiHudEnabled = checked) }
        }
        switchScreenOffLaunch.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(screenOffAllowLaunch = checked) }
        }

        syncHideLauncherSwitch()
        switchHideLauncherIcon.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            setLauncherIconHidden(checked)
        }
    }

    private fun setupDiagnosticsControls() {
        btnLoadRootDiag.setOnClickListener { loadRootDiagnostics() }

        btnClearRootLog.setOnClickListener {
            uiScope.launch {
                val ok = RootBridge.clearEngineLog()
                if (ok) {
                    tvEngineLog.visibility = View.GONE
                    tvEngineLog.text = ""
                    showToastSnack("已清空引擎日志文件")
                } else {
                    showToastSnack("清空失败：未获取到 Root 权限或文件不存在")
                }
            }
        }

        btnRestartSystemUi.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_restart_systemui_title)
                .setMessage(R.string.dialog_restart_systemui_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_confirm) { _, _ ->
                    uiScope.launch {
                        val ok = RootBridge.restartSystemUi()
                        showToastSnack(
                            if (ok) "已发送重启 SystemUI 指令" else "执行失败：需要 Root 权限"
                        )
                    }
                }
                .show()
        }
    }

    private fun observeBridgeFlows() {
        uiScope.launch {
            ServiceBridge.serviceState.collectLatest { snapshot ->
                currentServiceSnapshot = snapshot
                renderServiceSnapshot(snapshot)
            }
        }
        uiScope.launch {
            ServiceBridge.configState.collectLatest { state ->
                currentState = state
                renderConfigState(state)
            }
        }
    }

    private fun renderServiceSnapshot(snapshot: ServiceSnapshot) {
        val bgRes: Int
        val fgRes: Int
        when {
            !snapshot.initialized -> {
                tvStatusBadge.setText(R.string.status_checking)
                bgRes = R.color.kf_status_neutral_bg
                fgRes = R.color.kf_status_neutral_fg
                btnRequestScope.visibility = View.GONE
                tvScopeSummary.visibility = View.GONE
            }
            snapshot.connected && snapshot.allRequiredScopesGranted -> {
                tvStatusBadge.setText(R.string.status_active_full)
                bgRes = R.color.kf_status_active_bg
                fgRes = R.color.kf_status_active_fg
                btnRequestScope.visibility = View.GONE
                tvFrameworkDetail.text = buildString {
                    append("${snapshot.frameworkName} ${snapshot.frameworkVersion}")
                    append(" · API ${snapshot.apiVersion}")
                    append(" · RemotePreferences 实时通道已建立")
                }
                tvScopeSummary.visibility = View.VISIBLE
                tvScopeSummary.text = formatScopeSummary(snapshot)
            }
            snapshot.connected -> {
                tvStatusBadge.setText(R.string.status_active_partial)
                bgRes = R.color.kf_status_warn_bg
                fgRes = R.color.kf_status_warn_fg
                btnRequestScope.visibility = View.VISIBLE
                tvFrameworkDetail.text = buildString {
                    append("${snapshot.frameworkName} ${snapshot.frameworkVersion}")
                    append(" · API ${snapshot.apiVersion}")
                    append(" · 缺失作用域：${snapshot.missingScopes().joinToString(", ")}")
                }
                tvScopeSummary.visibility = View.VISIBLE
                tvScopeSummary.text = formatScopeSummary(snapshot)
            }
            else -> {
                tvStatusBadge.setText(R.string.status_inactive)
                bgRes = R.color.kf_status_neutral_bg
                fgRes = R.color.kf_status_neutral_fg
                btnRequestScope.visibility = View.GONE
                tvFrameworkDetail.setText(R.string.status_framework_inactive)
                tvScopeSummary.visibility = View.GONE
            }
        }

        val pillBg = tvStatusBadge.background.mutate()
        if (pillBg is GradientDrawable) {
            pillBg.setColor(ContextCompat.getColor(this, bgRes))
        }
        tvStatusBadge.setTextColor(ContextCompat.getColor(this, fgRes))
    }

    private fun formatScopeSummary(snapshot: ServiceSnapshot): String {
        val sysTag = if (snapshot.hasSystemScope) "✓ system" else "✗ system"
        val uiTag = if (snapshot.hasSystemUiScope) "✓ com.android.systemui" else "✗ com.android.systemui"
        return if (snapshot.runningTargets.isNotEmpty()) {
            "作用域: $sysTag  |  $uiTag\n运行中目标: ${snapshot.runningTargets.joinToString("; ")}"
        } else {
            "作用域: $sysTag  |  $uiTag"
        }
    }

    private fun renderConfigState(state: UiConfigState) {
        val cfg = state.config
        isBindingUi = true
        try {
            switchMasterEnabled.isChecked = cfg.enabled

            // Double power
            bindActionRow(
                action = cfg.doublePowerAction,
                customPkg = cfg.doublePowerCustomPkg,
                customLabel = state.doublePowerCustomLabel,
                tvTitle = tvDoublePowerAction,
                tvSub = tvDoublePowerSubtitle,
                btnPickApp = btnDoublePowerPickApp
            )

            // Triple power
            switchTriplePowerEnabled.isChecked = cfg.triplePowerEnabled
            switchProtectSos.isChecked = cfg.protectEmergencySos
            layoutTriplePowerActionRow.alpha = if (cfg.triplePowerEnabled) 1f else 0.52f
            btnTriplePowerChoose.isEnabled = cfg.triplePowerEnabled
            btnTriplePowerPickApp.isEnabled = cfg.triplePowerEnabled
            bindActionRow(
                action = cfg.triplePowerAction,
                customPkg = cfg.triplePowerCustomPkg,
                customLabel = state.triplePowerCustomLabel,
                tvTitle = tvTriplePowerAction,
                tvSub = tvTriplePowerSubtitle,
                btnPickApp = btnTriplePowerPickApp
            )

            // Volume chord
            switchVolumeChordEnabled.isChecked = cfg.volumeChordEnabled
            switchVolumeAntiMistouch.isChecked = cfg.volumeAntiMistouchEnabled
            layoutVolumeChordActionRow.alpha = if (cfg.volumeChordEnabled) 1f else 0.52f
            btnVolumeChordChoose.isEnabled = cfg.volumeChordEnabled
            btnVolumeChordPickApp.isEnabled = cfg.volumeChordEnabled
            bindActionRow(
                action = cfg.volumeChordAction,
                customPkg = cfg.volumeChordCustomPkg,
                customLabel = state.volumeChordCustomLabel,
                tvTitle = tvVolumeChordAction,
                tvSub = tvVolumeChordSubtitle,
                btnPickApp = btnVolumeChordPickApp
            )

            // Sliders & toggles
            val tapClamped = cfg.tapTimeoutMs.coerceIn(
                KeyForgeConfig.MIN_TIMEOUT_MS,
                KeyForgeConfig.MAX_TIMEOUT_MS
            )
            val chordClamped = cfg.chordWindowMs.coerceIn(
                KeyForgeConfig.MIN_TIMEOUT_MS,
                KeyForgeConfig.MAX_TIMEOUT_MS
            )
            sliderTapTimeout.value = ((tapClamped + 5) / 10 * 10).toFloat()
            tvTapTimeoutValue.text = "$tapClamped ms"
            sliderChordWindow.value = ((chordClamped + 5) / 10 * 10).toFloat()
            tvChordWindowValue.text = "$chordClamped ms"

            switchHaptic.isChecked = cfg.hapticFeedbackEnabled
            switchSystemUiHud.isChecked = cfg.systemUiHudEnabled
            switchScreenOffLaunch.isChecked = cfg.screenOffAllowLaunch
        } finally {
            isBindingUi = false
        }
    }

    private fun bindActionRow(
        action: KeyAction,
        customPkg: String,
        customLabel: String,
        tvTitle: TextView,
        tvSub: TextView,
        btnPickApp: MaterialButton
    ) {
        if (action == KeyAction.LAUNCH_CUSTOM_APP) {
            tvTitle.text = if (customLabel.isNotBlank()) {
                "${action.titleZh}：$customLabel"
            } else {
                action.titleZh
            }
            tvSub.text = if (customPkg.isNotBlank()) {
                "目标包名：$customPkg"
            } else {
                "尚未选择应用，请点击“更换应用”指定目标包名"
            }
            btnPickApp.visibility = View.VISIBLE
        } else {
            tvTitle.text = action.titleZh
            tvSub.text = action.subtitleZh
            btnPickApp.visibility = View.GONE
        }
    }

    private fun updateConfig(transform: (KeyForgeConfig) -> KeyForgeConfig) {
        val next = transform(currentState.config)
        ServiceBridge.saveConfig(
            config = next,
            doubleLabel = currentState.doublePowerCustomLabel,
            tripleLabel = currentState.triplePowerCustomLabel,
            chordLabel = currentState.volumeChordCustomLabel
        )
    }

    private fun showActionPickerDialog(triggerType: TriggerType) {
        val actions = when (triggerType) {
            TriggerType.DOUBLE_POWER, TriggerType.TRIPLE_POWER -> KeyAction.powerActionOrder
            TriggerType.VOLUME_CHORD -> KeyAction.volumeChordActionOrder
        }
        val currentAction = when (triggerType) {
            TriggerType.DOUBLE_POWER -> currentState.config.doublePowerAction
            TriggerType.TRIPLE_POWER -> currentState.config.triplePowerAction
            TriggerType.VOLUME_CHORD -> currentState.config.volumeChordAction
        }
        val labels = actions.map { "${it.titleZh}\n${it.subtitleZh}" }.toTypedArray()
        val checkedIdx = actions.indexOf(currentAction).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.dialog_choose_action_title, triggerType.labelZh))
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val chosen = actions[which]
                dialog.dismiss()
                if (chosen == KeyAction.LAUNCH_CUSTOM_APP) {
                    applySelectedAction(triggerType, chosen)
                    showInstalledAppPickerDialog(triggerType)
                } else {
                    applySelectedAction(triggerType, chosen)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun applySelectedAction(triggerType: TriggerType, action: KeyAction) {
        updateConfig { cfg ->
            when (triggerType) {
                TriggerType.DOUBLE_POWER -> cfg.copy(doublePowerAction = action)
                TriggerType.TRIPLE_POWER -> cfg.copy(triplePowerAction = action)
                TriggerType.VOLUME_CHORD -> cfg.copy(volumeChordAction = action)
            }
        }
    }

    private data class InstalledAppItem(
        val label: String,
        val packageName: String,
        val icon: Drawable
    )

    private fun showInstalledAppPickerDialog(triggerType: TriggerType) {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_app_picker, null)
        val etSearch = dialogView.findViewById<TextInputEditText>(R.id.etAppSearch)
        val listView = dialogView.findViewById<ListView>(R.id.lvInstalledApps)

        val allApps = mutableListOf<InstalledAppItem>()
        val filteredApps = mutableListOf<InstalledAppItem>()

        val adapter = object : ArrayAdapter<InstalledAppItem>(
            this,
            R.layout.item_installed_app,
            filteredApps
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(context)
                    .inflate(R.layout.item_installed_app, parent, false)
                val item = filteredApps[position]
                view.findViewById<ImageView>(R.id.ivAppIcon).setImageDrawable(item.icon)
                view.findViewById<TextView>(R.id.tvAppLabel).text = item.label
                view.findViewById<TextView>(R.id.tvAppPackage).text = item.packageName
                return view
            }
        }
        listView.adapter = adapter

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_pick_app_title)
            .setView(dialogView)
            .setNeutralButton(R.string.btn_manual_package) { _, _ ->
                showManualPackageDialog(triggerType)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val picked = filteredApps.getOrNull(position) ?: return@setOnItemClickListener
            applyCustomApp(triggerType, picked.packageName, picked.label)
            dialog.dismiss()
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim()?.lowercase(Locale.getDefault()).orEmpty()
                filteredApps.clear()
                if (query.isEmpty()) {
                    filteredApps.addAll(allApps)
                } else {
                    filteredApps.addAll(
                        allApps.filter {
                            it.label.lowercase(Locale.getDefault()).contains(query) ||
                                it.packageName.lowercase(Locale.getDefault()).contains(query)
                        }
                    )
                }
                adapter.notifyDataSetChanged()
            }
        })

        dialog.show()

        uiScope.launch {
            val loaded = withContext(Dispatchers.IO) { queryLauncherApps() }
            allApps.clear()
            allApps.addAll(loaded)
            filteredApps.clear()
            filteredApps.addAll(loaded)
            adapter.notifyDataSetChanged()
        }
    }

    private fun queryLauncherApps(): List<InstalledAppItem> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        val seen = HashSet<String>()
        val items = mutableListOf<InstalledAppItem>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == packageName || !seen.add(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            val icon = runCatching { ri.loadIcon(pm) }.getOrNull() ?: continue
            items.add(InstalledAppItem(label = label, packageName = pkg, icon = icon))
        }
        return items.sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    private fun showManualPackageDialog(triggerType: TriggerType) {
        val input = TextInputEditText(this).apply {
            hint = getString(R.string.hint_manual_pkg)
            setText(
                when (triggerType) {
                    TriggerType.DOUBLE_POWER -> currentState.config.doublePowerCustomPkg
                    TriggerType.TRIPLE_POWER -> currentState.config.triplePowerCustomPkg
                    TriggerType.VOLUME_CHORD -> currentState.config.volumeChordCustomPkg
                }
            )
            setPadding(48, 32, 48, 24)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_manual_pkg_title)
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_confirm) { _, _ ->
                val pkg = input.text?.toString()?.trim().orEmpty()
                if (!ActionIntentResolver.isValidPackageName(pkg)) {
                    showToastSnack(getString(R.string.error_invalid_package))
                } else {
                    applyCustomApp(triggerType, pkg, pkg)
                }
            }
            .show()
    }

    private fun applyCustomApp(triggerType: TriggerType, packageName: String, label: String) {
        val cfg = currentState.config
        when (triggerType) {
            TriggerType.DOUBLE_POWER -> ServiceBridge.saveConfig(
                config = cfg.copy(
                    doublePowerAction = KeyAction.LAUNCH_CUSTOM_APP,
                    doublePowerCustomPkg = packageName
                ),
                doubleLabel = label,
                tripleLabel = currentState.triplePowerCustomLabel,
                chordLabel = currentState.volumeChordCustomLabel
            )
            TriggerType.TRIPLE_POWER -> ServiceBridge.saveConfig(
                config = cfg.copy(
                    triplePowerAction = KeyAction.LAUNCH_CUSTOM_APP,
                    triplePowerCustomPkg = packageName
                ),
                doubleLabel = currentState.doublePowerCustomLabel,
                tripleLabel = label,
                chordLabel = currentState.volumeChordCustomLabel
            )
            TriggerType.VOLUME_CHORD -> ServiceBridge.saveConfig(
                config = cfg.copy(
                    volumeChordAction = KeyAction.LAUNCH_CUSTOM_APP,
                    volumeChordCustomPkg = packageName
                ),
                doubleLabel = currentState.doublePowerCustomLabel,
                tripleLabel = currentState.triplePowerCustomLabel,
                chordLabel = label
            )
        }
    }

    // -------------------------------------------------------------------------
    // Interactive State-Machine Tester Card
    // -------------------------------------------------------------------------

    private fun dispatchTesterKeyEvent(keyCode: Int, isDown: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (testerStartMs == 0L) testerStartMs = now
        val relMs = (now - testerStartMs).coerceAtLeast(0L)
        val cfg = currentState.config

        val decision = testerStateMachine.onKeyEvent(
            keyCode = keyCode,
            isDown = isDown,
            repeatCount = 0,
            nowMs = now,
            config = cfg
        )

        val keyLabel = when (keyCode) {
            HardwareKeyCodes.KEYCODE_POWER -> "POWER"
            HardwareKeyCodes.KEYCODE_VOLUME_UP -> "VOL+"
            HardwareKeyCodes.KEYCODE_VOLUME_DOWN -> "VOL-"
            else -> "KEY#$keyCode"
        }
        val dir = if (isDown) "DOWN" else "UP"
        val verdict = if (decision.consume) "CONSUME" else "PASS"
        appendTesterLog("[+${relMs}ms] $keyLabel $dir -> $verdict (${decision.reason})")

        if (decision.cancelDeferredTimeout) {
            cancelTesterPending()
        }
        if (decision.deferTimeoutMs > 0L) {
            tvTesterStatus.text = getString(R.string.tester_waiting_triple, decision.deferTimeoutMs)
            scheduleTesterDeferred(decision.deferTimeoutMs)
        }

        val trigger = decision.trigger
        if (trigger != null) {
            onTesterTriggerFired(trigger)
        } else if (decision.reason == "emergency_sos_passthrough") {
            tvTesterStatus.text = "SOS 安全保护触发：已自动放行 4+/5 连按电源键至系统紧急呼叫"
        } else if (decision.reason == "module_disabled_passthrough") {
            tvTesterStatus.text = "总开关已关闭：所有按键事件原样透传"
        } else if (decision.deferTimeoutMs == 0L && isDown) {
            tvTesterStatus.text = "状态机判定：$keyLabel $dir · $verdict (${decision.reason})"
        }
    }

    private fun scheduleTesterDeferred(delayMs: Long) {
        cancelTesterPending()
        val task = Runnable {
            pendingTesterDeferred = null
            val now = SystemClock.uptimeMillis()
            val trigger = testerStateMachine.onTimeoutTick(now, currentState.config)
            if (trigger != null) {
                val relMs = (now - testerStartMs).coerceAtLeast(0L)
                appendTesterLog("[+${relMs}ms] TIMEOUT_TICK -> ${trigger.triggerType.key} (${trigger.action.key})")
                onTesterTriggerFired(trigger)
            }
        }
        pendingTesterDeferred = task
        testerHandler.postDelayed(task, delayMs + 8L)
    }

    private fun cancelTesterPending() {
        pendingTesterDeferred?.let { testerHandler.removeCallbacks(it) }
        pendingTesterDeferred = null
    }

    private fun onTesterTriggerFired(trigger: KeyActionStateMachine.TriggerEvent) {
        val plan = ActionIntentResolver.resolve(trigger.action, trigger.customPackage)
        val planDesc = when (plan) {
            is ActionExecutionPlan.Passthrough -> "系统默认放行"
            is ActionExecutionPlan.SystemOperation -> "系统服务调用: ${plan.type.name}"
            is ActionExecutionPlan.LaunchAppIntent -> {
                val target = plan.uriString ?: plan.className ?: plan.packageName
                "拉起应用: ${plan.intentAction} -> $target"
            }
            is ActionExecutionPlan.InvalidConfig -> "配置提示: ${plan.reason}"
        }
        val rollbackNote = if (trigger.rollbackVolumeKey != 0) " · 含防误触音量回滚" else ""
        tvTesterStatus.text =
            "✓ 触发成功：${trigger.triggerType.labelZh} (${trigger.intervalMs}ms)$rollbackNote\n→ ${trigger.action.titleZh} [$planDesc]"

        if (currentState.config.hapticFeedbackEnabled) {
            performTesterHaptic(trigger.triggerType)
        }
        if (currentState.config.systemUiHudEnabled && currentServiceSnapshot.hasSystemUiScope) {
            RootBridge.sendPreviewHudBroadcast(
                context = this,
                title = trigger.action.titleZh,
                subtitle = "测试台 · ${trigger.triggerType.labelZh} (${trigger.intervalMs}ms)",
                triggerType = trigger.triggerType,
                action = trigger.action,
                success = plan !is ActionExecutionPlan.InvalidConfig
            )
        }
    }

    private fun runDemoDoublePower() {
        resetTester()
        val gap = (currentState.config.tapTimeoutMs / 2L).coerceIn(110L, 200L)
        activeDemoJob = uiScope.launch {
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true)
            delay(40L)
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false)
            delay((gap - 40L).coerceAtLeast(60L))
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true)
            delay(40L)
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false)
        }
    }

    private fun runDemoTriplePower() {
        resetTester()
        val gap = (currentState.config.tapTimeoutMs / 2L).coerceIn(110L, 190L)
        activeDemoJob = uiScope.launch {
            repeat(3) { idx ->
                dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true)
                delay(35L)
                dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false)
                if (idx < 2) {
                    delay((gap - 35L).coerceAtLeast(65L))
                }
            }
        }
    }

    private fun runDemoVolumeChord() {
        resetTester()
        val chordGap = (currentState.config.chordWindowMs / 3L).coerceIn(55L, 120L)
        activeDemoJob = uiScope.launch {
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true)
            delay(chordGap)
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, true)
            delay(80L)
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, false)
            delay(25L)
            dispatchTesterKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, false)
        }
    }

    private fun resetTester() {
        activeDemoJob?.cancel()
        activeDemoJob = null
        cancelTesterPending()
        testerStateMachine.reset()
        testerStartMs = 0L
        testerLogLines.clear()
        tvTesterStatus.setText(R.string.tester_idle_status)
        tvTesterLog.setText(R.string.tester_log_empty)
    }

    private fun appendTesterLog(line: String) {
        testerLogLines.addLast(line)
        while (testerLogLines.size > MAX_TESTER_LOG_LINES) {
            testerLogLines.removeFirst()
        }
        tvTesterLog.text = testerLogLines.joinToString("\n")
    }

    @Suppress("DEPRECATION")
    private fun performTesterHaptic(triggerType: TriggerType) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            val effect = when (triggerType) {
                TriggerType.DOUBLE_POWER -> VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE)
                TriggerType.TRIPLE_POWER -> VibrationEffect.createWaveform(longArrayOf(0, 14, 38, 18), -1)
                TriggerType.VOLUME_CHORD -> VibrationEffect.createWaveform(longArrayOf(0, 12, 28, 16), -1)
            }
            vibrator.vibrate(effect)
        }
    }

    // -------------------------------------------------------------------------
    // Launcher Icon & Root Diagnostics
    // -------------------------------------------------------------------------

    private fun syncHideLauncherSwitch() {
        val state = runCatching {
            packageManager.getComponentEnabledSetting(ComponentName(this, LAUNCHER_ALIAS_CLASS))
        }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        val hidden = state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        isBindingUi = true
        try {
            switchHideLauncherIcon.isChecked = hidden
        } finally {
            isBindingUi = false
        }
    }

    private fun setLauncherIconHidden(hidden: Boolean) {
        val targetState = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        runCatching {
            packageManager.setComponentEnabledSetting(
                ComponentName(this, LAUNCHER_ALIAS_CLASS),
                targetState,
                PackageManager.DONT_KILL_APP
            )
            showToastSnack(
                if (hidden) "已隐藏桌面图标，可从 LSPosed 管理器进入" else "已恢复桌面启动器图标"
            )
        }.onFailure {
            syncHideLauncherSwitch()
            showToastSnack("切换桌面图标状态失败")
        }
    }

    private fun loadRootDiagnostics() {
        btnLoadRootDiag.isEnabled = false
        uiScope.launch {
            val diag = RootBridge.loadDiagnostics()
            btnLoadRootDiag.isEnabled = true
            if (!diag.hasRoot) {
                tvTelemetrySummary.text = diag.error
                tvEngineLog.visibility = View.GONE
                return@launch
            }

            val telemetry = diag.telemetry
            tvTelemetrySummary.text = if (telemetry != null) {
                val readyStr = if (telemetry.systemReadyAtMs > 0L) {
                    timeFormat.format(Date(telemetry.systemReadyAtMs))
                } else {
                    "未记录"
                }
                val lastStr = if (telemetry.lastTriggerSummary.isNotBlank()) {
                    telemetry.lastTriggerSummary
                } else {
                    "暂无触发记录"
                }
                buildString {
                    append("已安装 Hook (${telemetry.systemHooks.size})：")
                    append(telemetry.systemHooks.joinToString(", ").ifBlank { "无" })
                    append("\nsystem_server 就绪：$readyStr  ·  累计触发：${telemetry.triggerCount} 次")
                    append("\n最近触发：$lastStr")
                }
            } else {
                "已获得 Root 权限，但尚未检测到 /data/system/keyforge/state.json（请确认模块已激活并重启设备）。"
            }

            if (diag.logTail.isNotBlank()) {
                tvEngineLog.visibility = View.VISIBLE
                tvEngineLog.text = diag.logTail
            } else {
                tvEngineLog.visibility = View.GONE
            }
        }
    }

    private fun showToastSnack(message: String) {
        Snackbar.make(rootCoordinator, message, Snackbar.LENGTH_SHORT).show()
    }
}
