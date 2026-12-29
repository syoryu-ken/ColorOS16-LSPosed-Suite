package io.github.screentone.ui

import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import io.github.screentone.BuildConfig
import io.github.screentone.R
import io.github.screentone.model.AppDisplayPolicy
import io.github.screentone.model.DisplayStateResolver
import io.github.screentone.model.EffectiveModeSource
import io.github.screentone.model.NightScheduleEvaluator
import io.github.screentone.model.PolicyStore
import io.github.screentone.model.ScreenToneConfig
import io.github.screentone.model.ToneFilterMath
import io.github.screentone.model.TonePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Main configuration console for ScreenTone (护眼色温与显示策略).
 * Communicates with hooks exclusively through ServiceBridge (LSPosed API 102 XposedService).
 */
class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var config: ScreenToneConfig = ScreenToneConfig()
    private var isBindingUi = false
    private var lastLiveBroadcastMs = 0L

    // Header & status
    private lateinit var tvHeaderBadge: TextView
    private lateinit var statusBanner: View
    private lateinit var tvFrameworkStatusTitle: TextView
    private lateinit var tvFrameworkStatusDetail: TextView
    private lateinit var tvScopeSystemBadge: TextView
    private lateinit var tvScopeSystemUiBadge: TextView
    private lateinit var btnRequestScopes: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton

    // Live preview & master controls
    private lateinit var switchMasterEnabled: MaterialSwitch
    private lateinit var tvEffectiveModeReason: TextView
    private lateinit var viewPreviewOverlay: View
    private lateinit var tvPreviewTelemetry: TextView
    private lateinit var presetContainer: LinearLayout
    private lateinit var tvPresetDescription: TextView
    private lateinit var btnResetPresetDefaults: TextView
    private lateinit var tvDimValue: TextView
    private lateinit var sliderDim: Slider
    private lateinit var tvWarmthValue: TextView
    private lateinit var sliderWarmth: Slider
    private lateinit var tvSafetyCapNotice: TextView
    private val presetCards = LinkedHashMap<TonePreset, MaterialCardView>()

    // Night schedule
    private lateinit var switchNightSchedule: MaterialSwitch
    private lateinit var tvNightWindowStatus: TextView
    private lateinit var nightScheduleDetails: View
    private lateinit var btnNightStartTime: View
    private lateinit var btnNightEndTime: View
    private lateinit var tvNightStartValue: TextView
    private lateinit var tvNightEndValue: TextView
    private lateinit var btnNightPresetPicker: View
    private lateinit var tvNightPresetValue: TextView
    private lateinit var tvNightDimValue: TextView
    private lateinit var sliderNightDim: Slider
    private lateinit var tvNightWarmthValue: TextView
    private lateinit var sliderNightWarmth: Slider

    // Per-app policies
    private lateinit var switchPerAppEnabled: MaterialSwitch
    private lateinit var tvCountOriginal: TextView
    private lateinit var tvCountPaper: TextView
    private lateinit var tvCountBoost: TextView
    private lateinit var tvBoostFloorValue: TextView
    private lateinit var sliderBoostFloor: Slider
    private lateinit var btnManageApps: MaterialButton
    private lateinit var btnResetDefaultPolicies: MaterialButton
    private lateinit var policyListContainer: LinearLayout
    private lateinit var tvEmptyPolicies: TextView

    // Diagnostics & advanced
    private lateinit var switchDebugLog: MaterialSwitch
    private lateinit var switchShowLauncherIcon: MaterialSwitch
    private lateinit var btnViewLogs: MaterialButton
    private lateinit var btnForceSyncOverlay: MaterialButton
    private lateinit var tvFooterInfo: TextView

    private val appLabelCache = HashMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        applyEdgeToEdgeInsets()
        bindViews()
        buildPresetCards()
        setupListeners()

        tvFooterInfo.text =
            "ScreenTone v${BuildConfig.VERSION_NAME} · ${BuildConfig.APPLICATION_ID} · Modern Xposed API 102"

        config = ServiceBridge.readConfig()
        renderAll()
    }

    override fun onStart() {
        super.onStart()
        ServiceBridge.addListener(this)
        ServiceBridge.refreshConnectionState()
        config = ServiceBridge.readConfig()
        renderAll()
    }

    override fun onStop() {
        ServiceBridge.removeListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        renderFrameworkStatus(state)
        if (state.bound) {
            config = ServiceBridge.readConfig()
            renderAll()
        }
    }

    private fun applyEdgeToEdgeInsets() {
        val container = findViewById<View>(R.id.contentContainer)
        val baseLeft = container.paddingLeft
        val baseTop = container.paddingTop
        val baseRight = container.paddingRight
        val baseBottom = container.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                baseLeft + bars.left,
                baseTop + bars.top,
                baseRight + bars.right,
                baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun bindViews() {
        tvHeaderBadge = findViewById(R.id.tvHeaderBadge)
        statusBanner = findViewById(R.id.statusBanner)
        tvFrameworkStatusTitle = findViewById(R.id.tvFrameworkStatusTitle)
        tvFrameworkStatusDetail = findViewById(R.id.tvFrameworkStatusDetail)
        tvScopeSystemBadge = findViewById(R.id.tvScopeSystemBadge)
        tvScopeSystemUiBadge = findViewById(R.id.tvScopeSystemUiBadge)
        btnRequestScopes = findViewById(R.id.btnRequestScopes)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)

        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)
        tvEffectiveModeReason = findViewById(R.id.tvEffectiveModeReason)
        viewPreviewOverlay = findViewById(R.id.viewPreviewOverlay)
        tvPreviewTelemetry = findViewById(R.id.tvPreviewTelemetry)
        presetContainer = findViewById(R.id.presetContainer)
        tvPresetDescription = findViewById(R.id.tvPresetDescription)
        btnResetPresetDefaults = findViewById(R.id.btnResetPresetDefaults)
        tvDimValue = findViewById(R.id.tvDimValue)
        sliderDim = findViewById(R.id.sliderDim)
        tvWarmthValue = findViewById(R.id.tvWarmthValue)
        sliderWarmth = findViewById(R.id.sliderWarmth)
        tvSafetyCapNotice = findViewById(R.id.tvSafetyCapNotice)

        switchNightSchedule = findViewById(R.id.switchNightSchedule)
        tvNightWindowStatus = findViewById(R.id.tvNightWindowStatus)
        nightScheduleDetails = findViewById(R.id.nightScheduleDetails)
        btnNightStartTime = findViewById(R.id.btnNightStartTime)
        btnNightEndTime = findViewById(R.id.btnNightEndTime)
        tvNightStartValue = findViewById(R.id.tvNightStartValue)
        tvNightEndValue = findViewById(R.id.tvNightEndValue)
        btnNightPresetPicker = findViewById(R.id.btnNightPresetPicker)
        tvNightPresetValue = findViewById(R.id.tvNightPresetValue)
        tvNightDimValue = findViewById(R.id.tvNightDimValue)
        sliderNightDim = findViewById(R.id.sliderNightDim)
        tvNightWarmthValue = findViewById(R.id.tvNightWarmthValue)
        sliderNightWarmth = findViewById(R.id.sliderNightWarmth)

        switchPerAppEnabled = findViewById(R.id.switchPerAppEnabled)
        tvCountOriginal = findViewById(R.id.tvCountOriginal)
        tvCountPaper = findViewById(R.id.tvCountPaper)
        tvCountBoost = findViewById(R.id.tvCountBoost)
        tvBoostFloorValue = findViewById(R.id.tvBoostFloorValue)
        sliderBoostFloor = findViewById(R.id.sliderBoostFloor)
        btnManageApps = findViewById(R.id.btnManageApps)
        btnResetDefaultPolicies = findViewById(R.id.btnResetDefaultPolicies)
        policyListContainer = findViewById(R.id.policyListContainer)
        tvEmptyPolicies = findViewById(R.id.tvEmptyPolicies)

        switchDebugLog = findViewById(R.id.switchDebugLog)
        switchShowLauncherIcon = findViewById(R.id.switchShowLauncherIcon)
        btnViewLogs = findViewById(R.id.btnViewLogs)
        btnForceSyncOverlay = findViewById(R.id.btnForceSyncOverlay)
        tvFooterInfo = findViewById(R.id.tvFooterInfo)
    }

    private fun buildPresetCards() {
        presetContainer.removeAllViews()
        presetCards.clear()
        val inflater = LayoutInflater.from(this)
        for (preset in TonePreset.entries) {
            val card = inflater.inflate(R.layout.item_preset_card, presetContainer, false) as MaterialCardView
            val swatch = card.findViewById<View>(R.id.viewPresetSwatch)
            val title = card.findViewById<TextView>(R.id.tvPresetTitle)
            val sub = card.findViewById<TextView>(R.id.tvPresetSub)

            swatch.backgroundTintList = ColorStateList.valueOf(preset.swatchColorRgb)
            title.text = preset.titleZh
            sub.text = preset.subtitleEn

            card.setOnClickListener {
                updateConfig(
                    config.copy(
                        activePreset = preset,
                        dimIntensity = preset.defaultDim,
                        warmthIntensity = preset.defaultWarmth
                    )
                )
            }
            presetContainer.addView(card)
            presetCards[preset] = card
        }
    }

    private fun setupListeners() {
        btnRequestScopes.setOnClickListener {
            ServiceBridge.requestMissingScopes(
                onApproved = {
                    showToast("双作用域授权成功，请重启 SystemUI 或重启设备生效")
                },
                onFailed = { message ->
                    showToast(message)
                }
            )
        }

        btnRestartSystemUi.setOnClickListener {
            confirmRestartSystemUi()
        }

        switchMasterEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig(config.copy(masterEnabled = isChecked))
        }

        btnResetPresetDefaults.setOnClickListener {
            val preset = config.activePreset
            updateConfig(
                config.copy(
                    dimIntensity = preset.defaultDim,
                    warmthIntensity = preset.defaultWarmth
                )
            )
            showToast("已恢复「${preset.titleZh}」推荐参数")
        }

        sliderDim.addOnChangeListener { _, value, fromUser ->
            if (isBindingUi || !fromUser) return@addOnChangeListener
            config = config.copy(dimIntensity = ToneFilterMath.sanitizeDimPercent(value.roundToInt()))
            renderPreviewAndSliders()
            throttleLiveBroadcast()
        }
        sliderDim.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                persistCurrentConfig()
            }
        })

        sliderWarmth.addOnChangeListener { _, value, fromUser ->
            if (isBindingUi || !fromUser) return@addOnChangeListener
            config = config.copy(warmthIntensity = ToneFilterMath.sanitizeWarmthPercent(value.roundToInt()))
            renderPreviewAndSliders()
            throttleLiveBroadcast()
        }
        sliderWarmth.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                persistCurrentConfig()
            }
        })

        switchNightSchedule.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig(config.copy(nightScheduleEnabled = isChecked))
        }

        btnNightStartTime.setOnClickListener {
            openTimePicker(
                initialMinute = config.nightStartMinute,
                onSelected = { minute ->
                    updateConfig(config.copy(nightStartMinute = minute))
                }
            )
        }

        btnNightEndTime.setOnClickListener {
            openTimePicker(
                initialMinute = config.nightEndMinute,
                onSelected = { minute ->
                    updateConfig(config.copy(nightEndMinute = minute))
                }
            )
        }

        btnNightPresetPicker.setOnClickListener {
            showNightPresetDialog()
        }

        sliderNightDim.addOnChangeListener { _, value, fromUser ->
            if (isBindingUi || !fromUser) return@addOnChangeListener
            config = config.copy(nightDimIntensity = ToneFilterMath.sanitizeDimPercent(value.roundToInt()))
            renderNightScheduleSection()
            renderPreviewAndSliders()
        }
        sliderNightDim.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                persistCurrentConfig()
            }
        })

        sliderNightWarmth.addOnChangeListener { _, value, fromUser ->
            if (isBindingUi || !fromUser) return@addOnChangeListener
            config = config.copy(nightWarmthIntensity = ToneFilterMath.sanitizeWarmthPercent(value.roundToInt()))
            renderNightScheduleSection()
            renderPreviewAndSliders()
        }
        sliderNightWarmth.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                persistCurrentConfig()
            }
        })

        switchPerAppEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig(config.copy(perAppEnabled = isChecked))
        }

        sliderBoostFloor.addOnChangeListener { _, value, fromUser ->
            if (isBindingUi || !fromUser) return@addOnChangeListener
            val floor = ToneFilterMath.sanitizeBoostBrightness(value.roundToInt())
            config = config.copy(boostBrightnessFloor = floor)
            tvBoostFloorValue.text = "${floor}%"
        }
        sliderBoostFloor.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                persistCurrentConfig()
            }
        })

        btnManageApps.setOnClickListener {
            showAppPickerDialog()
        }

        btnResetDefaultPolicies.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("恢复默认分应用策略")
                .setMessage("将重置为 13 款内置推荐策略（相册/相机原彩豁免、阅读类纸质护眼、地图/支付宝高亮锁定），是否继续？")
                .setPositiveButton("恢复默认") { _, _ ->
                    updateConfig(config.copy(appPolicies = PolicyStore.DEFAULT_APP_POLICIES))
                    showToast("已恢复默认分应用策略")
                }
                .setNegativeButton("取消", null)
                .show()
        }

        switchDebugLog.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            updateConfig(config.copy(debugLog = isChecked))
        }

        switchShowLauncherIcon.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            setLauncherIconVisible(isChecked)
        }

        btnViewLogs.setOnClickListener {
            showLogcatDialog()
        }

        btnForceSyncOverlay.setOnClickListener {
            val saved = ServiceBridge.saveConfig(this, config, notifySystemUi = true)
            showToast(if (saved) "已同步最新配置到 SystemUI 与系统框架" else "已广播刷新（请确认 LSPosed 服务已连接）")
        }
    }

    private fun updateConfig(newConfig: ScreenToneConfig) {
        config = newConfig.sanitized()
        renderAll()
        persistCurrentConfig()
    }

    private fun persistCurrentConfig() {
        ServiceBridge.saveConfig(this, config, notifySystemUi = true)
    }

    private fun throttleLiveBroadcast() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLiveBroadcastMs >= 40L) {
            lastLiveBroadcastMs = now
            ServiceBridge.notifySystemUiRefresh(this, config)
        }
    }

    private fun renderAll() {
        isBindingUi = true
        try {
            renderFrameworkStatus(ServiceBridge.connectionState)
            renderPreviewAndSliders()
            renderNightScheduleSection()
            renderPerAppSection()
            switchDebugLog.isChecked = config.debugLog
            switchShowLauncherIcon.isChecked = isLauncherIconVisible()
        } finally {
            isBindingUi = false
        }
    }

    private fun renderFrameworkStatus(state: ServiceBridge.ConnectionState) {
        val okBg = ContextCompat.getColor(this, R.color.status_ok_bg)
        val okFg = ContextCompat.getColor(this, R.color.status_ok_fg)
        val warnBg = ContextCompat.getColor(this, R.color.status_warn_bg)
        val warnFg = ContextCompat.getColor(this, R.color.status_warn_fg)

        if (state.bound && state.hasAllScopes) {
            statusBanner.backgroundTintList = ColorStateList.valueOf(okBg)
            tvFrameworkStatusTitle.setTextColor(okFg)
            tvFrameworkStatusDetail.setTextColor(okFg)
            tvFrameworkStatusTitle.text =
                "已连接 ${state.frameworkName} ${state.frameworkVersion} (API ${state.apiVersion})"
            tvFrameworkStatusDetail.text =
                "双作用域已全部就绪：system_server 负责前台识别与高亮锁定，SystemUI 负责防黑屏极暗色温滤层。"
            btnRequestScopes.isEnabled = false
            btnRequestScopes.text = "双作用域已就绪"
        } else if (state.bound) {
            statusBanner.backgroundTintList = ColorStateList.valueOf(warnBg)
            tvFrameworkStatusTitle.setTextColor(warnFg)
            tvFrameworkStatusDetail.setTextColor(warnFg)
            tvFrameworkStatusTitle.text =
                "已连接 ${state.frameworkName} (API ${state.apiVersion}) · 缺少必要作用域"
            tvFrameworkStatusDetail.text =
                "请点击下方「申请双作用域」，或在 LSPosed 中勾选系统框架 (system) 与系统界面 (com.android.systemui)。"
            btnRequestScopes.isEnabled = true
            btnRequestScopes.text = "申请双作用域"
        } else {
            statusBanner.backgroundTintList = ColorStateList.valueOf(warnBg)
            tvFrameworkStatusTitle.setTextColor(warnFg)
            tvFrameworkStatusDetail.setTextColor(warnFg)
            tvFrameworkStatusTitle.text = "LSPosed API 102 服务未连接（本地预览模式）"
            tvFrameworkStatusDetail.text =
                "请在 LSPosed 管理器启用 ScreenTone 模块并勾选 system 与 com.android.systemui，重启生效。"
            btnRequestScopes.isEnabled = true
            btnRequestScopes.text = "申请双作用域"
        }

        styleBadge(
            tvScopeSystemBadge,
            text = if (state.hasSystemScope) "system · 已授权" else "system · 未授权",
            bgColor = if (state.hasSystemScope) okBg else warnBg,
            fgColor = if (state.hasSystemScope) okFg else warnFg
        )
        styleBadge(
            tvScopeSystemUiBadge,
            text = if (state.hasSystemUiScope) "systemui · 已授权" else "systemui · 未授权",
            bgColor = if (state.hasSystemUiScope) okBg else warnBg,
            fgColor = if (state.hasSystemUiScope) okFg else warnFg
        )
    }

    private fun renderPreviewAndSliders() {
        val nowMin = currentMinuteOfDay()
        val resolved = DisplayStateResolver.resolve(config, nowMin, foregroundPackage = null)

        switchMasterEnabled.isChecked = config.masterEnabled
        tvEffectiveModeReason.text = resolved.reasonZh

        val accentSoft = ContextCompat.getColor(this, R.color.accent_primary_soft)
        val accentFg = ContextCompat.getColor(this, R.color.accent_primary)
        val subSurface = ContextCompat.getColor(this, R.color.sub_surface)
        val textSecondary = ContextCompat.getColor(this, R.color.text_secondary)

        val headerActive = resolved.overlayActive
        styleBadge(
            tvHeaderBadge,
            text = when (resolved.source) {
                EffectiveModeSource.GLOBAL_MANUAL -> config.activePreset.titleZh
                EffectiveModeSource.NIGHT_SCHEDULE -> "夜间生效"
                else -> "已关闭"
            },
            bgColor = if (headerActive) accentSoft else subSurface,
            fgColor = if (headerActive) accentFg else textSecondary
        )

        // Preview canvas displays live manual tuning when master is on or shows current manual preset preview
        val previewStats = if (resolved.source == EffectiveModeSource.NIGHT_SCHEDULE && !config.masterEnabled) {
            ToneFilterMath.computeOverlayStats(
                config.nightPreset,
                config.nightDimIntensity,
                config.nightWarmthIntensity
            )
        } else {
            ToneFilterMath.computeOverlayStats(
                config.activePreset,
                config.dimIntensity,
                config.warmthIntensity
            )
        }

        val displayArgb = if (resolved.overlayActive) {
            ToneFilterMath.clampOverlayArgbSafety(resolved.overlayArgb)
        } else {
            // Still render a subtle preview when sliders are adjusted so user sees exact preset look
            ToneFilterMath.clampOverlayArgbSafety(previewStats.argb)
        }
        viewPreviewOverlay.setBackgroundColor(displayArgb)

        val capTag = if (previewStats.safetyCapTriggered) " · 防黑屏已限幅" else ""
        val modeTag = if (resolved.overlayActive) "生效中" else "预览"
        tvPreviewTelemetry.text =
            "$modeTag · ~${previewStats.estimatedKelvin}K · 遮罩 ${previewStats.effectiveAlphaPercent}% / 上限 75%$capTag"

        // Preset cards active highlight
        val cardStrokeDefault = ContextCompat.getColor(this, R.color.card_stroke)
        for ((preset, card) in presetCards) {
            val selected = preset == config.activePreset
            card.strokeColor = if (selected) accentFg else cardStrokeDefault
            card.strokeWidth = dpToPx(if (selected) 2 else 1)
            card.setCardBackgroundColor(if (selected) accentSoft else subSurface)
        }
        tvPresetDescription.text = "${config.activePreset.titleZh}：${config.activePreset.descriptionZh}"

        val manualStats = ToneFilterMath.computeOverlayStats(
            config.activePreset,
            config.dimIntensity,
            config.warmthIntensity
        )
        sliderDim.value = config.dimIntensity.toFloat().coerceIn(0f, ToneFilterMath.MAX_USER_DIM_PERCENT.toFloat())
        sliderWarmth.value = config.warmthIntensity.toFloat().coerceIn(0f, ToneFilterMath.MAX_WARMTH_PERCENT.toFloat())
        tvDimValue.text = "${config.dimIntensity}% (上限 ${ToneFilterMath.MAX_USER_DIM_PERCENT}%)"
        tvWarmthValue.text = "${config.warmthIntensity}% (~${manualStats.estimatedKelvin}K)"

        tvSafetyCapNotice.text = if (manualStats.safetyCapTriggered) {
            "防黑屏安全锁已触发：原始叠加 ${(manualStats.rawCombinedAlpha * 100f).roundToInt()}% 已自动限制至 ≤75%，保证屏幕清晰可读。"
        } else {
            "防黑屏安全锁：用户降亮上限 70%，当前合成总遮罩 ${manualStats.effectiveAlphaPercent}%（安全上限 75%）。"
        }
    }

    private fun renderNightScheduleSection() {
        switchNightSchedule.isChecked = config.nightScheduleEnabled
        nightScheduleDetails.alpha = if (config.nightScheduleEnabled) 1f else 0.5f

        val startStr = NightScheduleEvaluator.formatMinute(config.nightStartMinute)
        val endStr = NightScheduleEvaluator.formatMinute(config.nightEndMinute)
        val inNight = NightScheduleEvaluator.isInNightWindow(
            enabled = config.nightScheduleEnabled,
            startMinute = config.nightStartMinute,
            endMinute = config.nightEndMinute,
            currentMinute = currentMinuteOfDay()
        )
        val crossesMidnight = config.nightStartMinute > config.nightEndMinute

        tvNightStartValue.text = startStr
        tvNightEndValue.text = endStr
        tvNightPresetValue.text = "${config.nightPreset.titleZh} ›"
        tvNightWindowStatus.text = when {
            !config.nightScheduleEnabled -> "已关闭自动定时，仅响应手动或快捷磁贴"
            inNight -> "当前处于夜间护眼时段（$startStr → $endStr）"
            crossesMidnight -> "每日跨午夜自动启用（$startStr → 次日 $endStr）"
            else -> "每日自动启用（$startStr → $endStr）"
        }

        sliderNightDim.value = config.nightDimIntensity.toFloat().coerceIn(0f, ToneFilterMath.MAX_USER_DIM_PERCENT.toFloat())
        sliderNightWarmth.value = config.nightWarmthIntensity.toFloat().coerceIn(0f, ToneFilterMath.MAX_WARMTH_PERCENT.toFloat())
        tvNightDimValue.text = "${config.nightDimIntensity}%"
        tvNightWarmthValue.text = "${config.nightWarmthIntensity}%"
    }

    private fun renderPerAppSection() {
        switchPerAppEnabled.isChecked = config.perAppEnabled

        val floor = ToneFilterMath.sanitizeBoostBrightness(config.boostBrightnessFloor)
        val snappedFloor = ((floor / 5) * 5).coerceIn(
            ToneFilterMath.MIN_BOOST_BRIGHTNESS,
            ToneFilterMath.MAX_BOOST_BRIGHTNESS
        )
        sliderBoostFloor.value = snappedFloor.toFloat()
        tvBoostFloorValue.text = "${floor}%"

        val originalBg = ContextCompat.getColor(this, R.color.policy_original_bg)
        val originalFg = ContextCompat.getColor(this, R.color.policy_original_fg)
        val paperBg = ContextCompat.getColor(this, R.color.policy_paper_bg)
        val paperFg = ContextCompat.getColor(this, R.color.policy_paper_fg)
        val boostBg = ContextCompat.getColor(this, R.color.policy_boost_bg)
        val boostFg = ContextCompat.getColor(this, R.color.policy_boost_fg)

        val countOriginal = config.appPolicies.values.count { it == AppDisplayPolicy.ORIGINAL_COLOR }
        val countPaper = config.appPolicies.values.count { it == AppDisplayPolicy.PAPER_READING }
        val countBoost = config.appPolicies.values.count { it == AppDisplayPolicy.HIGH_BRIGHTNESS }

        styleBadge(tvCountOriginal, "原彩豁免 $countOriginal", originalBg, originalFg)
        styleBadge(tvCountPaper, "纸质护眼 $countPaper", paperBg, paperFg)
        styleBadge(tvCountBoost, "高亮锁定 $countBoost", boostBg, boostFg)

        policyListContainer.removeAllViews()
        val entries = config.appPolicies.entries
            .filter { it.value != AppDisplayPolicy.FOLLOW_GLOBAL }
            .sortedWith(compareBy<Map.Entry<String, AppDisplayPolicy>> { it.value.ordinal }.thenBy { it.key })

        if (entries.isEmpty()) {
            tvEmptyPolicies.visibility = View.VISIBLE
            return
        }
        tvEmptyPolicies.visibility = View.GONE

        val inflater = LayoutInflater.from(this)
        entries.forEachIndexed { idx, (pkg, policy) ->
            val row = inflater.inflate(R.layout.item_app_policy, policyListContainer, false)
            val tvLabel = row.findViewById<TextView>(R.id.tvAppLabel)
            val tvPkg = row.findViewById<TextView>(R.id.tvAppPackage)
            val tvBadge = row.findViewById<TextView>(R.id.tvPolicyBadge)

            val label = resolveAppLabel(pkg)
            tvLabel.text = label
            tvPkg.text = pkg
            applyPolicyBadgeStyle(tvBadge, policy)

            row.setOnClickListener {
                showSingleAppPolicyDialog(pkg, label, policy)
            }
            policyListContainer.addView(row)

            if (idx < entries.lastIndex) {
                val divider = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1
                    )
                    setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.divider_color))
                }
                policyListContainer.addView(divider)
            }
        }
    }

    private fun applyPolicyBadgeStyle(badge: TextView, policy: AppDisplayPolicy) {
        when (policy) {
            AppDisplayPolicy.ORIGINAL_COLOR -> styleBadge(
                badge,
                policy.shortBadgeZh,
                ContextCompat.getColor(this, R.color.policy_original_bg),
                ContextCompat.getColor(this, R.color.policy_original_fg)
            )
            AppDisplayPolicy.PAPER_READING -> styleBadge(
                badge,
                policy.shortBadgeZh,
                ContextCompat.getColor(this, R.color.policy_paper_bg),
                ContextCompat.getColor(this, R.color.policy_paper_fg)
            )
            AppDisplayPolicy.HIGH_BRIGHTNESS -> styleBadge(
                badge,
                policy.shortBadgeZh,
                ContextCompat.getColor(this, R.color.policy_boost_bg),
                ContextCompat.getColor(this, R.color.policy_boost_fg)
            )
            AppDisplayPolicy.FOLLOW_GLOBAL -> styleBadge(
                badge,
                policy.shortBadgeZh,
                ContextCompat.getColor(this, R.color.sub_surface),
                ContextCompat.getColor(this, R.color.text_secondary)
            )
        }
    }

    private fun openTimePicker(initialMinute: Int, onSelected: (Int) -> Unit) {
        val norm = NightScheduleEvaluator.normalizeMinute(initialMinute)
        val hour = norm / 60
        val minute = norm % 60
        TimePickerDialog(
            this,
            { _, pickedHour, pickedMinute ->
                onSelected(NightScheduleEvaluator.toMinuteOfDay(pickedHour, pickedMinute))
            },
            hour,
            minute,
            true
        ).show()
    }

    private fun showNightPresetDialog() {
        val presets = TonePreset.entries
        val labels = presets.map { "${it.titleZh}（${it.subtitleEn}）" }.toTypedArray()
        val currentIdx = presets.indexOf(config.nightPreset).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle("选择夜间自动预设")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = presets[which]
                updateConfig(
                    config.copy(
                        nightPreset = chosen,
                        nightDimIntensity = chosen.defaultDim,
                        nightWarmthIntensity = chosen.defaultWarmth
                    )
                )
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSingleAppPolicyDialog(
        packageName: String,
        appLabel: String,
        currentPolicy: AppDisplayPolicy
    ) {
        val policies = AppDisplayPolicy.entries
        val items = policies.map { "${it.titleZh}\n${it.descriptionZh}" }.toTypedArray()
        val selectedIndex = policies.indexOf(currentPolicy).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle("$appLabel")
            .setSingleChoiceItems(items, selectedIndex) { dialog, which ->
                val chosen = policies[which]
                val updatedMap = LinkedHashMap(config.appPolicies)
                if (chosen == AppDisplayPolicy.FOLLOW_GLOBAL) {
                    updatedMap.remove(packageName)
                } else {
                    updatedMap[packageName] = chosen
                }
                updateConfig(config.copy(appPolicies = updatedMap))
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private data class AppChoice(
        val packageName: String,
        val label: String,
        val policy: AppDisplayPolicy
    )

    private fun showAppPickerDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_app_picker, null)
        val etSearch = dialogView.findViewById<EditText>(R.id.etAppSearch)
        val btnAddCustom = dialogView.findViewById<MaterialButton>(R.id.btnAddCustomPkg)
        val listView = dialogView.findViewById<ListView>(R.id.listApps)

        val allApps = mutableListOf<AppChoice>()
        val filteredApps = mutableListOf<AppChoice>()

        val adapter = object : ArrayAdapter<AppChoice>(this, R.layout.item_app_policy, filteredApps) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(context)
                    .inflate(R.layout.item_app_policy, parent, false)
                val item = filteredApps[position]
                view.findViewById<TextView>(R.id.tvAppLabel).text = item.label
                view.findViewById<TextView>(R.id.tvAppPackage).text = item.packageName
                val badge = view.findViewById<TextView>(R.id.tvPolicyBadge)
                applyPolicyBadgeStyle(badge, item.policy)
                return view
            }
        }
        listView.adapter = adapter

        fun applyFilter(query: String) {
            val q = query.trim().lowercase()
            filteredApps.clear()
            for (app in allApps) {
                if (q.isEmpty() ||
                    app.label.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q)
                ) {
                    filteredApps.add(app)
                }
            }
            adapter.notifyDataSetChanged()
            val looksLikePkg = q.contains('.') && !q.contains(' ') && q.length >= 4
            btnAddCustom.visibility = if (looksLikePkg) View.VISIBLE else View.GONE
            if (looksLikePkg) {
                btnAddCustom.text = "为包名「$q」设置显示策略"
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("选择应用配置显示策略")
            .setView(dialogView)
            .setNegativeButton("关闭", null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val selected = filteredApps.getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            showSingleAppPolicyDialog(selected.packageName, selected.label, selected.policy)
        }

        btnAddCustom.setOnClickListener {
            val rawPkg = etSearch.text.toString().trim()
            if (rawPkg.isNotEmpty()) {
                dialog.dismiss()
                val existing = PolicyStore.resolvePolicy(config.appPolicies, rawPkg)
                showSingleAppPolicyDialog(rawPkg, resolveAppLabel(rawPkg), existing)
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                applyFilter(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        dialog.show()

        uiScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                loadCandidateApps()
            }
            allApps.clear()
            allApps.addAll(loaded)
            applyFilter(etSearch.text?.toString().orEmpty())
        }
    }

    private fun loadCandidateApps(): List<AppChoice> {
        val map = LinkedHashMap<String, String>()
        val pm = packageManager

        // 1. Installed launcher apps via <queries>
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            pm.queryIntentActivities(mainIntent, 0)
        }.getOrDefault(emptyList())

        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == packageName) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            map[pkg] = label
            appLabelCache[pkg] = label
        }

        // 2. Merge curated known packages and existing configured packages
        for ((pkg, label) in PolicyStore.KNOWN_APP_LABELS) {
            map.putIfAbsent(pkg, label)
        }
        for (pkg in config.appPolicies.keys) {
            map.putIfAbsent(pkg, resolveAppLabel(pkg))
        }

        return map.entries.map { (pkg, label) ->
            AppChoice(
                packageName = pkg,
                label = label,
                policy = PolicyStore.resolvePolicy(config.appPolicies, pkg)
            )
        }.sortedWith(
            compareByDescending<AppChoice> { it.policy != AppDisplayPolicy.FOLLOW_GLOBAL }
                .thenBy { it.label.lowercase() }
        )
    }

    private fun resolveAppLabel(pkg: String): String {
        appLabelCache[pkg]?.let { return it }
        val pmLabel = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrNull()
        val label = pmLabel?.takeIf { it.isNotBlank() }
            ?: PolicyStore.KNOWN_APP_LABELS[pkg]
            ?: pkg
        appLabelCache[pkg] = label
        return label
    }

    private fun confirmRestartSystemUi() {
        MaterialAlertDialogBuilder(this)
            .setTitle("重启 SystemUI (Root)")
            .setMessage("将通过 Root 权限重启 com.android.systemui 使最新钩子立即生效，屏幕会短暂黑屏数秒后自动恢复，是否继续？")
            .setPositiveButton("立即重启") { _, _ ->
                uiScope.launch {
                    val (_, msg) = withContext(Dispatchers.IO) {
                        RootBridge.restartSystemUi()
                    }
                    showToast(msg)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showLogcatDialog() {
        val loadingDialog = MaterialAlertDialogBuilder(this)
            .setTitle("正在读取运行日志…")
            .setMessage("正在采集 ScreenToneModule / ToneOverlay / PerAppDisplay 日志")
            .setCancelable(false)
            .show()

        uiScope.launch {
            val logText = withContext(Dispatchers.IO) {
                RootBridge.readLogcat()
            }
            loadingDialog.dismiss()

            val textView = TextView(this@MainActivity).apply {
                text = logText
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                setPadding(dpToPx(16), dpToPx(12), dpToPx(16), dpToPx(12))
            }
            val scroll = ScrollView(this@MainActivity).apply {
                addView(textView)
            }

            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("ScreenTone 模块运行日志")
                .setView(scroll)
                .setPositiveButton("复制日志") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("ScreenTone Log", logText))
                    showToast("已复制日志到剪贴板")
                }
                .setNegativeButton("关闭", null)
                .show()
        }
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(this, "${packageName}.MainActivityLauncher")

    private fun isLauncherIconVisible(): Boolean {
        val state = packageManager.getComponentEnabledSetting(launcherAliasComponent())
        return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun setLauncherIconVisible(visible: Boolean) {
        val targetState = if (visible) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            packageManager.setComponentEnabledSetting(
                launcherAliasComponent(),
                targetState,
                PackageManager.DONT_KILL_APP
            )
            showToast(if (visible) "已恢复桌面图标" else "已隐藏桌面图标（可从 LSPosed 模块设置打开）")
        }.onFailure {
            showToast("切换桌面图标状态失败：${it.message}")
        }
    }

    private fun styleBadge(view: TextView, text: String, bgColor: Int, fgColor: Int) {
        view.text = text
        view.backgroundTintList = ColorStateList.valueOf(bgColor)
        view.setTextColor(fgColor)
    }

    private fun currentMinuteOfDay(): Int {
        val cal = Calendar.getInstance()
        return NightScheduleEvaluator.toMinuteOfDay(
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).roundToInt()

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
