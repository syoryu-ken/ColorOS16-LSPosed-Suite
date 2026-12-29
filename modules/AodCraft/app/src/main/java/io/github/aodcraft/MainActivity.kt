package io.github.aodcraft

import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import io.github.aodcraft.model.AodConfig
import io.github.aodcraft.model.AodPalette
import io.github.aodcraft.model.AodScheduleEngine
import io.github.aodcraft.model.OledBurnInShift
import io.github.aodcraft.model.TelemetryFormatter
import io.github.aodcraft.view.AodAccentView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clockHandler = Handler(Looper.getMainLooper())

    // Views — Status
    private lateinit var mainContentContainer: LinearLayout
    private lateinit var statusIndicatorDot: View
    private lateinit var textStatusTitle: TextView
    private lateinit var textStatusDetail: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var switchMasterEnabled: MaterialSwitch

    // Views — Pure #000000 OLED Live Preview
    private lateinit var textPreviewBadge: TextView
    private lateinit var oledPreviewCanvas: FrameLayout
    private lateinit var previewClockGroup: LinearLayout
    private lateinit var textPreviewClock: TextView
    private lateinit var textPreviewDate: TextView
    private lateinit var previewNotifDot1: View
    private lateinit var previewNotifDot2: View
    private lateinit var previewNotifDot3: View
    private lateinit var aodAccentPreview: AodAccentView
    private lateinit var textPreviewPausedOverlay: TextView
    private lateinit var togglePreviewPeriod: MaterialButtonToggleGroup
    private lateinit var btnPreviewDay: MaterialButton
    private lateinit var btnPreviewNight: MaterialButton
    private lateinit var btnPreviewCharging: MaterialButton
    private lateinit var btnStepBurnIn: MaterialButton
    private lateinit var textPreviewShiftOffset: TextView

    // Views — Widget & Aesthetic Controls
    private lateinit var switchWidgetEnabled: MaterialSwitch
    private lateinit var paletteSwatchContainer: LinearLayout
    private lateinit var editSignature: TextInputEditText
    private lateinit var switchBatteryTemp: MaterialSwitch
    private lateinit var switchWeekday: MaterialSwitch
    private lateinit var switchChargingBar: MaterialSwitch
    private lateinit var switchPreserveNotifTint: MaterialSwitch
    private lateinit var switchBurnInProtection: MaterialSwitch
    private lateinit var textVerticalBiasValue: TextView
    private lateinit var sliderVerticalBias: Slider

    // Views — Brightness & Schedule Controls
    private lateinit var switchBrightnessOverride: MaterialSwitch
    private lateinit var textDayBrightnessValue: TextView
    private lateinit var sliderDayBrightness: Slider
    private lateinit var textNightBrightnessValue: TextView
    private lateinit var sliderNightBrightness: Slider
    private lateinit var chipNightStart: LinearLayout
    private lateinit var chipNightEnd: LinearLayout
    private lateinit var textNightStartTime: TextView
    private lateinit var textNightEndTime: TextView
    private lateinit var textScheduleSummary: TextView
    private lateinit var switchAutoPauseNight: MaterialSwitch

    // Views — Tools & Footer
    private lateinit var btnRestartSystemUi: MaterialButton
    private lateinit var btnViewLogs: MaterialButton
    private lateinit var btnResetDefaults: MaterialButton
    private lateinit var textFooterVersion: TextView

    // Interactive preview state
    private var previewNightMode: Boolean = false
    private var previewSimulatedCharging: Boolean = true
    private var previewBatteryPercent: Int = 86
    private var previewBatteryTempTenthsC: Int = 334
    private var previewBaseTimestampMs: Long = System.currentTimeMillis()
    private var previewShiftStepCount: Long = 0L

    private var isBindingUi: Boolean = false
    private val paletteViews = LinkedHashMap<AodPalette, LinearLayout>()

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 334)
            if (level >= 0 && scale > 0) {
                previewBatteryPercent = TelemetryFormatter.formatBatteryLevel(level, scale)
            }
            if (temp in -400..1200) {
                previewBatteryTempTenthsC = temp
            }
            renderPreview(ServiceBridge.currentConfig())
        }
    }

    private val clockTicker = object : Runnable {
        override fun run() {
            updatePreviewClockAndSchedule(ServiceBridge.currentConfig())
            clockHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        buildPaletteSwatches()
        wireControlListeners()

        textFooterVersion.text = getString(R.string.footer_version, BuildConfig.VERSION_NAME)
        aodAccentPreview.setAutoTickEnabled(false)

        // Start preview in whichever day/night period matches the user's current local clock
        val initialCfg = ServiceBridge.currentConfig()
        previewNightMode = AodScheduleEngine.isNightPeriod(initialCfg, AodScheduleEngine.currentMinuteOfDay())
        togglePreviewPeriod.check(if (previewNightMode) R.id.btnPreviewNight else R.id.btnPreviewDay)

        observeStateFlows()
    }

    override fun onStart() {
        super.onStart()
        ServiceBridge.refreshScopeStatus()
        runCatching {
            val sticky = registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (sticky != null) {
                batteryReceiver.onReceive(this, sticky)
            }
        }
        clockHandler.removeCallbacks(clockTicker)
        clockHandler.post(clockTicker)
    }

    override fun onStop() {
        clockHandler.removeCallbacks(clockTicker)
        runCatching { unregisterReceiver(batteryReceiver) }
        super.onStop()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun bindViews() {
        mainContentContainer = findViewById(R.id.mainContentContainer)
        statusIndicatorDot = findViewById(R.id.statusIndicatorDot)
        textStatusTitle = findViewById(R.id.textStatusTitle)
        textStatusDetail = findViewById(R.id.textStatusDetail)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)

        textPreviewBadge = findViewById(R.id.textPreviewBadge)
        oledPreviewCanvas = findViewById(R.id.oledPreviewCanvas)
        previewClockGroup = findViewById(R.id.previewClockGroup)
        textPreviewClock = findViewById(R.id.textPreviewClock)
        textPreviewDate = findViewById(R.id.textPreviewDate)
        previewNotifDot1 = findViewById(R.id.previewNotifDot1)
        previewNotifDot2 = findViewById(R.id.previewNotifDot2)
        previewNotifDot3 = findViewById(R.id.previewNotifDot3)
        aodAccentPreview = findViewById(R.id.aodAccentPreview)
        textPreviewPausedOverlay = findViewById(R.id.textPreviewPausedOverlay)
        togglePreviewPeriod = findViewById(R.id.togglePreviewPeriod)
        btnPreviewDay = findViewById(R.id.btnPreviewDay)
        btnPreviewNight = findViewById(R.id.btnPreviewNight)
        btnPreviewCharging = findViewById(R.id.btnPreviewCharging)
        btnStepBurnIn = findViewById(R.id.btnStepBurnIn)
        textPreviewShiftOffset = findViewById(R.id.textPreviewShiftOffset)

        switchWidgetEnabled = findViewById(R.id.switchWidgetEnabled)
        paletteSwatchContainer = findViewById(R.id.paletteSwatchContainer)
        editSignature = findViewById(R.id.editSignature)
        switchBatteryTemp = findViewById(R.id.switchBatteryTemp)
        switchWeekday = findViewById(R.id.switchWeekday)
        switchChargingBar = findViewById(R.id.switchChargingBar)
        switchPreserveNotifTint = findViewById(R.id.switchPreserveNotifTint)
        switchBurnInProtection = findViewById(R.id.switchBurnInProtection)
        textVerticalBiasValue = findViewById(R.id.textVerticalBiasValue)
        sliderVerticalBias = findViewById(R.id.sliderVerticalBias)

        switchBrightnessOverride = findViewById(R.id.switchBrightnessOverride)
        textDayBrightnessValue = findViewById(R.id.textDayBrightnessValue)
        sliderDayBrightness = findViewById(R.id.sliderDayBrightness)
        textNightBrightnessValue = findViewById(R.id.textNightBrightnessValue)
        sliderNightBrightness = findViewById(R.id.sliderNightBrightness)
        chipNightStart = findViewById(R.id.chipNightStart)
        chipNightEnd = findViewById(R.id.chipNightEnd)
        textNightStartTime = findViewById(R.id.textNightStartTime)
        textNightEndTime = findViewById(R.id.textNightEndTime)
        textScheduleSummary = findViewById(R.id.textScheduleSummary)
        switchAutoPauseNight = findViewById(R.id.switchAutoPauseNight)

        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)
        btnViewLogs = findViewById(R.id.btnViewLogs)
        btnResetDefaults = findViewById(R.id.btnResetDefaults)
        textFooterVersion = findViewById(R.id.textFooterVersion)
    }

    private fun applyEdgeToEdgeInsets() {
        val baseTop = mainContentContainer.paddingTop
        val baseBottom = mainContentContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(mainContentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                top = baseTop + bars.top,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun buildPaletteSwatches() {
        paletteSwatchContainer.removeAllViews()
        paletteViews.clear()

        for (palette in AodPalette.entries) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.marginEnd = dp(8)
                layoutParams = lp
                setPadding(dp(11), dp(8), dp(13), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    updateConfig { it.copy(paletteKey = palette.key) }
                }
            }

            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                    marginEnd = dp(7)
                }
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(palette.primaryColor, palette.secondaryColor)
                ).apply {
                    shape = GradientDrawable.OVAL
                }
            }

            val label = TextView(this).apply {
                text = palette.displayName
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            }

            item.addView(dot)
            item.addView(label)
            paletteSwatchContainer.addView(item)
            paletteViews[palette] = item
        }
    }

    private fun updatePaletteSelectionVisuals(active: AodPalette) {
        val cardBg = ContextCompat.getColor(this, R.color.bg_card_elevated)
        val idleStroke = ContextCompat.getColor(this, R.color.stroke_subtle)

        for ((palette, container) in paletteViews) {
            val selected = palette == active
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(if (selected) applyAlpha(palette.primaryColor, 34) else cardBg)
                setStroke(
                    if (selected) dp(1.5f) else dp(1),
                    if (selected) palette.primaryColor else idleStroke
                )
            }
            container.background = bg
            val label = container.getChildAt(1) as? TextView
            label?.setTextColor(
                if (selected) palette.primaryColor
                else ContextCompat.getColor(this, R.color.text_secondary)
            )
            label?.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun wireControlListeners() {
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemUiScope(
                onApproved = {
                    Toast.makeText(this, R.string.toast_scope_requested, Toast.LENGTH_SHORT).show()
                },
                onFailed = { err ->
                    Toast.makeText(this, getString(R.string.toast_scope_failed, err), Toast.LENGTH_LONG).show()
                }
            )
        }

        switchMasterEnabled.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(moduleEnabled = checked) }
        }

        // Preview toolbar
        togglePreviewPeriod.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            previewNightMode = checkedId == R.id.btnPreviewNight
            renderPreview(ServiceBridge.currentConfig())
        }

        btnPreviewCharging.addOnCheckedChangeListener { _, isChecked ->
            previewSimulatedCharging = isChecked
            renderPreview(ServiceBridge.currentConfig())
        }

        btnStepBurnIn.setOnClickListener {
            previewShiftStepCount += 1L
            renderPreview(ServiceBridge.currentConfig())
        }

        // Widget & Aesthetic switches
        switchWidgetEnabled.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(widgetEnabled = checked) }
        }
        switchBatteryTemp.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(showBatteryTemp = checked) }
        }
        switchWeekday.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(showWeekday = checked) }
        }
        switchChargingBar.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(showChargingBar = checked) }
        }
        switchPreserveNotifTint.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(preserveNotificationTint = checked) }
        }
        switchBurnInProtection.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(burnInProtectionEnabled = checked) }
        }

        editSignature.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (isBindingUi) return
                val text = s?.toString().orEmpty()
                updateConfig { it.copy(signatureText = text) }
            }
        })

        sliderVerticalBias.addOnChangeListener { _, value, fromUser ->
            val pct = value.roundToInt()
            textVerticalBiasValue.text = getString(R.string.format_percent, pct)
            if (fromUser && !isBindingUi) {
                updateConfig { it.copy(widgetVerticalBiasPercent = pct) }
            }
        }

        // Schedule & Brightness controls
        switchBrightnessOverride.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(brightnessOverrideEnabled = checked) }
        }

        sliderDayBrightness.addOnChangeListener { _, value, fromUser ->
            val pct = value.roundToInt()
            textDayBrightnessValue.text = getString(R.string.format_percent, pct)
            if (fromUser && !isBindingUi) {
                updateConfig { it.copy(dayBrightnessPercent = pct) }
            }
        }

        sliderNightBrightness.addOnChangeListener { _, value, fromUser ->
            val pct = value.roundToInt()
            textNightBrightnessValue.text = getString(R.string.format_percent, pct)
            if (fromUser && !isBindingUi) {
                updateConfig { it.copy(nightBrightnessPercent = pct) }
            }
        }

        chipNightStart.setOnClickListener {
            val cfg = ServiceBridge.currentConfig()
            showTimePicker(cfg.nightStartMinute) { chosenMinute ->
                updateConfig { it.copy(nightStartMinute = chosenMinute) }
            }
        }

        chipNightEnd.setOnClickListener {
            val cfg = ServiceBridge.currentConfig()
            showTimePicker(cfg.nightEndMinute) { chosenMinute ->
                updateConfig { it.copy(nightEndMinute = chosenMinute) }
            }
        }

        switchAutoPauseNight.setOnCheckedChangeListener { _, checked ->
            if (!isBindingUi) updateConfig { it.copy(autoPauseNightAod = checked) }
        }

        // Tools
        btnRestartSystemUi.setOnClickListener { confirmRestartSystemUi() }
        btnViewLogs.setOnClickListener { showDiagnosticsDialog() }
        btnResetDefaults.setOnClickListener { confirmResetDefaults() }
    }

    private fun observeStateFlows() {
        uiScope.launch {
            ServiceBridge.status.collectLatest { status ->
                renderServiceStatus(status)
            }
        }
        uiScope.launch {
            ServiceBridge.config.collectLatest { cfg ->
                bindConfigToControls(cfg)
                renderPreview(cfg)
            }
        }
    }

    private fun updateConfig(transform: (AodConfig) -> AodConfig) {
        val next = transform(ServiceBridge.currentConfig()).sanitized()
        ServiceBridge.saveConfig(next)
    }

    private fun renderServiceStatus(status: ServiceBridge.ServiceStatus) {
        val dotColor: Int
        when {
            status.bound && status.hasSystemUiScope -> {
                dotColor = ContextCompat.getColor(this, R.color.status_active_fg)
                textStatusTitle.text = getString(R.string.status_active_scoped)
                textStatusDetail.text = getString(
                    R.string.status_detail_framework,
                    status.frameworkName,
                    status.frameworkVersion,
                    status.apiVersion
                )
                btnRequestScope.visibility = View.GONE
            }
            status.bound -> {
                dotColor = ContextCompat.getColor(this, R.color.status_warn_fg)
                textStatusTitle.text = getString(R.string.status_active_unscoped)
                textStatusDetail.text = getString(
                    R.string.status_detail_unscoped,
                    status.frameworkName,
                    status.frameworkVersion
                )
                btnRequestScope.visibility = View.VISIBLE
            }
            else -> {
                dotColor = ContextCompat.getColor(this, R.color.status_inactive_fg)
                textStatusTitle.text = getString(R.string.status_inactive)
                textStatusDetail.text = getString(R.string.status_detail_inactive)
                btnRequestScope.visibility = View.GONE
            }
        }

        statusIndicatorDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
    }

    private fun bindConfigToControls(cfg: AodConfig) {
        isBindingUi = true
        try {
            if (switchMasterEnabled.isChecked != cfg.moduleEnabled) {
                switchMasterEnabled.isChecked = cfg.moduleEnabled
            }
            if (switchWidgetEnabled.isChecked != cfg.widgetEnabled) {
                switchWidgetEnabled.isChecked = cfg.widgetEnabled
            }
            if (switchBatteryTemp.isChecked != cfg.showBatteryTemp) {
                switchBatteryTemp.isChecked = cfg.showBatteryTemp
            }
            if (switchWeekday.isChecked != cfg.showWeekday) {
                switchWeekday.isChecked = cfg.showWeekday
            }
            if (switchChargingBar.isChecked != cfg.showChargingBar) {
                switchChargingBar.isChecked = cfg.showChargingBar
            }
            if (switchPreserveNotifTint.isChecked != cfg.preserveNotificationTint) {
                switchPreserveNotifTint.isChecked = cfg.preserveNotificationTint
            }
            if (switchBurnInProtection.isChecked != cfg.burnInProtectionEnabled) {
                switchBurnInProtection.isChecked = cfg.burnInProtectionEnabled
            }
            if (switchBrightnessOverride.isChecked != cfg.brightnessOverrideEnabled) {
                switchBrightnessOverride.isChecked = cfg.brightnessOverrideEnabled
            }
            if (switchAutoPauseNight.isChecked != cfg.autoPauseNightAod) {
                switchAutoPauseNight.isChecked = cfg.autoPauseNightAod
            }

            if (editSignature.text?.toString() != cfg.signatureText && !editSignature.hasFocus()) {
                editSignature.setText(cfg.signatureText)
            }

            sliderVerticalBias.value = cfg.widgetVerticalBiasPercent.toFloat()
            textVerticalBiasValue.text = getString(R.string.format_percent, cfg.widgetVerticalBiasPercent)

            sliderDayBrightness.value = cfg.dayBrightnessPercent.toFloat()
            textDayBrightnessValue.text = getString(R.string.format_percent, cfg.dayBrightnessPercent)

            sliderNightBrightness.value = cfg.nightBrightnessPercent.toFloat()
            textNightBrightnessValue.text = getString(R.string.format_percent, cfg.nightBrightnessPercent)

            textNightStartTime.text = AodScheduleEngine.formatMinuteOfDay(cfg.nightStartMinute)
            textNightEndTime.text = AodScheduleEngine.formatMinuteOfDay(cfg.nightEndMinute)

            updatePaletteSelectionVisuals(cfg.palette)
            updatePreviewClockAndSchedule(cfg)

            // Dim dependent sliders slightly when brightness override is off
            val brightAlpha = if (cfg.brightnessOverrideEnabled && cfg.moduleEnabled) 1f else 0.45f
            sliderDayBrightness.isEnabled = cfg.brightnessOverrideEnabled && cfg.moduleEnabled
            sliderNightBrightness.isEnabled = cfg.brightnessOverrideEnabled && cfg.moduleEnabled
            sliderDayBrightness.alpha = brightAlpha
            sliderNightBrightness.alpha = brightAlpha
        } finally {
            isBindingUi = false
        }
    }

    private fun updatePreviewClockAndSchedule(cfg: AodConfig) {
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val weekday = TelemetryFormatter.formatWeekdayChinese(cal.get(Calendar.DAY_OF_WEEK))

        textPreviewClock.text = String.format(Locale.US, "%02d:%02d", hour, minute)
        textPreviewDate.text = "${month}月${day}日 · $weekday"

        val startStr = AodScheduleEngine.formatMinuteOfDay(cfg.nightStartMinute)
        val endStr = AodScheduleEngine.formatMinuteOfDay(cfg.nightEndMinute)
        val currentPeriod = if (AodScheduleEngine.isNightPeriod(cfg, hour * 60 + minute)) {
            getString(R.string.period_night)
        } else {
            getString(R.string.period_day)
        }

        textScheduleSummary.text = when {
            cfg.nightStartMinute == cfg.nightEndMinute -> getString(R.string.schedule_summary_empty)
            cfg.nightStartMinute > cfg.nightEndMinute -> getString(
                R.string.schedule_summary_cross_midnight,
                startStr,
                endStr,
                currentPeriod
            )
            else -> getString(
                R.string.schedule_summary_same_day,
                startStr,
                endStr,
                currentPeriod
            )
        }
    }

    private fun renderPreview(cfg: AodConfig) {
        val simulatedPaused = previewNightMode && cfg.moduleEnabled && cfg.autoPauseNightAod
        val effectivePercent = when {
            !cfg.moduleEnabled || !cfg.brightnessOverrideEnabled -> 55
            previewNightMode -> cfg.nightBrightnessPercent
            else -> cfg.dayBrightnessPercent
        }
        val dimFactor = AodScheduleEngine.percentToPreviewDimFactor(effectivePercent)

        // Update status pill in preview header
        textPreviewBadge.text = when {
            simulatedPaused -> getString(R.string.preview_badge_paused)
            previewNightMode -> getString(R.string.preview_badge_night, effectivePercent)
            else -> getString(R.string.preview_badge_day, effectivePercent)
        }
        val badgeAccent = when {
            simulatedPaused -> ContextCompat.getColor(this, R.color.status_warn_fg)
            previewNightMode -> ContextCompat.getColor(this, R.color.accent_violet)
            else -> cfg.palette.primaryColor
        }
        textPreviewBadge.setTextColor(badgeAccent)

        // Apply tint to simulated notification icon dots (colorful vs monochrome)
        val preserveColor = cfg.moduleEnabled && cfg.preserveNotificationTint
        val dotColors = if (preserveColor) {
            intArrayOf(0xFF34D399.toInt(), 0xFF38BDF8.toInt(), 0xFFF472B6.toInt())
        } else {
            intArrayOf(0xFFCBD5E1.toInt(), 0xFFCBD5E1.toInt(), 0xFFCBD5E1.toInt())
        }
        listOf(previewNotifDot1, previewNotifDot2, previewNotifDot3).forEachIndexed { idx, dot ->
            dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColors[idx])
            }
        }

        if (simulatedPaused) {
            previewClockGroup.visibility = View.INVISIBLE
            aodAccentPreview.visibility = View.GONE
            textPreviewPausedOverlay.visibility = View.VISIBLE
        } else {
            textPreviewPausedOverlay.visibility = View.GONE
            previewClockGroup.visibility = View.VISIBLE
            previewClockGroup.alpha = dimFactor

            val showWidget = cfg.moduleEnabled && cfg.widgetEnabled
            aodAccentPreview.visibility = if (showWidget) View.VISIBLE else View.GONE

            // Smoothly map vertical bias [15..92] into preview OLED viewport below clock
            val biasFraction = (cfg.widgetVerticalBiasPercent - AodConfig.MIN_VERTICAL_BIAS).toFloat() /
                (AodConfig.MAX_VERTICAL_BIAS - AodConfig.MIN_VERTICAL_BIAS).toFloat()
            val topMarginPx = dp(138f + biasFraction * 66f)
            val lp = aodAccentPreview.layoutParams as? FrameLayout.LayoutParams
            if (lp != null && lp.topMargin != topMarginPx) {
                lp.topMargin = topMarginPx
                aodAccentPreview.layoutParams = lp
            }

            val simulatedTs = previewBaseTimestampMs + previewShiftStepCount * OledBurnInShift.SHIFT_INTERVAL_MS
            aodAccentPreview.updateConfig(cfg)
            aodAccentPreview.updateTelemetry(
                batteryPercent = previewBatteryPercent,
                tempTenthsCelsius = previewBatteryTempTenthsC,
                isCharging = previewSimulatedCharging
            )
            aodAccentPreview.setSimulatedDimFactor(dimFactor)
            aodAccentPreview.setOverrideTimestampMs(simulatedTs)
        }

        // Update burn-in shift readout
        if (cfg.burnInProtectionEnabled) {
            val offset = aodAccentPreview.getCurrentShiftOffset()
            textPreviewShiftOffset.text = getString(
                R.string.preview_shift_label,
                OledBurnInShift.formatOffsetLabel(offset)
            )
        } else {
            textPreviewShiftOffset.text = getString(R.string.preview_shift_disabled)
        }

        // Keep button accent synchronized with active palette
        btnPreviewCharging.strokeColor = ColorStateList.valueOf(
            if (previewSimulatedCharging) cfg.palette.primaryColor
            else ContextCompat.getColor(this, R.color.stroke_subtle)
        )
    }

    private fun showTimePicker(initialMinuteOfDay: Int, onSelected: (Int) -> Unit) {
        val normalized = AodConfig.normalizeMinuteOfDay(initialMinuteOfDay)
        val initHour = normalized / 60
        val initMinute = normalized % 60
        TimePickerDialog(
            this,
            { _, hourOfDay, minute ->
                onSelected(hourOfDay * 60 + minute)
            },
            initHour,
            initMinute,
            true
        ).show()
    }

    private fun confirmRestartSystemUi() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_restart_title)
            .setMessage(R.string.dialog_restart_message)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                uiScope.launch {
                    val result = RootBridge.restartSystemUi()
                    val msgRes = if (result.success) {
                        R.string.toast_systemui_restarted
                    } else {
                        R.string.toast_root_required
                    }
                    Toast.makeText(this@MainActivity, msgRes, Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun confirmResetDefaults() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_reset_title)
            .setMessage(R.string.dialog_reset_message)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                editSignature.clearFocus()
                previewShiftStepCount = 0L
                ServiceBridge.resetToDefaults()
                Toast.makeText(this, R.string.toast_reset_done, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showDiagnosticsDialog() {
        uiScope.launch {
            val report = RootBridge.collectDiagnostics(maxLines = 80)
            val scrollView = ScrollView(this@MainActivity).apply {
                setPadding(dp(20), dp(12), dp(20), dp(8))
            }
            val textView = TextView(this@MainActivity).apply {
                text = report
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                setTextIsSelectable(true)
            }
            scrollView.addView(textView)

            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle(R.string.dialog_logs_title)
                .setView(scrollView)
                .setPositiveButton(R.string.dialog_close, null)
                .show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun applyAlpha(argb: Int, alpha: Int): Int {
        return (argb and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
    }
}
