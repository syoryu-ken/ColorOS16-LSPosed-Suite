package io.github.pulsebar.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import io.github.pulsebar.BuildConfig
import io.github.pulsebar.R
import io.github.pulsebar.model.BarAlignment
import io.github.pulsebar.model.BatteryPreset
import io.github.pulsebar.model.ClockFormatter
import io.github.pulsebar.model.DeclutterCategory
import io.github.pulsebar.model.PrefKeys
import io.github.pulsebar.model.PulseBarConfig
import io.github.pulsebar.view.BatteryBarView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    private lateinit var rootView: View
    private lateinit var appBarLayout: AppBarLayout
    private lateinit var scrollView: View

    // Preview views
    private lateinit var previewStatusBarBezel: FrameLayout
    private lateinit var previewBatteryBar: BatteryBarView
    private lateinit var tvPreviewClock: TextView
    private lateinit var ivPrevAlarm: ImageView
    private lateinit var ivPrevVpn: ImageView
    private lateinit var ivPrevNfc: ImageView
    private lateinit var ivPrevBluetooth: ImageView
    private lateinit var tvPrevVolte: TextView
    private lateinit var ivPrevHotspot: ImageView
    private lateinit var ivPrevZen: ImageView
    private lateinit var ivPrevWifi: ImageView
    private lateinit var ivPrevSignal: ImageView
    private lateinit var ivPrevBolt: ImageView
    private lateinit var tvPrevBatteryPct: TextView
    private lateinit var sliderPreviewBattery: Slider
    private lateinit var tvPreviewBatteryValue: TextView
    private lateinit var chipPreviewCharging: Chip
    private lateinit var chipPreviewBackdrop: Chip

    // Status & Master controls
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvVersionLabel: TextView
    private lateinit var tvScopeStatus: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton
    private lateinit var swMasterEnable: MaterialSwitch

    // Battery Bar controls
    private lateinit var swBatteryBarEnable: MaterialSwitch
    private lateinit var llBatteryBarControls: LinearLayout
    private lateinit var llPresetContainer: LinearLayout
    private lateinit var tvHeightValue: TextView
    private lateinit var sliderBarHeight: Slider
    private lateinit var tvOpacityValue: TextView
    private lateinit var sliderBarOpacity: Slider
    private lateinit var toggleBarAlignment: MaterialButtonToggleGroup
    private lateinit var swRoundedCap: MaterialSwitch
    private lateinit var swChargingShimmer: MaterialSwitch
    private lateinit var swHideWhenFull: MaterialSwitch
    private lateinit var swHideInFullscreen: MaterialSwitch

    // Clock controls
    private lateinit var swClockEnable: MaterialSwitch
    private lateinit var llClockControls: LinearLayout
    private lateinit var swClockSeconds: MaterialSwitch
    private lateinit var swClockWeekday: MaterialSwitch
    private lateinit var swClockDate: MaterialSwitch
    private lateinit var swClockBold: MaterialSwitch
    private lateinit var swClockTabular: MaterialSwitch
    private lateinit var tvClockScaleValue: TextView
    private lateinit var sliderClockScale: Slider
    private lateinit var etClockPrefix: TextInputEditText

    // Declutter & System controls
    private lateinit var llDeclutterList: LinearLayout
    private lateinit var swHideLauncher: MaterialSwitch
    private lateinit var btnViewLogs: MaterialButton
    private lateinit var btnResetDefaults: MaterialButton

    private val presetCards = LinkedHashMap<BatteryPreset, MaterialCardView>()
    private val declutterSwitches = LinkedHashMap<DeclutterCategory, MaterialSwitch>()

    private var config: PulseBarConfig = PulseBarConfig.DEFAULT
    private var isBindingUi = false
    private var previewBatteryPercent = 78
    private var previewCharging = false
    private var previewDarkBackdrop = true
    private var basePreviewClockSizePx = 0f
    private var basePreviewClockTypeface: Typeface? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val previewClockTicker = object : Runnable {
        override fun run() {
            updatePreviewClock()
            val delay = ClockFormatter.millisUntilNextSecond(System.currentTimeMillis())
            mainHandler.postDelayed(this, delay)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupEdgeToEdgeInsets()
        buildPresetCards()
        buildDeclutterRows()
        setupListeners()

        tvVersionLabel.text = "v${BuildConfig.VERSION_NAME} · API 102"
        basePreviewClockSizePx = tvPreviewClock.textSize
        basePreviewClockTypeface = tvPreviewClock.typeface

        config = ServiceBridge.loadConfig()
        bindConfigToUi()
        syncHideLauncherSwitch()
        updatePreviewBackdrop()
        updatePreviewAll()
    }

    override fun onStart() {
        super.onStart()
        ServiceBridge.addListener(this)
        ServiceBridge.refreshConnectionState()
        startPreviewClockTicker()
    }

    override fun onStop() {
        stopPreviewClockTicker()
        ServiceBridge.removeListener(this)
        super.onStop()
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        updateConnectionCard(state)
        if (state.bound) {
            config = ServiceBridge.loadConfig()
            bindConfigToUi()
            updatePreviewAll()
        }
    }

    private fun bindViews() {
        rootView = findViewById(R.id.rootCoordinator)
        appBarLayout = findViewById(R.id.appBarLayout)
        scrollView = findViewById(R.id.scrollView)

        previewStatusBarBezel = findViewById(R.id.previewStatusBarBezel)
        previewBatteryBar = findViewById(R.id.previewBatteryBar)
        tvPreviewClock = findViewById(R.id.tvPreviewClock)
        ivPrevAlarm = findViewById(R.id.ivPrevAlarm)
        ivPrevVpn = findViewById(R.id.ivPrevVpn)
        ivPrevNfc = findViewById(R.id.ivPrevNfc)
        ivPrevBluetooth = findViewById(R.id.ivPrevBluetooth)
        tvPrevVolte = findViewById(R.id.tvPrevVolte)
        ivPrevHotspot = findViewById(R.id.ivPrevHotspot)
        ivPrevZen = findViewById(R.id.ivPrevZen)
        ivPrevWifi = findViewById(R.id.ivPrevWifi)
        ivPrevSignal = findViewById(R.id.ivPrevSignal)
        ivPrevBolt = findViewById(R.id.ivPrevBolt)
        tvPrevBatteryPct = findViewById(R.id.tvPrevBatteryPct)
        sliderPreviewBattery = findViewById(R.id.sliderPreviewBattery)
        tvPreviewBatteryValue = findViewById(R.id.tvPreviewBatteryValue)
        chipPreviewCharging = findViewById(R.id.chipPreviewCharging)
        chipPreviewBackdrop = findViewById(R.id.chipPreviewBackdrop)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvVersionLabel = findViewById(R.id.tvVersionLabel)
        tvScopeStatus = findViewById(R.id.tvScopeStatus)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)
        swMasterEnable = findViewById(R.id.swMasterEnable)

        swBatteryBarEnable = findViewById(R.id.swBatteryBarEnable)
        llBatteryBarControls = findViewById(R.id.llBatteryBarControls)
        llPresetContainer = findViewById(R.id.llPresetContainer)
        tvHeightValue = findViewById(R.id.tvHeightValue)
        sliderBarHeight = findViewById(R.id.sliderBarHeight)
        tvOpacityValue = findViewById(R.id.tvOpacityValue)
        sliderBarOpacity = findViewById(R.id.sliderBarOpacity)
        toggleBarAlignment = findViewById(R.id.toggleBarAlignment)
        swRoundedCap = findViewById(R.id.swRoundedCap)
        swChargingShimmer = findViewById(R.id.swChargingShimmer)
        swHideWhenFull = findViewById(R.id.swHideWhenFull)
        swHideInFullscreen = findViewById(R.id.swHideInFullscreen)

        swClockEnable = findViewById(R.id.swClockEnable)
        llClockControls = findViewById(R.id.llClockControls)
        swClockSeconds = findViewById(R.id.swClockSeconds)
        swClockWeekday = findViewById(R.id.swClockWeekday)
        swClockDate = findViewById(R.id.swClockDate)
        swClockBold = findViewById(R.id.swClockBold)
        swClockTabular = findViewById(R.id.swClockTabular)
        tvClockScaleValue = findViewById(R.id.tvClockScaleValue)
        sliderClockScale = findViewById(R.id.sliderClockScale)
        etClockPrefix = findViewById(R.id.etClockPrefix)

        llDeclutterList = findViewById(R.id.llDeclutterList)
        swHideLauncher = findViewById(R.id.swHideLauncher)
        btnViewLogs = findViewById(R.id.btnViewLogs)
        btnResetDefaults = findViewById(R.id.btnResetDefaults)
    }

    private fun setupEdgeToEdgeInsets() {
        val initialScrollBottom = scrollView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            appBarLayout.updatePadding(top = sysBars.top)
            scrollView.updatePadding(bottom = initialScrollBottom + sysBars.bottom)
            insets
        }
    }

    private fun buildPresetCards() {
        llPresetContainer.removeAllViews()
        presetCards.clear()
        val inflater = LayoutInflater.from(this)
        val radiusPx = dpToPx(99f)

        for (preset in BatteryPreset.entries) {
            val itemView = inflater.inflate(R.layout.item_preset_chip, llPresetContainer, false)
            val card = itemView.findViewById<MaterialCardView>(R.id.cardPreset)
            val swatch = itemView.findViewById<View>(R.id.viewGradientSwatch)
            val label = itemView.findViewById<TextView>(R.id.tvPresetName)

            val grad = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, preset.previewColors).apply {
                cornerRadius = radiusPx
            }
            swatch.background = grad
            label.text = preset.displayName

            card.setOnClickListener {
                if (config.batteryBarPreset != preset) {
                    applyConfigChange(
                        config.copy(batteryBarPreset = preset),
                        PrefKeys.BATTERY_BAR_PRESET
                    )
                    updatePresetSelection()
                }
            }

            presetCards[preset] = card
            llPresetContainer.addView(itemView)
        }
    }

    private fun buildDeclutterRows() {
        llDeclutterList.removeAllViews()
        declutterSwitches.clear()
        val inflater = LayoutInflater.from(this)

        for (category in DeclutterCategory.entries) {
            val row = inflater.inflate(R.layout.item_declutter_row, llDeclutterList, false)
            val ivIcon = row.findViewById<ImageView>(R.id.ivRowIcon)
            val tvTitle = row.findViewById<TextView>(R.id.tvRowTitle)
            val tvSub = row.findViewById<TextView>(R.id.tvRowSub)
            val sw = row.findViewById<MaterialSwitch>(R.id.swRowToggle)

            ivIcon.setImageResource(iconResForCategory(category))
            tvTitle.text = category.title
            tvSub.text = "Slot: ${category.slotHint}"

            sw.setOnCheckedChangeListener { _, checked ->
                if (isBindingUi) return@setOnCheckedChangeListener
                val updated = when (category) {
                    DeclutterCategory.ALARM -> config.copy(hideAlarm = checked)
                    DeclutterCategory.VPN -> config.copy(hideVpn = checked)
                    DeclutterCategory.NFC -> config.copy(hideNfc = checked)
                    DeclutterCategory.BLUETOOTH -> config.copy(hideBluetooth = checked)
                    DeclutterCategory.VOLTE -> config.copy(hideVolte = checked)
                    DeclutterCategory.HOTSPOT -> config.copy(hideHotspot = checked)
                    DeclutterCategory.ZEN -> config.copy(hideZen = checked)
                }
                applyConfigChange(updated, category.prefKey)
            }

            declutterSwitches[category] = sw
            llDeclutterList.addView(row)
        }
    }

    private fun iconResForCategory(category: DeclutterCategory): Int = when (category) {
        DeclutterCategory.ALARM -> R.drawable.ic_stat_alarm
        DeclutterCategory.VPN -> R.drawable.ic_stat_vpn
        DeclutterCategory.NFC -> R.drawable.ic_stat_nfc
        DeclutterCategory.BLUETOOTH -> R.drawable.ic_stat_bluetooth
        DeclutterCategory.VOLTE -> R.drawable.ic_stat_signal
        DeclutterCategory.HOTSPOT -> R.drawable.ic_stat_hotspot
        DeclutterCategory.ZEN -> R.drawable.ic_stat_zen
    }

    private fun setupListeners() {
        // Preview interactive controls
        sliderPreviewBattery.addOnChangeListener { _, value, _ ->
            previewBatteryPercent = value.toInt().coerceIn(0, 100)
            tvPreviewBatteryValue.text = "${previewBatteryPercent}%"
            tvPrevBatteryPct.text = "${previewBatteryPercent}%"
            previewBatteryBar.setPreviewBatteryState(previewBatteryPercent, previewCharging, animate = false)
        }

        chipPreviewCharging.setOnCheckedChangeListener { _, checked ->
            previewCharging = checked
            ivPrevBolt.visibility = if (checked) View.VISIBLE else View.GONE
            previewBatteryBar.setPreviewBatteryState(previewBatteryPercent, previewCharging, animate = false)
        }

        chipPreviewBackdrop.setOnClickListener {
            previewDarkBackdrop = !previewDarkBackdrop
            updatePreviewBackdrop()
        }

        // Status actions
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemUiScope(
                onApproved = {
                    showSnack("SystemUI 作用域已授权，重启 SystemUI 后即刻生效")
                },
                onFailed = { msg ->
                    showSnack("申请作用域失败：$msg")
                }
            )
        }

        btnRestartSystemUi.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("重启 SystemUI")
                .setMessage("将执行 su -c \"killall com.android.systemui\"，屏幕会短暂闪烁并回到锁屏，是否继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("立即重启") { _, _ ->
                    lifecycleScope.launch {
                        val res = withContext(Dispatchers.IO) { RootBridge.restartSystemUi() }
                        showSnack(res.output)
                    }
                }
                .show()
        }

        swMasterEnable.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(moduleEnabled = checked), PrefKeys.MODULE_ENABLED)
            updateSectionEnabledStates()
        }

        // Battery Bar controls
        swBatteryBarEnable.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(batteryBarEnabled = checked), PrefKeys.BATTERY_BAR_ENABLED)
            updateSectionEnabledStates()
        }

        sliderBarHeight.addOnChangeListener { _, value, fromUser ->
            val dp = PulseBarConfig.clampHeightDp(value)
            tvHeightValue.text = String.format(Locale.US, "%.1f dp", dp)
            if (fromUser && !isBindingUi) {
                applyConfigChange(config.copy(batteryBarHeightDp = dp), PrefKeys.BATTERY_BAR_HEIGHT_DP)
            }
        }

        sliderBarOpacity.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt().coerceIn(PulseBarConfig.MIN_OPACITY, PulseBarConfig.MAX_OPACITY)
            tvOpacityValue.text = "${pct}%"
            if (fromUser && !isBindingUi) {
                applyConfigChange(config.copy(batteryBarOpacity = pct), PrefKeys.BATTERY_BAR_OPACITY)
            }
        }

        toggleBarAlignment.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || isBindingUi) return@addOnButtonCheckedListener
            val align = when (checkedId) {
                R.id.btnAlignCenter -> BarAlignment.CENTER
                R.id.btnAlignRight -> BarAlignment.RIGHT
                else -> BarAlignment.LEFT
            }
            applyConfigChange(config.copy(batteryBarAlignment = align), PrefKeys.BATTERY_BAR_ALIGNMENT)
        }

        swRoundedCap.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(batteryBarRoundedCap = checked), PrefKeys.BATTERY_BAR_ROUNDED_CAP)
        }

        swChargingShimmer.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(
                config.copy(batteryBarChargingShimmer = checked),
                PrefKeys.BATTERY_BAR_CHARGING_SHIMMER
            )
        }

        swHideWhenFull.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(batteryBarHideWhenFull = checked), PrefKeys.BATTERY_BAR_HIDE_WHEN_FULL)
        }

        swHideInFullscreen.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(
                config.copy(batteryBarHideInFullscreen = checked),
                PrefKeys.BATTERY_BAR_HIDE_IN_FULLSCREEN
            )
        }

        // Clock controls
        swClockEnable.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(clockEnabled = checked), PrefKeys.CLOCK_ENABLED)
            updateSectionEnabledStates()
        }

        swClockSeconds.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(clockShowSeconds = checked), PrefKeys.CLOCK_SHOW_SECONDS)
        }

        swClockWeekday.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(clockShowWeekday = checked), PrefKeys.CLOCK_SHOW_WEEKDAY)
        }

        swClockDate.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(clockShowDate = checked), PrefKeys.CLOCK_SHOW_DATE)
        }

        swClockBold.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(clockBold = checked), PrefKeys.CLOCK_BOLD)
        }

        swClockTabular.setOnCheckedChangeListener { _, checked ->
            if (isBindingUi) return@setOnCheckedChangeListener
            applyConfigChange(config.copy(clockTabularNums = checked), PrefKeys.CLOCK_TABULAR_NUMS)
        }

        sliderClockScale.addOnChangeListener { _, value, fromUser ->
            val pct = value.toInt().coerceIn(PulseBarConfig.MIN_FONT_SCALE, PulseBarConfig.MAX_FONT_SCALE)
            tvClockScaleValue.text = "${pct}%"
            if (fromUser && !isBindingUi) {
                applyConfigChange(config.copy(clockFontScalePercent = pct), PrefKeys.CLOCK_FONT_SCALE)
            }
        }

        etClockPrefix.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (isBindingUi) return
                val sanitized = PulseBarConfig.sanitizePrefix(s?.toString())
                if (sanitized != config.clockPrefix) {
                    applyConfigChange(config.copy(clockPrefix = sanitized), PrefKeys.CLOCK_PREFIX)
                }
            }
        })

        findViewById<Chip>(R.id.chipPrefixClear).setOnClickListener { setPrefixFromChip("") }
        findViewById<Chip>(R.id.chipPrefixBolt).setOnClickListener { setPrefixFromChip("⚡") }
        findViewById<Chip>(R.id.chipPrefixSpark).setOnClickListener { setPrefixFromChip("✦") }
        findViewById<Chip>(R.id.chipPrefixInfinity).setOnClickListener { setPrefixFromChip("∞") }
        findViewById<Chip>(R.id.chipPrefixOnePlus).setOnClickListener { setPrefixFromChip("1+") }

        // Hide launcher icon toggle
        swHideLauncher.setOnCheckedChangeListener { _, hide ->
            if (isBindingUi) return@setOnCheckedChangeListener
            setLauncherIconHidden(hide)
        }

        // Log viewer & reset
        btnViewLogs.setOnClickListener { openDiagnosticsLogDialog() }
        btnResetDefaults.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("恢复默认配置")
                .setMessage("确定将电量条、时钟美化与图标净化全部恢复为默认设置吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复默认") { _, _ ->
                    config = PulseBarConfig.DEFAULT
                    ServiceBridge.saveConfig(config)
                    bindConfigToUi()
                    updatePreviewAll()
                    showSnack("已恢复默认配置并同步")
                }
                .show()
        }
    }

    private fun setPrefixFromChip(prefix: String) {
        etClockPrefix.setText(prefix)
        etClockPrefix.setSelection(prefix.length)
    }

    private fun applyConfigChange(newConfig: PulseBarConfig, changedKey: String) {
        config = newConfig.normalized()
        ServiceBridge.updateSinglePref(config, changedKey)
        updatePreviewAll()
    }

    private fun bindConfigToUi() {
        isBindingUi = true
        try {
            swMasterEnable.isChecked = config.moduleEnabled

            swBatteryBarEnable.isChecked = config.batteryBarEnabled
            sliderBarHeight.value = config.batteryBarHeightDp
            tvHeightValue.text = String.format(Locale.US, "%.1f dp", config.batteryBarHeightDp)
            sliderBarOpacity.value = config.batteryBarOpacity.toFloat()
            tvOpacityValue.text = "${config.batteryBarOpacity}%"

            val alignId = when (config.batteryBarAlignment) {
                BarAlignment.LEFT -> R.id.btnAlignLeft
                BarAlignment.CENTER -> R.id.btnAlignCenter
                BarAlignment.RIGHT -> R.id.btnAlignRight
            }
            toggleBarAlignment.check(alignId)

            swRoundedCap.isChecked = config.batteryBarRoundedCap
            swChargingShimmer.isChecked = config.batteryBarChargingShimmer
            swHideWhenFull.isChecked = config.batteryBarHideWhenFull
            swHideInFullscreen.isChecked = config.batteryBarHideInFullscreen

            swClockEnable.isChecked = config.clockEnabled
            swClockSeconds.isChecked = config.clockShowSeconds
            swClockWeekday.isChecked = config.clockShowWeekday
            swClockDate.isChecked = config.clockShowDate
            swClockBold.isChecked = config.clockBold
            swClockTabular.isChecked = config.clockTabularNums
            sliderClockScale.value = config.clockFontScalePercent.toFloat()
            tvClockScaleValue.text = "${config.clockFontScalePercent}%"
            if (etClockPrefix.text?.toString() != config.clockPrefix) {
                etClockPrefix.setText(config.clockPrefix)
            }

            for ((cat, sw) in declutterSwitches) {
                sw.isChecked = config.isCategoryHidden(cat)
            }

            updatePresetSelection()
            updateSectionEnabledStates()
        } finally {
            isBindingUi = false
        }
    }

    private fun updatePresetSelection() {
        val accent = ContextCompat.getColor(this, R.color.accent_indigo)
        val normalStroke = ContextCompat.getColor(this, R.color.card_stroke)
        val selectedWidth = dpToPx(2.2f).toInt()
        val normalWidth = dpToPx(1.2f).toInt()

        for ((preset, card) in presetCards) {
            val selected = preset == config.batteryBarPreset
            card.strokeColor = if (selected) accent else normalStroke
            card.strokeWidth = if (selected) selectedWidth else normalWidth
        }
    }

    private fun updateSectionEnabledStates() {
        llBatteryBarControls.alpha = if (config.moduleEnabled && config.batteryBarEnabled) 1f else 0.48f
        llClockControls.alpha = if (config.moduleEnabled && config.clockEnabled) 1f else 0.48f
        llDeclutterList.alpha = if (config.moduleEnabled) 1f else 0.48f
    }

    private fun updateConnectionCard(state: ServiceBridge.ConnectionState) {
        if (state.bound) {
            tvStatusBadge.text = getString(
                R.string.status_connected_fmt,
                state.frameworkName.ifBlank { "LSPosed" },
                state.frameworkVersion,
                state.apiVersion
            )
            tvStatusBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_ok_bg))
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))

            if (state.hasSystemUiScope) {
                tvScopeStatus.text = getString(R.string.scope_ok)
                btnRequestScope.visibility = View.GONE
            } else {
                tvScopeStatus.text = getString(R.string.scope_missing)
                btnRequestScope.visibility = View.VISIBLE
            }
        } else {
            tvStatusBadge.text = getString(R.string.status_disconnected)
            tvStatusBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_warn_bg))
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
            tvScopeStatus.text = getString(R.string.scope_disconnected_hint)
            btnRequestScope.visibility = View.GONE
        }
    }

    private fun updatePreviewAll() {
        previewBatteryBar.setSystemBatteryMode(false)
        previewBatteryBar.applyConfig(config)
        previewBatteryBar.setPreviewBatteryState(previewBatteryPercent, previewCharging, animate = false)

        updatePreviewClock()
        updatePreviewDeclutterIcons()
    }

    private fun updatePreviewClock() {
        val is24Hour = DateFormat.is24HourFormat(this)
        val now = Calendar.getInstance()

        if (!config.moduleEnabled || !config.clockEnabled) {
            val defaultCfg = PulseBarConfig(
                clockEnabled = true,
                clockShowSeconds = false,
                clockShowWeekday = false,
                clockShowDate = false,
                clockPrefix = ""
            )
            tvPreviewClock.text = ClockFormatter.format(now, defaultCfg, is24Hour)
            tvPreviewClock.setTextSize(TypedValue.COMPLEX_UNIT_PX, basePreviewClockSizePx)
            tvPreviewClock.typeface = basePreviewClockTypeface
            tvPreviewClock.fontFeatureSettings = null
            return
        }

        tvPreviewClock.text = ClockFormatter.format(now, config, is24Hour)
        val scaledPx = ClockFormatter.scaledTextSizePx(basePreviewClockSizePx, config)
        tvPreviewClock.setTextSize(TypedValue.COMPLEX_UNIT_PX, scaledPx)
        tvPreviewClock.typeface = if (config.clockBold) {
            Typeface.create(basePreviewClockTypeface ?: Typeface.DEFAULT, Typeface.BOLD)
        } else {
            basePreviewClockTypeface
        }
        tvPreviewClock.fontFeatureSettings = if (config.clockTabularNums) "tnum" else null
    }

    private fun updatePreviewDeclutterIcons() {
        val active = config.moduleEnabled
        ivPrevAlarm.visibility = if (active && config.hideAlarm) View.GONE else View.VISIBLE
        ivPrevVpn.visibility = if (active && config.hideVpn) View.GONE else View.VISIBLE
        ivPrevNfc.visibility = if (active && config.hideNfc) View.GONE else View.VISIBLE
        ivPrevBluetooth.visibility = if (active && config.hideBluetooth) View.GONE else View.VISIBLE
        tvPrevVolte.visibility = if (active && config.hideVolte) View.GONE else View.VISIBLE
        ivPrevHotspot.visibility = if (active && config.hideHotspot) View.GONE else View.VISIBLE
        ivPrevZen.visibility = if (active && config.hideZen) View.GONE else View.VISIBLE
    }

    private fun updatePreviewBackdrop() {
        val fgColor = ContextCompat.getColor(
            this,
            if (previewDarkBackdrop) R.color.preview_fg_on_dark else R.color.preview_fg_on_light
        )
        previewStatusBarBezel.setBackgroundResource(
            if (previewDarkBackdrop) R.drawable.bg_preview_bezel_dark else R.drawable.bg_preview_bezel_light
        )
        chipPreviewBackdrop.setText(
            if (previewDarkBackdrop) R.string.preview_dark_bg else R.string.preview_light_bg
        )

        tvPreviewClock.setTextColor(fgColor)
        tvPrevVolte.setTextColor(fgColor)
        tvPrevVolte.backgroundTintList = ColorStateList.valueOf(fgColor)
        tvPrevBatteryPct.setTextColor(fgColor)

        val tint = ColorStateList.valueOf(fgColor)
        for (iv in listOf(
            ivPrevAlarm,
            ivPrevVpn,
            ivPrevNfc,
            ivPrevBluetooth,
            ivPrevHotspot,
            ivPrevZen,
            ivPrevWifi,
            ivPrevSignal
        )) {
            ImageViewCompat.setImageTintList(iv, tint)
        }
    }

    private fun startPreviewClockTicker() {
        mainHandler.removeCallbacks(previewClockTicker)
        mainHandler.post(previewClockTicker)
    }

    private fun stopPreviewClockTicker() {
        mainHandler.removeCallbacks(previewClockTicker)
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(packageName, "$packageName.MainActivityLauncher")

    private fun syncHideLauncherSwitch() {
        isBindingUi = true
        try {
            val state = packageManager.getComponentEnabledSetting(launcherAliasComponent())
            swHideLauncher.isChecked = state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } catch (_: Throwable) {
            swHideLauncher.isChecked = false
        } finally {
            isBindingUi = false
        }
    }

    private fun setLauncherIconHidden(hidden: Boolean) {
        try {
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
            showSnack(
                if (hidden) "已隐藏桌面图标（可从 LSPosed 管理器打开）" else "已恢复桌面图标"
            )
        } catch (t: Throwable) {
            showSnack("切换桌面图标状态失败：${t.message}")
            syncHideLauncherSwitch()
        }
    }

    private fun openDiagnosticsLogDialog() {
        val logTextView = TextView(this).apply {
            text = "正在通过 Root 读取 PulseBar 诊断日志…"
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setTextIsSelectable(true)
            val pad = dpToPx(16f).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val container = ScrollView(this).apply {
            addView(logTextView)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("PulseBar 诊断日志")
            .setView(container)
            .setPositiveButton("关闭", null)
            .setNeutralButton("复制", null)
            .setNegativeButton("刷新", null)
            .show()

        fun loadLogs() {
            logTextView.text = "正在读取 logcat -d -s PulseBar 与缓存日志…"
            lifecycleScope.launch {
                val logs = withContext(Dispatchers.IO) { RootBridge.readPulseBarLogs() }
                logTextView.text = logs
                container.post { container.fullScroll(View.FOCUS_DOWN) }
            }
        }

        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)?.setOnClickListener { loadLogs() }
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("PulseBar Logs", logTextView.text))
            showSnack("日志已复制到剪贴板")
        }

        loadLogs()
    }

    private fun showSnack(message: String) {
        Snackbar.make(rootView, message, Snackbar.LENGTH_SHORT).show()
    }

    private fun dpToPx(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
}
