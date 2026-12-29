package io.github.edgeaura.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import io.github.edgeaura.BuildConfig
import io.github.edgeaura.R
import io.github.edgeaura.model.AppBrandColor
import io.github.edgeaura.model.AppColorResolver
import io.github.edgeaura.model.AuraStyle
import io.github.edgeaura.model.AuraTheme
import io.github.edgeaura.model.ChargeColorMapper
import io.github.edgeaura.model.EdgeAuraConfig
import io.github.edgeaura.model.PrefKeys
import io.github.edgeaura.render.EdgeAuraView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Material 3 configuration and live shader preview Activity for EdgeAura (曲面极光).
 */
class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    private enum class PreviewPreset {
        CURRENT,
        WECHAT,
        BILI,
        CHARGE,
        CUSTOM_APP
    }

    private lateinit var rootCoordinator: View
    private lateinit var contentContainer: View
    private lateinit var tvVersionBadge: TextView
    private lateinit var tvPreviewModeLabel: TextView
    private lateinit var tvPreviewPill: TextView
    private lateinit var previewAuraView: EdgeAuraView
    private lateinit var phonePreviewFrame: FrameLayout
    private lateinit var chipGroupPreviewPreset: ChipGroup

    private lateinit var tvLspStatusBadge: TextView
    private lateinit var tvScopeStatus: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnTestNotify: MaterialButton
    private lateinit var btnTestCharge: MaterialButton
    private lateinit var btnTestWechat: MaterialButton
    private lateinit var btnTestBili: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton

    private lateinit var swMasterEnabled: MaterialSwitch
    private lateinit var swNotifyEnabled: MaterialSwitch
    private lateinit var swChargeEnabled: MaterialSwitch
    private lateinit var swPerAppColor: MaterialSwitch
    private lateinit var swIgnoreSilent: MaterialSwitch
    private lateinit var swHideLauncherIcon: MaterialSwitch

    private lateinit var chipGroupStyle: ChipGroup
    private lateinit var tvStyleDesc: TextView
    private lateinit var chipGroupTheme: ChipGroup
    private lateinit var chipGroupAppColors: ChipGroup

    private lateinit var tvCornerValue: TextView
    private lateinit var sliderCornerRadius: Slider
    private lateinit var tvStrokeValue: TextView
    private lateinit var sliderStrokeWidth: Slider
    private lateinit var tvGlowValue: TextView
    private lateinit var sliderGlowIntensity: Slider
    private lateinit var tvSpeedValue: TextView
    private lateinit var sliderSpeed: Slider
    private lateinit var tvDurationValue: TextView
    private lateinit var sliderDuration: Slider
    private lateinit var tvRepeatValue: TextView
    private lateinit var sliderRepeat: Slider

    private lateinit var btnResetDefaults: MaterialButton
    private lateinit var btnViewLogcat: MaterialButton

    private val styleChipIds = HashMap<AuraStyle, Int>()
    private val themeChipIds = HashMap<AuraTheme, Int>()

    private var config: EdgeAuraConfig = EdgeAuraConfig.DEFAULT
    private var previewPreset: PreviewPreset = PreviewPreset.CURRENT
    private var previewAppOverride: AppBrandColor? = null
    private var bindingUi: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        populateDynamicChips()
        setupListeners()

        tvVersionBadge.text = "v${BuildConfig.VERSION_NAME} · API 102"

        config = ServiceBridge.loadConfig()
        renderConfigToUi(config)
        previewAuraView.setPreviewMode(enabled = true, scaleFactor = 0.56f)
        updateLivePreview()
    }

    override fun onStart() {
        super.onStart()
        ServiceBridge.addListener(this)
        ServiceBridge.refreshConnectionState()
    }

    override fun onResume() {
        super.onResume()
        previewAuraView.setPreviewActive(true)
        updateLivePreview()
    }

    override fun onPause() {
        previewAuraView.setPreviewActive(false)
        super.onPause()
    }

    override fun onStop() {
        ServiceBridge.removeListener(this)
        super.onStop()
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        updateStatusCard(state)
        if (state.bound) {
            config = ServiceBridge.loadConfig()
            renderConfigToUi(config)
            updateLivePreview()
        }
    }

    private fun bindViews() {
        rootCoordinator = findViewById(R.id.rootCoordinator)
        contentContainer = findViewById(R.id.contentContainer)
        tvVersionBadge = findViewById(R.id.tvVersionBadge)
        tvPreviewModeLabel = findViewById(R.id.tvPreviewModeLabel)
        tvPreviewPill = findViewById(R.id.tvPreviewPill)
        previewAuraView = findViewById(R.id.previewAuraView)
        phonePreviewFrame = findViewById(R.id.phonePreviewFrame)
        chipGroupPreviewPreset = findViewById(R.id.chipGroupPreviewPreset)

        tvLspStatusBadge = findViewById(R.id.tvLspStatusBadge)
        tvScopeStatus = findViewById(R.id.tvScopeStatus)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnTestNotify = findViewById(R.id.btnTestNotify)
        btnTestCharge = findViewById(R.id.btnTestCharge)
        btnTestWechat = findViewById(R.id.btnTestWechat)
        btnTestBili = findViewById(R.id.btnTestBili)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)

        swMasterEnabled = findViewById(R.id.swMasterEnabled)
        swNotifyEnabled = findViewById(R.id.swNotifyEnabled)
        swChargeEnabled = findViewById(R.id.swChargeEnabled)
        swPerAppColor = findViewById(R.id.swPerAppColor)
        swIgnoreSilent = findViewById(R.id.swIgnoreSilent)
        swHideLauncherIcon = findViewById(R.id.swHideLauncherIcon)

        chipGroupStyle = findViewById(R.id.chipGroupStyle)
        tvStyleDesc = findViewById(R.id.tvStyleDesc)
        chipGroupTheme = findViewById(R.id.chipGroupTheme)
        chipGroupAppColors = findViewById(R.id.chipGroupAppColors)

        tvCornerValue = findViewById(R.id.tvCornerValue)
        sliderCornerRadius = findViewById(R.id.sliderCornerRadius)
        tvStrokeValue = findViewById(R.id.tvStrokeValue)
        sliderStrokeWidth = findViewById(R.id.sliderStrokeWidth)
        tvGlowValue = findViewById(R.id.tvGlowValue)
        sliderGlowIntensity = findViewById(R.id.sliderGlowIntensity)
        tvSpeedValue = findViewById(R.id.tvSpeedValue)
        sliderSpeed = findViewById(R.id.sliderSpeed)
        tvDurationValue = findViewById(R.id.tvDurationValue)
        sliderDuration = findViewById(R.id.sliderDuration)
        tvRepeatValue = findViewById(R.id.tvRepeatValue)
        sliderRepeat = findViewById(R.id.sliderRepeat)

        btnResetDefaults = findViewById(R.id.btnResetDefaults)
        btnViewLogcat = findViewById(R.id.btnViewLogcat)
    }

    private fun applyEdgeToEdgeInsets() {
        val initialTop = contentContainer.paddingTop
        val initialBottom = contentContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(contentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                view.paddingLeft,
                initialTop + bars.top,
                view.paddingRight,
                initialBottom + bars.bottom + dp(24)
            )
            insets
        }
    }

    private fun populateDynamicChips() {
        // 4 Lighting Styles
        chipGroupStyle.removeAllViews()
        styleChipIds.clear()
        for (style in AuraStyle.entries) {
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = style.displayName
                isCheckable = true
                isClickable = true
                tag = style
            }
            styleChipIds[style] = chip.id
            chipGroupStyle.addView(chip)
        }

        // 6 Curated Color Themes with neon color dots
        chipGroupTheme.removeAllViews()
        themeChipIds.clear()
        for (theme in AuraTheme.entries) {
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = theme.displayName
                isCheckable = true
                isClickable = true
                chipIcon = createColorDotDrawable(theme.accentColor)
                isChipIconVisible = true
                chipIconTint = null
                tag = theme
            }
            themeChipIds[theme] = chip.id
            chipGroupTheme.addView(chip)
        }

        // 10 Curated Per-App Smart Color preview chips
        chipGroupAppColors.removeAllViews()
        for (app in AppColorResolver.CURATED_APPS) {
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = app.displayName
                isCheckable = false
                isClickable = true
                textSize = 11.5f
                chipIcon = createColorDotDrawable(app.colorInt)
                isChipIconVisible = true
                chipIconTint = null
                setOnClickListener {
                    previewPreset = PreviewPreset.CUSTOM_APP
                    previewAppOverride = app
                    updateLivePreview()
                    showToast("正在预览 ${app.displayName} 智能品牌光效")
                }
            }
            chipGroupAppColors.addView(chip)
        }
    }

    private fun setupListeners() {
        // Preview preset selector
        chipGroupPreviewPreset.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            previewAppOverride = null
            previewPreset = when (checkedId) {
                R.id.chipPreviewWechat -> PreviewPreset.WECHAT
                R.id.chipPreviewBili -> PreviewPreset.BILI
                R.id.chipPreviewCharge -> PreviewPreset.CHARGE
                else -> PreviewPreset.CURRENT
            }
            updateLivePreview()
        }

        // Scope request
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemUiScope(
                onApproved = {
                    showSnack("已成功申请 com.android.systemui 作用域！重启 SystemUI 后即可生效。")
                },
                onFailed = { msg ->
                    showSnack("申请作用域失败：$msg")
                }
            )
        }

        // Remote SystemUI 1-tap test triggers
        btnTestNotify.setOnClickListener { sendSystemTest(PrefKeys.TEST_TYPE_NOTIFY, "系统通知灯效") }
        btnTestCharge.setOnClickListener { sendSystemTest(PrefKeys.TEST_TYPE_CHARGE, "100W 充电流光") }
        btnTestWechat.setOnClickListener { sendSystemTest(PrefKeys.TEST_TYPE_WECHAT, "微信品牌绿灯效") }
        btnTestBili.setOnClickListener { sendSystemTest(PrefKeys.TEST_TYPE_BILI, "B站樱花粉灯效") }

        // Restart SystemUI (Root) with confirmation
        btnRestartSystemUi.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("重启 SystemUI？")
                .setMessage("将通过 Root 权限重启系统界面进程（屏幕会短暂黑屏并回到锁屏，约 2 秒恢复），用于首次启用模块后加载 Hook。")
                .setNegativeButton("取消", null)
                .setPositiveButton("立即重启") { _, _ ->
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) { RootBridge.restartSystemUi() }
                        if (!ok) {
                            showSnack("未能获取 Root 权限，请在 Magisk / KernelSU / APatch 中授权或手动重启手机。")
                        }
                    }
                }
                .show()
        }

        // Switches
        swMasterEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            mutateConfig { copy(enabled = checked) }
        }
        swNotifyEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            mutateConfig { copy(notifyEnabled = checked) }
        }
        swChargeEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            mutateConfig { copy(chargeEnabled = checked) }
        }
        swPerAppColor.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            mutateConfig { copy(perAppColorEnabled = checked) }
        }
        swIgnoreSilent.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            mutateConfig { copy(ignoreSilentOrOngoing = checked) }
        }

        // Style selection
        chipGroupStyle.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val selected = styleChipIds.entries.firstOrNull { it.value == id }?.key ?: return@setOnCheckedStateChangeListener
            previewPreset = PreviewPreset.CURRENT
            previewAppOverride = null
            chipGroupPreviewPreset.check(R.id.chipPreviewCurrent)
            mutateConfig { copy(style = selected) }
        }

        // Theme selection
        chipGroupTheme.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val selected = themeChipIds.entries.firstOrNull { it.value == id }?.key ?: return@setOnCheckedStateChangeListener
            previewPreset = PreviewPreset.CURRENT
            previewAppOverride = null
            chipGroupPreviewPreset.check(R.id.chipPreviewCurrent)
            mutateConfig { copy(theme = selected) }
        }

        // Sliders — live update preview on drag, commit to RemotePreferences cleanly on change
        sliderCornerRadius.addOnChangeListener { _, value, fromUser ->
            tvCornerValue.text = "${value.roundToInt()} dp"
            if (!fromUser || bindingUi) return@addOnChangeListener
            config = config.copy(cornerRadiusDp = value).clamped()
            updateLivePreview()
        }
        sliderCornerRadius.addOnSliderTouchListener(saveOnReleaseListener())

        sliderStrokeWidth.addOnChangeListener { _, value, fromUser ->
            tvStrokeValue.text = String.format(Locale.US, "%.1f dp", value)
            if (!fromUser || bindingUi) return@addOnChangeListener
            config = config.copy(strokeWidthDp = value).clamped()
            updateLivePreview()
        }
        sliderStrokeWidth.addOnSliderTouchListener(saveOnReleaseListener())

        sliderGlowIntensity.addOnChangeListener { _, value, fromUser ->
            tvGlowValue.text = "${value.roundToInt()}%"
            if (!fromUser || bindingUi) return@addOnChangeListener
            config = config.copy(glowIntensity = value.roundToInt()).clamped()
            updateLivePreview()
        }
        sliderGlowIntensity.addOnSliderTouchListener(saveOnReleaseListener())

        sliderSpeed.addOnChangeListener { _, value, fromUser ->
            tvSpeedValue.text = String.format(Locale.US, "%.1fx", value)
            if (!fromUser || bindingUi) return@addOnChangeListener
            config = config.copy(speedMultiplier = value).clamped()
            updateLivePreview()
        }
        sliderSpeed.addOnSliderTouchListener(saveOnReleaseListener())

        sliderDuration.addOnChangeListener { _, value, fromUser ->
            tvDurationValue.text = String.format(Locale.US, "%.1f s", value / 1000f)
            if (!fromUser || bindingUi) return@addOnChangeListener
            config = config.copy(durationMs = value.roundToInt()).clamped()
        }
        sliderDuration.addOnSliderTouchListener(saveOnReleaseListener())

        sliderRepeat.addOnChangeListener { _, value, fromUser ->
            tvRepeatValue.text = "${value.roundToInt()} 次"
            if (!fromUser || bindingUi) return@addOnChangeListener
            config = config.copy(repeatCount = value.roundToInt()).clamped()
        }
        sliderRepeat.addOnSliderTouchListener(saveOnReleaseListener())

        // Reset defaults
        btnResetDefaults.setOnClickListener {
            config = EdgeAuraConfig.DEFAULT
            previewPreset = PreviewPreset.CURRENT
            previewAppOverride = null
            chipGroupPreviewPreset.check(R.id.chipPreviewCurrent)
            renderConfigToUi(config)
            ServiceBridge.saveConfig(config)
            updateLivePreview()
            showSnack("已恢复 OnePlus Ace 5 Pro 默认极光参数")
        }

        // Hide desktop launcher icon toggle
        swHideLauncherIcon.isChecked = isLauncherIconHidden()
        swHideLauncherIcon.setOnCheckedChangeListener { _, hide ->
            if (bindingUi) return@setOnCheckedChangeListener
            setLauncherIconHidden(hide)
            val msg = if (hide) {
                "已隐藏桌面图标，可从 LSPosed 管理器模块页打开 EdgeAura"
            } else {
                "已恢复桌面图标显示"
            }
            showSnack(msg)
        }

        // Logcat viewer
        btnViewLogcat.setOnClickListener { openLogcatDialog() }
    }

    private fun saveOnReleaseListener(): Slider.OnSliderTouchListener =
        object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                ServiceBridge.saveConfig(config)
            }
        }

    private fun mutateConfig(transform: EdgeAuraConfig.() -> EdgeAuraConfig) {
        config = config.transform().clamped()
        tvStyleDesc.text = config.style.subtitle
        ServiceBridge.saveConfig(config)
        updateLivePreview()
    }

    private fun renderConfigToUi(c: EdgeAuraConfig) {
        bindingUi = true
        try {
            swMasterEnabled.isChecked = c.enabled
            swNotifyEnabled.isChecked = c.notifyEnabled
            swChargeEnabled.isChecked = c.chargeEnabled
            swPerAppColor.isChecked = c.perAppColorEnabled
            swIgnoreSilent.isChecked = c.ignoreSilentOrOngoing

            styleChipIds[c.style]?.let { chipGroupStyle.check(it) }
            tvStyleDesc.text = c.style.subtitle
            themeChipIds[c.theme]?.let { chipGroupTheme.check(it) }

            sliderCornerRadius.value = c.cornerRadiusDp.roundToInt().toFloat().coerceIn(0f, 64f)
            tvCornerValue.text = "${c.cornerRadiusDp.roundToInt()} dp"

            val snappedStroke = ((c.strokeWidthDp * 2f).roundToInt() / 2f).coerceIn(2f, 12f)
            sliderStrokeWidth.value = snappedStroke
            tvStrokeValue.text = String.format(Locale.US, "%.1f dp", snappedStroke)

            val snappedGlow = ((c.glowIntensity / 2) * 2).coerceIn(0, 100)
            sliderGlowIntensity.value = snappedGlow.toFloat()
            tvGlowValue.text = "$snappedGlow%"

            val snappedSpeed = ((c.speedMultiplier * 10f).roundToInt() / 10f).coerceIn(0.5f, 2.5f)
            sliderSpeed.value = snappedSpeed
            tvSpeedValue.text = String.format(Locale.US, "%.1fx", snappedSpeed)

            val snappedDuration = ((c.durationMs / 100) * 100).coerceIn(1500, 8000)
            sliderDuration.value = snappedDuration.toFloat()
            tvDurationValue.text = String.format(Locale.US, "%.1f s", snappedDuration / 1000f)

            val snappedRepeat = c.repeatCount.coerceIn(1, 5)
            sliderRepeat.value = snappedRepeat.toFloat()
            tvRepeatValue.text = "$snappedRepeat 次"
        } finally {
            bindingUi = false
        }
    }

    private fun updateLivePreview() {
        val (styleOverride, paletteOverride, modeLabel, pillText) = when (previewPreset) {
            PreviewPreset.WECHAT -> Quad(
                config.style,
                AppColorResolver.buildNeonPalette(AppColorResolver.WECHAT.colorInt),
                "${config.style.displayName} · 微信绿",
                "微信 · 新消息到达"
            )
            PreviewPreset.BILI -> Quad(
                config.style,
                AppColorResolver.buildNeonPalette(AppColorResolver.BILIBILI.colorInt),
                "${config.style.displayName} · 哔哩哔哩粉",
                "哔哩哔哩 · 关注更新"
            )
            PreviewPreset.CHARGE -> Quad(
                AuraStyle.CHARGE_SURGE,
                ChargeColorMapper.paletteForBatteryLevel(86),
                "充电流光涌动 · 100W SuperVOOC",
                "⚡ 100W 极速闪充 · 86%"
            )
            PreviewPreset.CUSTOM_APP -> {
                val app = previewAppOverride ?: AppColorResolver.WECHAT
                Quad(
                    config.style,
                    AppColorResolver.buildNeonPalette(app.colorInt),
                    "${config.style.displayName} · ${app.displayName}",
                    "${app.displayName} · 智能匹配色"
                )
            }
            PreviewPreset.CURRENT -> Quad(
                config.style,
                config.theme.paletteColors(),
                "${config.style.displayName} · ${config.theme.displayName}",
                "实时渲染 · 圆角 ${config.cornerRadiusDp.roundToInt()}dp"
            )
        }

        tvPreviewModeLabel.text = modeLabel
        tvPreviewPill.text = pillText

        // Sync phone bezel corner radius visually with slider
        val scaledCornerPx = (config.cornerRadiusDp * 0.56f * resources.displayMetrics.density)
            .coerceIn(dp(4).toFloat(), dp(36).toFloat())
        val bg = (phonePreviewFrame.background?.mutate() as? GradientDrawable)
        if (bg != null) {
            bg.cornerRadius = scaledCornerPx
            phonePreviewFrame.background = bg
        }

        previewAuraView.updatePreviewConfig(
            newConfig = config,
            styleOverride = styleOverride,
            paletteOverride = paletteOverride
        )
    }

    private fun updateStatusCard(state: ServiceBridge.ConnectionState) {
        val badgeBg = (tvLspStatusBadge.background?.mutate() as? GradientDrawable)
        if (state.bound) {
            tvLspStatusBadge.text = getString(
                R.string.status_connected,
                state.frameworkName,
                state.frameworkVersion,
                state.apiVersion
            )
            tvLspStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_ok_fg))
            badgeBg?.setColor(ContextCompat.getColor(this, R.color.status_ok_bg))

            if (state.hasSystemUiScope) {
                tvScopeStatus.text = getString(R.string.scope_granted)
                btnRequestScope.visibility = View.GONE
            } else {
                tvScopeStatus.text = getString(R.string.scope_missing)
                btnRequestScope.visibility = View.VISIBLE
            }
        } else {
            tvLspStatusBadge.text = getString(R.string.status_disconnected)
            tvLspStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_warn_fg))
            badgeBg?.setColor(ContextCompat.getColor(this, R.color.status_warn_bg))
            tvScopeStatus.text = getString(R.string.scope_unknown)
            btnRequestScope.visibility = View.GONE
        }
    }

    private fun sendSystemTest(testType: String, label: String) {
        if (!ServiceBridge.isRemoteConnected()) {
            showSnack("未连接到 LSPosed 服务，请先在 LSPosed 中启用模块并勾选 SystemUI")
            return
        }
        // Persist latest parameters right before triggering SystemUI test
        ServiceBridge.saveConfig(config)
        val ok = ServiceBridge.triggerSystemTest(testType)
        if (ok) {
            showToast("已向 SystemUI 发送：$label")
        } else {
            showSnack("发送远程试播命令失败，请检查模块作用域与 SystemUI 状态")
        }
    }

    private fun openLogcatDialog() {
        val logTextView = TextView(this).apply {
            text = "正在读取 EdgeAura Logcat 日志..."
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val scroll = ScrollView(this).apply {
            addView(logTextView)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("EdgeAura 运行日志 (Logcat)")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .setNeutralButton("复制", null)
            .setNegativeButton("刷新", null)
            .create()

        fun refreshLogs() {
            logTextView.text = "正在通过 Root 读取 logcat -d -s EdgeAura..."
            lifecycleScope.launch {
                val logs = withContext(Dispatchers.IO) { RootBridge.readEdgeAuraLogcat() }
                logTextView.text = logs
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).setOnClickListener {
                refreshLogs()
            }
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("EdgeAura Logcat", logTextView.text))
                showToast("日志已复制到剪贴板")
            }
            refreshLogs()
        }
        dialog.show()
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

    private fun createColorDotDrawable(colorInt: Int): GradientDrawable {
        val sizePx = dp(14)
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(sizePx, sizePx)
            setColor(colorInt)
            setStroke(dp(1), Color.argb(90, 255, 255, 255))
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun showSnack(msg: String) {
        Snackbar.make(rootCoordinator, msg, Snackbar.LENGTH_LONG).show()
    }

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
