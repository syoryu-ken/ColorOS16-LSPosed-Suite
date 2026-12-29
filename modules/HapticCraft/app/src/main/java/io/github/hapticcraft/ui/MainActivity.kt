package io.github.hapticcraft.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.VibrationAttributes
import android.util.Log
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import io.github.hapticcraft.BuildConfig
import io.github.hapticcraft.R
import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticConfigPrefs
import io.github.hapticcraft.model.HapticEvent
import io.github.hapticcraft.model.HapticProfile
import io.github.hapticcraft.model.MotorPlayer
import io.github.hapticcraft.model.PrefKeys
import io.github.hapticcraft.model.ScaledWaveform
import io.github.hapticcraft.model.TactileCurveMath
import io.github.hapticcraft.model.WaveformCatalog
import io.github.hapticcraft.model.WaveformPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    companion object {
        private const val TAG = "HapticCraftUI"
    }

    private lateinit var rootView: View
    private lateinit var scrollContent: View

    // Status & dual-scope card
    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var tvScopeSystemBadge: TextView
    private lateinit var tvScopeSysUiBadge: TextView
    private lateinit var btnRequestScopes: MaterialButton
    private lateinit var switchMasterEnabled: MaterialSwitch

    // Real-motor waveform test bench
    private lateinit var waveformPreview: WaveformPreviewView
    private lateinit var tvMotorHardwareInfo: TextView
    private lateinit var chipPreviewMode: Chip
    private val waveformButtons = LinkedHashMap<WaveformPreset, MaterialCardView>()

    // 4 Feel profile cards
    private val profileCards = LinkedHashMap<HapticProfile, MaterialCardView>()

    // Curve sliders & quiet hours
    private lateinit var sliderAmplitude: Slider
    private lateinit var tvAmplitudeValue: TextView
    private lateinit var sliderDuration: Slider
    private lateinit var tvDurationValue: TextView
    private lateinit var switchQuietHours: MaterialSwitch
    private lateinit var tvQuietStatusBadge: TextView
    private lateinit var btnQuietStart: MaterialButton
    private lateinit var btnQuietEnd: MaterialButton
    private lateinit var sliderQuietSoften: Slider
    private lateinit var tvQuietSoftenValue: TextView
    private lateinit var layoutQuietDetails: LinearLayout
    private lateinit var switchBypassAlarm: MaterialSwitch

    // SystemUI event signature switches & audition buttons
    private lateinit var switchEventCharging: MaterialSwitch
    private lateinit var switchEventBatteryFull: MaterialSwitch
    private lateinit var switchEventUnlock: MaterialSwitch
    private lateinit var switchEventScreenshot: MaterialSwitch
    private lateinit var btnTestCharging: MaterialButton
    private lateinit var btnTestBatteryFull: MaterialButton
    private lateinit var btnTestUnlock: MaterialButton
    private lateinit var btnTestScreenshot: MaterialButton

    // Settings & diagnostics
    private lateinit var switchHideIcon: MaterialSwitch
    private lateinit var btnViewLogs: MaterialButton
    private lateinit var btnResetDefaults: MaterialButton
    private lateinit var tvFooterVersion: TextView

    private var config: HapticConfig = HapticConfig.DEFAULT
    private var selectedPreset: WaveformPreset = WaveformCatalog.ALL.first()
    private var previewRawMode: Boolean = false
    private var bindingUi: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        bindViews()
        applyWindowInsets()
        populateMotorInfo()
        setupListeners()

        config = ServiceBridge.loadConfig()
        selectedPreset = WaveformCatalog.byId(config.profile.previewPresetId)
        renderAllUi(animatePreview = false)

        ServiceBridge.addListener(this)
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshConnectionState()
        config = ServiceBridge.loadConfig()
        renderAllUi(animatePreview = false)
    }

    override fun onDestroy() {
        ServiceBridge.removeListener(this)
        super.onDestroy()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.rootCoordinator)
        scrollContent = findViewById(R.id.scrollContent)

        cardStatus = findViewById(R.id.cardStatus)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        tvScopeSystemBadge = findViewById(R.id.tvScopeSystemBadge)
        tvScopeSysUiBadge = findViewById(R.id.tvScopeSysUiBadge)
        btnRequestScopes = findViewById(R.id.btnRequestScopes)
        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)

        waveformPreview = findViewById(R.id.waveformPreview)
        tvMotorHardwareInfo = findViewById(R.id.tvMotorHardwareInfo)
        chipPreviewMode = findViewById(R.id.chipPreviewMode)

        val presetCardIds = listOf(
            R.id.wfCard0, R.id.wfCard1, R.id.wfCard2, R.id.wfCard3,
            R.id.wfCard4, R.id.wfCard5, R.id.wfCard6, R.id.wfCard7
        )
        WaveformCatalog.ALL.forEachIndexed { idx, preset ->
            val card = findViewById<MaterialCardView>(presetCardIds[idx])
            card.findViewById<TextView>(R.id.tvWfTitle).text = preset.titleZh
            card.findViewById<TextView>(R.id.tvWfSubtitle).text = "${preset.badgeZh} · ${preset.totalDurationMs}ms"
            waveformButtons[preset] = card
        }

        profileCards[HapticProfile.CRISP_MECHANICAL] = findViewById(R.id.profileCrisp)
        profileCards[HapticProfile.SILK_GENTLE] = findViewById(R.id.profileSilk)
        profileCards[HapticProfile.FIRM_TACTICAL] = findViewById(R.id.profileFirm)
        profileCards[HapticProfile.FEATHER_LIGHT] = findViewById(R.id.profileFeather)

        sliderAmplitude = findViewById(R.id.sliderAmplitude)
        tvAmplitudeValue = findViewById(R.id.tvAmplitudeValue)
        sliderDuration = findViewById(R.id.sliderDuration)
        tvDurationValue = findViewById(R.id.tvDurationValue)

        switchQuietHours = findViewById(R.id.switchQuietHours)
        tvQuietStatusBadge = findViewById(R.id.tvQuietStatusBadge)
        btnQuietStart = findViewById(R.id.btnQuietStart)
        btnQuietEnd = findViewById(R.id.btnQuietEnd)
        sliderQuietSoften = findViewById(R.id.sliderQuietSoften)
        tvQuietSoftenValue = findViewById(R.id.tvQuietSoftenValue)
        layoutQuietDetails = findViewById(R.id.layoutQuietDetails)
        switchBypassAlarm = findViewById(R.id.switchBypassAlarm)

        switchEventCharging = findViewById(R.id.switchEventCharging)
        switchEventBatteryFull = findViewById(R.id.switchEventBatteryFull)
        switchEventUnlock = findViewById(R.id.switchEventUnlock)
        switchEventScreenshot = findViewById(R.id.switchEventScreenshot)
        btnTestCharging = findViewById(R.id.btnTestCharging)
        btnTestBatteryFull = findViewById(R.id.btnTestBatteryFull)
        btnTestUnlock = findViewById(R.id.btnTestUnlock)
        btnTestScreenshot = findViewById(R.id.btnTestScreenshot)

        switchHideIcon = findViewById(R.id.switchHideIcon)
        btnViewLogs = findViewById(R.id.btnViewLogs)
        btnResetDefaults = findViewById(R.id.btnResetDefaults)
        tvFooterVersion = findViewById(R.id.tvFooterVersion)

        tvFooterVersion.text = getString(R.string.footer_version_fmt, BuildConfig.VERSION_NAME)
    }

    private fun applyWindowInsets() {
        val basePadLeft = scrollContent.paddingLeft
        val basePadTop = scrollContent.paddingTop
        val basePadRight = scrollContent.paddingRight
        val basePadBottom = scrollContent.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(scrollContent) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                basePadLeft + bars.left,
                basePadTop + bars.top,
                basePadRight + bars.right,
                basePadBottom + bars.bottom
            )
            insets
        }
    }

    private fun populateMotorInfo() {
        val info = MotorPlayer.queryHardwareInfo(this)
        val sb = StringBuilder()
        if (!info.hasVibrator) {
            sb.append("未检测到震动马达硬件")
        } else {
            sb.append(if (info.hasAmplitudeControl) "线性马达 · 支持 1~255 级振幅控制" else "检测到震动马达 · 基础开关模式")
            if (info.resonantFrequencyHz.isFinite() && info.resonantFrequencyHz > 0f) {
                sb.append(String.format(Locale.US, " · F0 %.0f Hz", info.resonantFrequencyHz))
            }
            if (info.qFactor.isFinite() && info.qFactor > 0f) {
                sb.append(String.format(Locale.US, " · Q %.1f", info.qFactor))
            }
        }
        tvMotorHardwareInfo.text = sb.toString()
    }

    private fun setupListeners() {
        btnRequestScopes.setOnClickListener {
            ServiceBridge.requestMissingScopes(
                onApproved = { approved ->
                    showSnack("已授予作用域：${approved.joinToString("、")}，重启手机后立即生效")
                },
                onFailed = { err ->
                    showSnack("申请失败：$err（请在 LSPosed 管理器中勾选「系统框架」与「系统界面」）")
                }
            )
        }

        switchMasterEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(masterEnabled = checked) }
            if (checked) {
                auditionPreset(WaveformCatalog.byId("micro_tick"), animate = true)
            }
        }

        chipPreviewMode.setOnClickListener {
            previewRawMode = !previewRawMode
            renderPreviewModeChip()
            auditionPreset(selectedPreset, animate = true)
        }

        // 8 Live Real-Motor Test Bench waveform cards
        for ((preset, card) in waveformButtons) {
            card.setOnClickListener {
                selectedPreset = preset
                renderWaveformCardSelection()
                auditionPreset(preset, animate = true)
            }
        }

        // 4 Feel Profile cards
        for ((profile, card) in profileCards) {
            card.setOnClickListener {
                updateConfig { it.copy(profile = profile) }
                selectedPreset = WaveformCatalog.byId(profile.previewPresetId)
                renderWaveformCardSelection()
                auditionPreset(selectedPreset, animate = true)
            }
        }

        // Global amplitude slider (30%–150%)
        sliderAmplitude.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt().coerceIn(PrefKeys.MIN_AMPLITUDE_PCT, PrefKeys.MAX_AMPLITUDE_PCT)
            tvAmplitudeValue.text = "${pct}%"
            if (fromUser && !bindingUi) {
                config = config.copy(amplitudeScalePct = pct).sanitized()
                updatePreviewCanvas(animate = false)
            }
        }
        sliderAmplitude.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                val pct = slider.value.toInt().coerceIn(PrefKeys.MIN_AMPLITUDE_PCT, PrefKeys.MAX_AMPLITUDE_PCT)
                updateConfig { it.copy(amplitudeScalePct = pct) }
                auditionPreset(selectedPreset, animate = true)
            }
        })

        // Duration crispness slider (50%–150% -> 0.50x–1.50x)
        sliderDuration.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt().coerceIn(PrefKeys.MIN_DURATION_PCT, PrefKeys.MAX_DURATION_PCT)
            tvDurationValue.text = String.format(Locale.US, "%.2fx", pct / 100f)
            if (fromUser && !bindingUi) {
                config = config.copy(durationScalePct = pct).sanitized()
                updatePreviewCanvas(animate = false)
            }
        }
        sliderDuration.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                val pct = slider.value.toInt().coerceIn(PrefKeys.MIN_DURATION_PCT, PrefKeys.MAX_DURATION_PCT)
                updateConfig { it.copy(durationScalePct = pct) }
                auditionPreset(selectedPreset, animate = true)
            }
        })

        // Quiet hours auto-soften
        switchQuietHours.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(quietHoursEnabled = checked) }
        }

        btnQuietStart.setOnClickListener {
            showTimePicker(
                title = "选择夜间柔化开始时间",
                initialMinute = config.quietStartMinute
            ) { minute ->
                updateConfig { it.copy(quietStartMinute = minute) }
            }
        }

        btnQuietEnd.setOnClickListener {
            showTimePicker(
                title = "选择夜间柔化结束时间",
                initialMinute = config.quietEndMinute
            ) { minute ->
                updateConfig { it.copy(quietEndMinute = minute) }
            }
        }

        sliderQuietSoften.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt().coerceIn(PrefKeys.MIN_QUIET_SOFTEN_PCT, PrefKeys.MAX_QUIET_SOFTEN_PCT)
            tvQuietSoftenValue.text = "${pct}%"
            if (fromUser && !bindingUi) {
                config = config.copy(quietSoftenPct = pct).sanitized()
                updatePreviewCanvas(animate = false)
            }
        }
        sliderQuietSoften.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                val pct = slider.value.toInt().coerceIn(PrefKeys.MIN_QUIET_SOFTEN_PCT, PrefKeys.MAX_QUIET_SOFTEN_PCT)
                updateConfig { it.copy(quietSoftenPct = pct) }
            }
        })

        switchBypassAlarm.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig { it.copy(bypassAlarmRingtone = checked) }
        }

        // SystemUI event signature toggles + live audition buttons
        switchEventCharging.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) updateConfig { it.copy(eventChargingEnabled = checked) }
        }
        switchEventBatteryFull.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) updateConfig { it.copy(eventBatteryFullEnabled = checked) }
        }
        switchEventUnlock.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) updateConfig { it.copy(eventUnlockEnabled = checked) }
        }
        switchEventScreenshot.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) updateConfig { it.copy(eventScreenshotEnabled = checked) }
        }

        btnTestCharging.setOnClickListener { auditionEvent(HapticEvent.CHARGING_CONNECTED) }
        btnTestBatteryFull.setOnClickListener { auditionEvent(HapticEvent.BATTERY_FULL) }
        btnTestUnlock.setOnClickListener { auditionEvent(HapticEvent.UNLOCK_SUCCESS) }
        btnTestScreenshot.setOnClickListener { auditionEvent(HapticEvent.SCREENSHOT_COMPLETE) }

        // Hide launcher icon toggle
        switchHideIcon.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            setLauncherIconHidden(checked)
            showSnack(
                if (checked) "已隐藏桌面图标，可从 LSPosed 管理器模块列表重新打开"
                else "已恢复桌面图标"
            )
        }

        btnViewLogs.setOnClickListener { openLogcatDialog() }

        btnResetDefaults.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("恢复默认调校参数？")
                .setMessage("将重置手感配置为「清脆机械」、振幅 100%、时长 1.00x、夜间柔化 23:00–07:00，并启用全部场景触感签名。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复默认") { _, _ ->
                    config = HapticConfig.DEFAULT
                    ServiceBridge.saveConfig(config)
                    selectedPreset = WaveformCatalog.byId(config.profile.previewPresetId)
                    renderAllUi(animatePreview = false)
                    auditionPreset(selectedPreset, animate = true)
                    showSnack("已恢复默认马达调校参数")
                }
                .show()
        }
    }

    private fun updateConfig(transform: (HapticConfig) -> HapticConfig) {
        config = transform(config).sanitized()
        ServiceBridge.saveConfig(config)
        renderAllUi(animatePreview = false)
    }

    private fun renderAllUi(animatePreview: Boolean) {
        bindingUi = true
        try {
            switchMasterEnabled.isChecked = config.masterEnabled
            sliderAmplitude.value = config.amplitudeScalePct.toFloat()
            tvAmplitudeValue.text = "${config.amplitudeScalePct}%"
            sliderDuration.value = config.durationScalePct.toFloat()
            tvDurationValue.text = String.format(Locale.US, "%.2fx", config.durationScalePct / 100f)

            switchQuietHours.isChecked = config.quietHoursEnabled
            layoutQuietDetails.visibility = if (config.quietHoursEnabled) View.VISIBLE else View.GONE
            btnQuietStart.text = "开始 ${TactileCurveMath.formatMinuteOfDay(config.quietStartMinute)}"
            btnQuietEnd.text = "结束 ${TactileCurveMath.formatMinuteOfDay(config.quietEndMinute)}"
            sliderQuietSoften.value = config.quietSoftenPct.toFloat()
            tvQuietSoftenValue.text = "${config.quietSoftenPct}%"

            val quietNow = TactileCurveMath.isQuietHoursActive(config, HapticConfigPrefs.currentMinuteOfDay())
            tvQuietStatusBadge.text = when {
                !config.quietHoursEnabled -> "未开启"
                quietNow -> "夜间柔化生效中 (${config.quietSoftenPct}%)"
                else -> "待命 · ${TactileCurveMath.formatMinuteOfDay(config.quietStartMinute)}–${TactileCurveMath.formatMinuteOfDay(config.quietEndMinute)}"
            }
            tvQuietStatusBadge.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (quietNow) R.color.status_warn_fg else R.color.text_secondary
                )
            )

            switchBypassAlarm.isChecked = config.bypassAlarmRingtone
            switchEventCharging.isChecked = config.eventChargingEnabled
            switchEventBatteryFull.isChecked = config.eventBatteryFullEnabled
            switchEventUnlock.isChecked = config.eventUnlockEnabled
            switchEventScreenshot.isChecked = config.eventScreenshotEnabled
            switchHideIcon.isChecked = isLauncherIconHidden()

            renderProfileCardSelection()
            renderWaveformCardSelection()
            renderPreviewModeChip()
            updatePreviewCanvas(animate = animatePreview)
        } finally {
            bindingUi = false
        }
    }

    private fun renderProfileCardSelection() {
        val strokeSelected = ContextCompat.getColor(this, R.color.accent_primary)
        val strokeIdle = ContextCompat.getColor(this, R.color.divider_color)
        val bgSelected = ContextCompat.getColor(this, R.color.card_selected_bg)
        val bgIdle = ContextCompat.getColor(this, R.color.card_bg)
        val density = resources.displayMetrics.density

        for ((profile, card) in profileCards) {
            val active = profile == config.profile
            card.strokeColor = if (active) strokeSelected else strokeIdle
            card.strokeWidth = ((if (active) 2.0f else 1.0f) * density).toInt()
            card.setCardBackgroundColor(if (active) bgSelected else bgIdle)
        }
    }

    private fun renderWaveformCardSelection() {
        val strokeSelected = ContextCompat.getColor(this, R.color.accent_cyan)
        val strokeIdle = ContextCompat.getColor(this, R.color.divider_color)
        val bgSelected = ContextCompat.getColor(this, R.color.wf_selected_bg)
        val bgIdle = ContextCompat.getColor(this, R.color.card_subtle_bg)
        val density = resources.displayMetrics.density

        for ((preset, card) in waveformButtons) {
            val active = preset == selectedPreset
            card.strokeColor = if (active) strokeSelected else strokeIdle
            card.strokeWidth = ((if (active) 1.8f else 1.0f) * density).toInt()
            card.setCardBackgroundColor(if (active) bgSelected else bgIdle)
        }
    }

    private fun renderPreviewModeChip() {
        chipPreviewMode.text = if (previewRawMode) "对比模式：原始硬件波形" else "当前模式：已应用手感曲线"
    }

    private fun buildWaveformForDisplay(preset: WaveformPreset): ScaledWaveform {
        return if (previewRawMode) {
            ScaledWaveform(
                timings = preset.timings.copyOf(),
                amplitudes = preset.amplitudes.copyOf(),
                totalDurationMs = preset.totalDurationMs,
                peakAmplitude = preset.peakAmplitude,
                quietHoursApplied = false
            )
        } else {
            TactileCurveMath.scaleWaveform(
                timings = preset.timings,
                amplitudes = preset.amplitudes,
                config = config,
                nowMinuteOfDay = HapticConfigPrefs.currentMinuteOfDay()
            )
        }
    }

    private fun updatePreviewCanvas(animate: Boolean) {
        val wf = buildWaveformForDisplay(selectedPreset)
        waveformPreview.showWaveform(
            title = "${selectedPreset.titleZh} (${selectedPreset.subtitleEn})",
            waveform = wf,
            isRaw = previewRawMode,
            animatePlayback = animate
        )
    }

    private fun auditionEvent(event: HapticEvent) {
        val preset = WaveformCatalog.forEvent(event)
        selectedPreset = preset
        renderWaveformCardSelection()
        auditionPreset(preset, animate = true)
    }

    private fun auditionPreset(preset: WaveformPreset, animate: Boolean) {
        val wf = buildWaveformForDisplay(preset)
        waveformPreview.showWaveform(
            title = "${preset.titleZh} (${preset.subtitleEn})",
            waveform = wf,
            isRaw = previewRawMode,
            animatePlayback = animate
        )
        val ok = MotorPlayer.playWaveform(this, wf, VibrationAttributes.USAGE_HARDWARE_FEEDBACK)
        Log.i(
            TAG,
            "Audition [${preset.id}] raw=$previewRawMode played=$ok peak=${wf.peakAmplitude} dur=${wf.totalDurationMs}ms"
        )
        if (!ok) {
            showSnack("无法驱动震动马达（请检查系统勿扰/震动开关或硬件支持）")
        }
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        val okBg = ContextCompat.getColor(this, R.color.status_ok_bg)
        val okFg = ContextCompat.getColor(this, R.color.status_ok_fg)
        val warnBg = ContextCompat.getColor(this, R.color.status_warn_bg)
        val warnFg = ContextCompat.getColor(this, R.color.status_warn_fg)

        if (!state.bound) {
            cardStatus.setCardBackgroundColor(warnBg)
            tvStatusTitle.setTextColor(warnFg)
            tvStatusTitle.text = "LSPosed API 102 未连接（本地测试台可用）"
            tvStatusDetail.setTextColor(warnFg)
            tvStatusDetail.text = "请在 LSPosed 管理器中启用本模块，勾选「系统框架」与「系统界面」作用域并重启；当前仍可在下方实时试震 8 组线性马达波形。"
            btnRequestScopes.visibility = View.GONE
            applyScopePill(tvScopeSystemBadge, "system · 未连接", active = false)
            applyScopePill(tvScopeSysUiBadge, "systemui · 未连接", active = false)
            return
        }

        applyScopePill(
            tvScopeSystemBadge,
            if (state.hasSystemScope) "system · 已授权" else "system · 缺失",
            active = state.hasSystemScope
        )
        applyScopePill(
            tvScopeSysUiBadge,
            if (state.hasSystemUiScope) "systemui · 已授权" else "systemui · 缺失",
            active = state.hasSystemUiScope
        )

        if (state.hasAllScopes) {
            cardStatus.setCardBackgroundColor(okBg)
            tvStatusTitle.setTextColor(okFg)
            tvStatusTitle.text = "${state.frameworkName} ${state.frameworkVersion} · API ${state.apiVersion} 已激活"
            tvStatusDetail.setTextColor(okFg)
            tvStatusDetail.text = "双作用域已就绪（活跃目标进程：${state.runningTargets}），配置修改将通过 RemotePreferences 实时同步。"
            btnRequestScopes.visibility = View.GONE
        } else {
            cardStatus.setCardBackgroundColor(warnBg)
            tvStatusTitle.setTextColor(warnFg)
            tvStatusTitle.text = "${state.frameworkName} API ${state.apiVersion} 已连接 · 缺少作用域"
            tvStatusDetail.setTextColor(warnFg)
            tvStatusDetail.text = "需要同时授予「系统框架 (system)」与「系统界面 (com.android.systemui)」以完整启用全局曲线与系统事件触感。"
            btnRequestScopes.visibility = View.VISIBLE
        }

        // Refresh UI with authoritative RemotePreferences values once bound
        config = ServiceBridge.loadConfig()
        renderAllUi(animatePreview = false)
    }

    private fun applyScopePill(view: TextView, label: String, active: Boolean) {
        view.text = label
        val fg = ContextCompat.getColor(this, if (active) R.color.status_ok_fg else R.color.status_warn_fg)
        val bg = ContextCompat.getColor(this, if (active) R.color.pill_ok_bg else R.color.pill_warn_bg)
        view.setTextColor(fg)
        view.background?.mutate()?.setTint(bg)
    }

    private fun showTimePicker(title: String, initialMinute: Int, onPicked: (Int) -> Unit) {
        val h = (initialMinute / 60).coerceIn(0, 23)
        val m = (initialMinute % 60).coerceIn(0, 59)
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(TimeFormat.CLOCK_24H)
            .setHour(h)
            .setMinute(m)
            .setTitleText(title)
            .build()
        picker.addOnPositiveButtonClickListener {
            onPicked(picker.hour * 60 + picker.minute)
        }
        picker.show(supportFragmentManager, "hapticcraft_time_picker")
    }

    private fun openLogcatDialog() {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { LogcatReader.readLogs() }
            val tv = TextView(this@MainActivity).apply {
                text = result.content
                typeface = Typeface.MONOSPACE
                textSize = 11.5f
                setTextIsSelectable(true)
                val pad = (16 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, pad)
            }
            val scroll = ScrollView(this@MainActivity).apply { addView(tv) }
            val title = if (result.fromRoot) "模块运行日志 (Root Logcat)" else "模块运行日志 (本地 Logcat)"
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(title)
                .setView(scroll)
                .setNeutralButton("复制日志") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("HapticCraft Logs", result.content))
                    showSnack("日志已复制到剪贴板")
                }
                .setNegativeButton("刷新") { _, _ -> openLogcatDialog() }
                .setPositiveButton("关闭", null)
                .show()
        }
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(this, "${BuildConfig.APPLICATION_ID}.MainActivityLauncher")

    private fun isLauncherIconHidden(): Boolean {
        val state = packageManager.getComponentEnabledSetting(launcherAliasComponent())
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun setLauncherIconHidden(hidden: Boolean) {
        val newState = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        packageManager.setComponentEnabledSetting(
            launcherAliasComponent(),
            newState,
            PackageManager.DONT_KILL_APP
        )
    }

    private fun showSnack(message: String) {
        Snackbar.make(rootView, message, Snackbar.LENGTH_SHORT).show()
    }
}
