package io.github.lockzen.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import io.github.lockzen.BuildConfig
import io.github.lockzen.R
import io.github.lockzen.model.BadgeStyle
import io.github.lockzen.model.CardStyle
import io.github.lockzen.model.ClockGradientPreset
import io.github.lockzen.model.LockZenConfig
import io.github.lockzen.model.QuoteCategory
import io.github.lockzen.model.RotationPolicy
import io.github.lockzen.model.ZenQuotes
import io.github.lockzen.view.ClockStyleHelper
import io.github.lockzen.view.ZenQuoteBannerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    private lateinit var rootView: View
    private lateinit var contentContainer: View

    // Preview views
    private lateinit var tvPreviewCarrier: TextView
    private lateinit var tvPreviewClock: TextView
    private lateinit var tvPreviewDate: TextView
    private lateinit var previewBannerHost: FrameLayout
    private lateinit var previewBannerView: ZenQuoteBannerView
    private lateinit var previewShortcutLeft: View
    private lateinit var previewShortcutRight: View
    private lateinit var tvPreviewIndication: TextView
    private lateinit var tvPreviewMeta: TextView
    private lateinit var btnNextQuotePreview: MaterialButton

    // Status views
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var tvStatusBadge: TextView
    private lateinit var switchModuleEnabled: MaterialSwitch
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton

    // Quote section
    private lateinit var switchQuoteEnabled: MaterialSwitch
    private lateinit var chipGroupCategory: ChipGroup
    private lateinit var chipGroupRotation: ChipGroup
    private lateinit var chipGroupStyle: ChipGroup
    private lateinit var chipGroupBadge: ChipGroup
    private lateinit var tvFontSizeVal: TextView
    private lateinit var sliderFontSize: Slider
    private lateinit var tvLetterSpacingVal: TextView
    private lateinit var sliderLetterSpacing: Slider
    private lateinit var tvQuoteOpacityVal: TextView
    private lateinit var sliderQuoteOpacity: Slider
    private lateinit var tvYOffsetVal: TextView
    private lateinit var sliderYOffset: Slider
    private lateinit var btnResetYOffset: MaterialButton
    private lateinit var btnEditCustomQuotes: MaterialButton

    // Clock section
    private lateinit var switchClockGradient: MaterialSwitch
    private lateinit var chipGroupClockPreset: ChipGroup
    private lateinit var tvClockScaleVal: TextView
    private lateinit var sliderClockScale: Slider
    private lateinit var tvClockOpacityVal: TextView
    private lateinit var sliderClockOpacity: Slider

    // Declutter section
    private lateinit var switchHideCarrier: MaterialSwitch
    private lateinit var switchHideIndication: MaterialSwitch
    private lateinit var tvShortcutOpacityVal: TextView
    private lateinit var sliderShortcutOpacity: Slider

    // Module / Diagnostics section
    private lateinit var switchHideIcon: MaterialSwitch
    private lateinit var btnViewLogcat: MaterialButton
    private lateinit var btnResetDefaults: MaterialButton
    private lateinit var tvFooterInfo: TextView

    private var config: LockZenConfig = LockZenConfig()
    private var previewCycleOffset: Int = 0
    private var bindingUi: Boolean = false

    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        setupPresetChipSwatches()
        setupListeners()
        ServiceBridge.addListener(this)
        loadConfigAndRender()
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshConnectionState()
        loadConfigAndRender()
    }

    override fun onDestroy() {
        ServiceBridge.removeListener(this)
        super.onDestroy()
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        updateStatusCard(state)
        if (state.bound) {
            loadConfigAndRender()
        }
    }

    private fun bindViews() {
        rootView = findViewById(R.id.rootCoordinator)
        contentContainer = findViewById(R.id.contentContainer)

        tvPreviewCarrier = findViewById(R.id.tvPreviewCarrier)
        tvPreviewClock = findViewById(R.id.tvPreviewClock)
        tvPreviewDate = findViewById(R.id.tvPreviewDate)
        previewBannerHost = findViewById(R.id.previewBannerHost)
        previewShortcutLeft = findViewById(R.id.previewShortcutLeft)
        previewShortcutRight = findViewById(R.id.previewShortcutRight)
        tvPreviewIndication = findViewById(R.id.tvPreviewIndication)
        tvPreviewMeta = findViewById(R.id.tvPreviewMeta)
        btnNextQuotePreview = findViewById(R.id.btnNextQuotePreview)

        previewBannerView = ZenQuoteBannerView(this, previewMode = true)
        previewBannerHost.addView(
            previewBannerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        ClockStyleHelper.ensureBoundsSyncListener(tvPreviewClock) { config }

        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        switchModuleEnabled = findViewById(R.id.switchModuleEnabled)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)

        switchQuoteEnabled = findViewById(R.id.switchQuoteEnabled)
        chipGroupCategory = findViewById(R.id.chipGroupCategory)
        chipGroupRotation = findViewById(R.id.chipGroupRotation)
        chipGroupStyle = findViewById(R.id.chipGroupStyle)
        chipGroupBadge = findViewById(R.id.chipGroupBadge)
        tvFontSizeVal = findViewById(R.id.tvFontSizeVal)
        sliderFontSize = findViewById(R.id.sliderFontSize)
        tvLetterSpacingVal = findViewById(R.id.tvLetterSpacingVal)
        sliderLetterSpacing = findViewById(R.id.sliderLetterSpacing)
        tvQuoteOpacityVal = findViewById(R.id.tvQuoteOpacityVal)
        sliderQuoteOpacity = findViewById(R.id.sliderQuoteOpacity)
        tvYOffsetVal = findViewById(R.id.tvYOffsetVal)
        sliderYOffset = findViewById(R.id.sliderYOffset)
        btnResetYOffset = findViewById(R.id.btnResetYOffset)
        btnEditCustomQuotes = findViewById(R.id.btnEditCustomQuotes)

        switchClockGradient = findViewById(R.id.switchClockGradient)
        chipGroupClockPreset = findViewById(R.id.chipGroupClockPreset)
        tvClockScaleVal = findViewById(R.id.tvClockScaleVal)
        sliderClockScale = findViewById(R.id.sliderClockScale)
        tvClockOpacityVal = findViewById(R.id.tvClockOpacityVal)
        sliderClockOpacity = findViewById(R.id.sliderClockOpacity)

        switchHideCarrier = findViewById(R.id.switchHideCarrier)
        switchHideIndication = findViewById(R.id.switchHideIndication)
        tvShortcutOpacityVal = findViewById(R.id.tvShortcutOpacityVal)
        sliderShortcutOpacity = findViewById(R.id.sliderShortcutOpacity)

        switchHideIcon = findViewById(R.id.switchHideIcon)
        btnViewLogcat = findViewById(R.id.btnViewLogcat)
        btnResetDefaults = findViewById(R.id.btnResetDefaults)
        tvFooterInfo = findViewById(R.id.tvFooterInfo)

        tvFooterInfo.text = "LockZen 禅意锁屏 v${BuildConfig.VERSION_NAME} · LSPosed API 102 · ColorOS 16 / Android 16"
    }

    private fun applyEdgeToEdgeInsets() {
        val basePadH = dp(16f)
        val basePadTop = dp(18f)
        val basePadBottom = dp(36f)
        ViewCompat.setOnApplyWindowInsetsListener(contentContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(basePadH, basePadTop + bars.top, basePadH, basePadBottom + bars.bottom)
            insets
        }
    }

    private fun setupPresetChipSwatches() {
        val presetMap = listOf(
            R.id.chipPresetGold to ClockGradientPreset.MORNING_GOLD,
            R.id.chipPresetBlue to ClockGradientPreset.GLACIER_BLUE,
            R.id.chipPresetAurora to ClockGradientPreset.AURORA_VIOLET,
            R.id.chipPresetJade to ClockGradientPreset.JADE_GREEN,
            R.id.chipPresetWhite to ClockGradientPreset.PURE_WHITE_SHADOW
        )
        val swatchSize = dp(12f)
        for ((chipId, preset) in presetMap) {
            val chip = findViewById<Chip>(chipId)
            val drawable = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                preset.colorsArray()
            ).apply {
                shape = GradientDrawable.OVAL
                setSize(swatchSize, swatchSize)
                setStroke(dp(0.8f).coerceAtLeast(1), Color.argb(90, 120, 130, 145))
            }
            chip.chipIcon = drawable
            chip.isChipIconVisible = true
            chip.chipIconSize = swatchSize.toFloat()
            chip.chipIconTint = null
        }
    }

    private fun setupListeners() {
        btnNextQuotePreview.setOnClickListener {
            previewCycleOffset++
            renderLivePreview(animateQuote = true)
        }

        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemUiScope(
                onApproved = {
                    showSnack("已授予「系统界面」作用域，重启 SystemUI 后即可生效")
                },
                onFailed = { err ->
                    showSnack("申请失败：$err（可手动在 LSPosed 中勾选系统界面）")
                }
            )
        }

        btnRestartSystemUi.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("重启系统界面 (SystemUI)")
                .setMessage("将通过 Root 权限重启 com.android.systemui，屏幕会短暂熄灭或回到锁屏界面，大约 2 秒内自动恢复。是否继续？")
                .setNegativeButton("取消", null)
                .setPositiveButton("立即重启") { _, _ ->
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) { RootBridge.restartSystemUi() }
                        if (!ok) {
                            showSnack("重启失败：请确认已授予 LockZen Root 权限")
                        }
                    }
                }
                .show()
        }

        // Master & feature switches
        switchModuleEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(persist = true) { it.copy(moduleEnabled = isChecked) }
        }

        switchQuoteEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(persist = true) { it.copy(quoteEnabled = isChecked) }
        }

        switchClockGradient.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(persist = true) { it.copy(clockGradientEnabled = isChecked) }
        }

        switchHideCarrier.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(persist = true) { it.copy(hideCarrier = isChecked) }
        }

        switchHideIndication.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(persist = true) { it.copy(hideIndication = isChecked) }
        }

        // Chip groups
        chipGroupCategory.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val cat = when (checkedIds.first()) {
                R.id.chipCatPoetry -> QuoteCategory.POETRY
                R.id.chipCatZen -> QuoteCategory.ZEN
                R.id.chipCatPhilosophy -> QuoteCategory.PHILOSOPHY
                R.id.chipCatCustom -> QuoteCategory.CUSTOM
                R.id.chipCatMixed -> QuoteCategory.MIXED
                else -> QuoteCategory.POETRY
            }
            previewCycleOffset = 0
            updateConfig(persist = true, animateQuote = true) { it.copy(quoteCategory = cat) }
            if (cat == QuoteCategory.CUSTOM && ZenQuotes.parseCustomQuotes(config.customQuotesRaw).isEmpty()) {
                showSnack("尚未填写自定义铭文，当前暂以古诗词兜底，可点击下方按钮编辑")
            }
        }

        chipGroupRotation.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val policy = when (checkedIds.first()) {
                R.id.chipRotScreenOn -> RotationPolicy.SCREEN_ON
                R.id.chipRotHourly -> RotationPolicy.HOURLY
                R.id.chipRotDaily -> RotationPolicy.DAILY
                R.id.chipRotFixed -> RotationPolicy.FIXED_FIRST
                else -> RotationPolicy.SCREEN_ON
            }
            previewCycleOffset = 0
            updateConfig(persist = true, animateQuote = true) { it.copy(rotationPolicy = policy) }
        }

        chipGroupStyle.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val style = when (checkedIds.first()) {
                R.id.chipStyleMinimal -> CardStyle.MINIMAL_TEXT
                R.id.chipStyleFrosted -> CardStyle.FROSTED_PILL
                R.id.chipStylePoetryNote -> CardStyle.POETRY_NOTE
                else -> CardStyle.FROSTED_PILL
            }
            updateConfig(persist = true) { it.copy(cardStyle = style) }
        }

        chipGroupBadge.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val badge = when (checkedIds.first()) {
                R.id.chipBadgeDivider -> BadgeStyle.DIVIDER
                R.id.chipBadgeDate -> BadgeStyle.DATE_WEEKDAY
                R.id.chipBadgeNone -> BadgeStyle.NONE
                else -> BadgeStyle.DIVIDER
            }
            updateConfig(persist = true) { it.copy(badgeStyle = badge) }
        }

        chipGroupClockPreset.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val preset = when (checkedIds.first()) {
                R.id.chipPresetGold -> ClockGradientPreset.MORNING_GOLD
                R.id.chipPresetBlue -> ClockGradientPreset.GLACIER_BLUE
                R.id.chipPresetAurora -> ClockGradientPreset.AURORA_VIOLET
                R.id.chipPresetJade -> ClockGradientPreset.JADE_GREEN
                R.id.chipPresetWhite -> ClockGradientPreset.PURE_WHITE_SHADOW
                else -> ClockGradientPreset.MORNING_GOLD
            }
            updateConfig(persist = true) { it.copy(clockGradientPreset = preset) }
        }

        // Sliders (live preview while dragging, atomic save on release)
        bindSlider(sliderFontSize, onLive = { v ->
            tvFontSizeVal.text = String.format(Locale.US, "%.1f sp", v)
            updateConfig(persist = false) { it.copy(quoteFontSizeSp = v) }
        }, onCommit = { persistCurrentConfig() })

        bindSlider(sliderLetterSpacing, onLive = { v ->
            tvLetterSpacingVal.text = String.format(Locale.US, "%.2f", v)
            updateConfig(persist = false) { it.copy(quoteLetterSpacing = v) }
        }, onCommit = { persistCurrentConfig() })

        bindSlider(sliderQuoteOpacity, onLive = { v ->
            val pct = v.roundToInt()
            tvQuoteOpacityVal.text = "$pct%"
            updateConfig(persist = false) { it.copy(quoteOpacity = pct) }
        }, onCommit = { persistCurrentConfig() })

        bindSlider(sliderYOffset, onLive = { v ->
            val dpVal = v.roundToInt()
            tvYOffsetVal.text = formatOffsetLabel(dpVal)
            updateConfig(persist = false) { it.copy(quoteYOffsetDp = dpVal) }
        }, onCommit = { persistCurrentConfig() })

        btnResetYOffset.setOnClickListener {
            sliderYOffset.value = 0f
            tvYOffsetVal.text = formatOffsetLabel(0)
            updateConfig(persist = true) { it.copy(quoteYOffsetDp = 0) }
        }

        bindSlider(sliderClockScale, onLive = { v ->
            val pct = v.roundToInt()
            tvClockScaleVal.text = "$pct%"
            updateConfig(persist = false) { it.copy(clockScalePercent = pct) }
        }, onCommit = { persistCurrentConfig() })

        bindSlider(sliderClockOpacity, onLive = { v ->
            val pct = v.roundToInt()
            tvClockOpacityVal.text = "$pct%"
            updateConfig(persist = false) { it.copy(clockOpacity = pct) }
        }, onCommit = { persistCurrentConfig() })

        bindSlider(sliderShortcutOpacity, onLive = { v ->
            val pct = v.roundToInt()
            tvShortcutOpacityVal.text = "$pct%"
            updateConfig(persist = false) { it.copy(shortcutOpacity = pct) }
        }, onCommit = { persistCurrentConfig() })

        btnEditCustomQuotes.setOnClickListener {
            showCustomQuotesDialog()
        }

        switchHideIcon.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            setLauncherIconHidden(isChecked)
            showSnack(if (isChecked) "已隐藏桌面图标，可从 LSPosed 管理器打开" else "已恢复桌面图标")
        }

        btnViewLogcat.setOnClickListener {
            showLogcatDialog()
        }

        btnResetDefaults.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("恢复默认美学配置")
                .setMessage("将重置一言卡片、时钟渐变与锁屏净化参数为默认禅意风格（会保留您已编辑的自定义铭文）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复默认") { _, _ ->
                    val preservedCustom = config.customQuotesRaw
                    config = LockZenConfig(customQuotesRaw = preservedCustom)
                    previewCycleOffset = 0
                    bindConfigToUi(config)
                    renderLivePreview(animateQuote = true)
                    persistCurrentConfig()
                    showSnack("已恢复默认配置并同步至锁屏")
                }
                .show()
        }
    }

    private fun bindSlider(
        slider: Slider,
        onLive: (Float) -> Unit,
        onCommit: () -> Unit
    ) {
        slider.addOnChangeListener { _, value, fromUser ->
            if (bindingUi || !fromUser) return@addOnChangeListener
            onLive(value)
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                if (!bindingUi) onCommit()
            }
        })
    }

    private fun loadConfigAndRender() {
        config = ServiceBridge.readConfig()
        bindConfigToUi(config)
        renderLivePreview(animateQuote = false)
    }

    private fun bindConfigToUi(cfg: LockZenConfig) {
        bindingUi = true
        try {
            switchModuleEnabled.isChecked = cfg.moduleEnabled
            switchQuoteEnabled.isChecked = cfg.quoteEnabled
            switchClockGradient.isChecked = cfg.clockGradientEnabled
            switchHideCarrier.isChecked = cfg.hideCarrier
            switchHideIndication.isChecked = cfg.hideIndication
            switchHideIcon.isChecked = isLauncherIconHidden()

            chipGroupCategory.check(
                when (cfg.quoteCategory) {
                    QuoteCategory.POETRY -> R.id.chipCatPoetry
                    QuoteCategory.ZEN -> R.id.chipCatZen
                    QuoteCategory.PHILOSOPHY -> R.id.chipCatPhilosophy
                    QuoteCategory.CUSTOM -> R.id.chipCatCustom
                    QuoteCategory.MIXED -> R.id.chipCatMixed
                }
            )
            chipGroupRotation.check(
                when (cfg.rotationPolicy) {
                    RotationPolicy.SCREEN_ON -> R.id.chipRotScreenOn
                    RotationPolicy.HOURLY -> R.id.chipRotHourly
                    RotationPolicy.DAILY -> R.id.chipRotDaily
                    RotationPolicy.FIXED_FIRST -> R.id.chipRotFixed
                }
            )
            chipGroupStyle.check(
                when (cfg.cardStyle) {
                    CardStyle.MINIMAL_TEXT -> R.id.chipStyleMinimal
                    CardStyle.FROSTED_PILL -> R.id.chipStyleFrosted
                    CardStyle.POETRY_NOTE -> R.id.chipStylePoetryNote
                }
            )
            chipGroupBadge.check(
                when (cfg.badgeStyle) {
                    BadgeStyle.DIVIDER -> R.id.chipBadgeDivider
                    BadgeStyle.DATE_WEEKDAY -> R.id.chipBadgeDate
                    BadgeStyle.NONE -> R.id.chipBadgeNone
                }
            )
            chipGroupClockPreset.check(
                when (cfg.clockGradientPreset) {
                    ClockGradientPreset.MORNING_GOLD -> R.id.chipPresetGold
                    ClockGradientPreset.GLACIER_BLUE -> R.id.chipPresetBlue
                    ClockGradientPreset.AURORA_VIOLET -> R.id.chipPresetAurora
                    ClockGradientPreset.JADE_GREEN -> R.id.chipPresetJade
                    ClockGradientPreset.PURE_WHITE_SHADOW -> R.id.chipPresetWhite
                }
            )

            sliderFontSize.value = snapToStep(cfg.quoteFontSizeSp, 11f, 20f, 0.5f)
            tvFontSizeVal.text = String.format(Locale.US, "%.1f sp", cfg.quoteFontSizeSp)

            sliderLetterSpacing.value = snapToStep(cfg.quoteLetterSpacing, 0f, 0.30f, 0.02f)
            tvLetterSpacingVal.text = String.format(Locale.US, "%.2f", cfg.quoteLetterSpacing)

            sliderQuoteOpacity.value = snapToStep(cfg.quoteOpacity.toFloat(), 30f, 100f, 2f)
            tvQuoteOpacityVal.text = "${cfg.quoteOpacity}%"

            sliderYOffset.value = snapToStep(cfg.quoteYOffsetDp.toFloat(), -180f, 180f, 5f)
            tvYOffsetVal.text = formatOffsetLabel(cfg.quoteYOffsetDp)

            sliderClockScale.value = snapToStep(cfg.clockScalePercent.toFloat(), 80f, 125f, 5f)
            tvClockScaleVal.text = "${cfg.clockScalePercent}%"

            sliderClockOpacity.value = snapToStep(cfg.clockOpacity.toFloat(), 40f, 100f, 5f)
            tvClockOpacityVal.text = "${cfg.clockOpacity}%"

            sliderShortcutOpacity.value = snapToStep(cfg.shortcutOpacity.toFloat(), 0f, 100f, 5f)
            tvShortcutOpacityVal.text = "${cfg.shortcutOpacity}%"

            updateCustomQuotesButtonText(cfg.customQuotesRaw)
        } finally {
            bindingUi = false
        }
    }

    private fun updateCustomQuotesButtonText(raw: String) {
        val count = ZenQuotes.parseCustomQuotes(raw).size
        btnEditCustomQuotes.text = if (count > 0) {
            "编辑自定义铭文（已保存 $count 句）"
        } else {
            "编辑自定义铭文（可多行输入）"
        }
    }

    private fun updateConfig(
        persist: Boolean,
        animateQuote: Boolean = false,
        transform: (LockZenConfig) -> LockZenConfig
    ) {
        config = transform(config).sanitized()
        renderLivePreview(animateQuote = animateQuote)
        if (persist) {
            persistCurrentConfig()
        }
    }

    private fun persistCurrentConfig() {
        val snapshot = config
        lifecycleScope.launch(Dispatchers.IO) {
            ServiceBridge.saveConfig(snapshot)
        }
    }

    private fun renderLivePreview(animateQuote: Boolean) {
        val cfg = config.sanitized()
        val now = System.currentTimeMillis()

        // Clock & date readout
        tvPreviewClock.text = clockFormat.format(Date(now))
        tvPreviewDate.text = ZenQuotes.formatBadgeText(BadgeStyle.DATE_WEEKDAY, now)
        ClockStyleHelper.applyStyle(tvPreviewClock, cfg, applyTransform = true)

        // Declutter previews
        tvPreviewCarrier.visibility = if (cfg.moduleEnabled && cfg.hideCarrier) View.INVISIBLE else View.VISIBLE
        tvPreviewIndication.visibility = if (cfg.moduleEnabled && cfg.hideIndication) View.INVISIBLE else View.VISIBLE
        val shortcutAlpha = if (cfg.moduleEnabled) cfg.shortcutOpacity / 100f else 1f
        previewShortcutLeft.alpha = shortcutAlpha
        previewShortcutRight.alpha = shortcutAlpha

        // Select quote (allow "换一句预览" button to always cycle through the active pool)
        val pool = ZenQuotes.getPool(cfg.quoteCategory, cfg.customQuotesRaw)
        val quote = if (previewCycleOffset == 0) {
            ZenQuotes.selectQuote(cfg, nowEpochMillis = now, screenOnCount = 0)
        } else {
            val baseQuote = ZenQuotes.selectQuote(cfg, nowEpochMillis = now, screenOnCount = 0)
            val baseIdx = pool.indexOf(baseQuote).coerceAtLeast(0)
            pool[Math.floorMod(baseIdx + previewCycleOffset, pool.size)]
        }

        previewBannerView.applyState(
            config = cfg,
            quote = quote,
            nowEpochMillis = now,
            animateChange = animateQuote
        )

        val statusHint = if (!cfg.moduleEnabled) {
            "模块已暂停 · 开启总开关以应用效果"
        } else {
            "实时预览 · ${cfg.quoteCategory.displayName} · ${cfg.cardStyle.displayName} · ${cfg.clockGradientPreset.displayName}"
        }
        tvPreviewMeta.text = statusHint
    }

    private fun updateStatusCard(state: ServiceBridge.ConnectionState) {
        if (state.bound && state.hasSystemUiScope) {
            tvStatusTitle.text = "LSPosed 已激活 · ${state.frameworkName} ${state.frameworkVersion}"
            tvStatusDetail.text = "API ${state.apiVersion} · 已授予作用域：系统界面 (com.android.systemui)"
            tvStatusBadge.text = "运行中"
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))
            tvStatusBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_ok_bg))
            btnRequestScope.visibility = View.GONE
        } else if (state.bound) {
            tvStatusTitle.text = "LSPosed 已连接 · 缺少系统界面作用域"
            tvStatusDetail.text = "请点击下方「申请系统界面作用域」或在 LSPosed 中勾选 com.android.systemui"
            tvStatusBadge.text = "待授权"
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
            tvStatusBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_warn_bg))
            btnRequestScope.visibility = View.VISIBLE
        } else {
            tvStatusTitle.text = "未连接到 LSPosed API 102 服务"
            tvStatusDetail.text = "请在 LSPosed 管理器中启用「禅意锁屏」并勾选「系统界面」，本地预览仍可自由调校"
            tvStatusBadge.text = "预览模式"
            tvStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
            tvStatusBadge.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_warn_bg))
            btnRequestScope.visibility = View.VISIBLE
        }
    }

    private fun showCustomQuotesDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_custom_quotes, null)
        val editText = view.findViewById<TextInputEditText>(R.id.etCustomQuotes)
        editText.setText(config.customQuotesRaw)
        editText.setSelection(editText.text?.length ?: 0)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("自定义锁屏铭文")
            .setView(view)
            .setNeutralButton("填入示例", null)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存并同步") { _, _ ->
                val raw = editText.text?.toString().orEmpty()
                previewCycleOffset = 0
                updateCustomQuotesButtonText(raw)
                updateConfig(persist = true, animateQuote = true) { it.copy(customQuotesRaw = raw) }
                val count = ZenQuotes.parseCustomQuotes(raw).size
                showSnack("已保存 $count 句自定义铭文并同步至锁屏")
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                val existing = editText.text?.toString()?.trim().orEmpty()
                val next = if (existing.isEmpty()) {
                    ZenQuotes.DEFAULT_CUSTOM_SAMPLE
                } else {
                    "$existing\n${ZenQuotes.DEFAULT_CUSTOM_SAMPLE}"
                }
                editText.setText(next)
                editText.setSelection(next.length)
            }
        }
        dialog.show()
    }

    private fun showLogcatDialog() {
        val tv = TextView(this).apply {
            text = "正在读取 LockZen 日志…"
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setTextIsSelectable(true)
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        val scroll = ScrollView(this).apply {
            addView(tv)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("LockZen 运行日志 (Logcat)")
            .setView(scroll)
            .setNeutralButton("清空日志", null)
            .setNegativeButton("关闭", null)
            .setPositiveButton("复制日志") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LockZen Logcat", tv.text))
                showSnack("已复制日志到剪贴板")
            }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { RootBridge.clearLogcat() }
                    tv.text = if (ok) "已清空系统 Logcat 缓冲区。" else "清空失败（需要 Root 权限）。"
                }
            }
        }

        dialog.show()

        lifecycleScope.launch {
            val logText = withContext(Dispatchers.IO) { RootBridge.readLockZenLogcat() }
            tv.text = logText
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(this, "${packageName}.MainActivityLauncher")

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

    private fun formatOffsetLabel(dpVal: Int): String = when {
        dpVal > 0 -> "+$dpVal dp"
        else -> "$dpVal dp"
    }

    private fun snapToStep(value: Float, min: Float, max: Float, step: Float): Float {
        val clamped = value.coerceIn(min, max)
        val steps = ((clamped - min) / step).roundToInt()
        return (min + steps * step).coerceIn(min, max)
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).roundToInt()

    private fun showSnack(msg: String) {
        Snackbar.make(rootView, msg, Snackbar.LENGTH_SHORT).show()
    }
}
