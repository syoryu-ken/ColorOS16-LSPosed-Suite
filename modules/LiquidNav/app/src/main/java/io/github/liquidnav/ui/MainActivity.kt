package io.github.liquidnav.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import io.github.liquidnav.R
import io.github.liquidnav.model.CornerStyle
import io.github.liquidnav.model.LiquidNavConfig
import io.github.liquidnav.model.PillStyle
import io.github.liquidnav.render.LiquidNavView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    private lateinit var rootView: View
    private lateinit var contentContainer: View

    // Header & status
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton
    private lateinit var btnViewLogs: MaterialButton

    // Live interactive preview
    private lateinit var tvPreviewState: TextView
    private lateinit var previewScreenBackdrop: View
    private lateinit var previewLiquidNav: LiquidNavView
    private lateinit var tvPreviewMusicTag: TextView
    private lateinit var skeletonViews: List<View>
    private lateinit var btnSimMusic: MaterialButton
    private lateinit var btnToggleBackdrop: MaterialButton

    // Controls
    private lateinit var switchEnabled: MaterialSwitch
    private lateinit var tvStyleDesc: TextView
    private lateinit var toggleCornerGroup: MaterialButtonToggleGroup
    private lateinit var styleTileMap: Map<PillStyle, MaterialCardView>

    private lateinit var sliderWidth: Slider
    private lateinit var tvWidthValue: TextView
    private lateinit var sliderThickness: Slider
    private lateinit var tvThicknessValue: TextView
    private lateinit var sliderBottomOffset: Slider
    private lateinit var tvBottomOffsetValue: TextView
    private lateinit var sliderOpacity: Slider
    private lateinit var tvOpacityValue: TextView

    private lateinit var switchMusicRhythm: MaterialSwitch
    private lateinit var layoutMusicSensitivity: View
    private lateinit var sliderMusicSensitivity: Slider
    private lateinit var tvMusicSensitivityValue: TextView
    private lateinit var switchTouchGlow: MaterialSwitch
    private lateinit var switchOledProtection: MaterialSwitch
    private lateinit var switchHideLandscape: MaterialSwitch
    private lateinit var switchHideIcon: MaterialSwitch
    private lateinit var btnResetDefaults: MaterialButton

    private var currentConfig: LiquidNavConfig = LiquidNavConfig.DEFAULT
    private var previewSimulatedMusic = false
    private var previewLightBackdrop = false
    private var bindingUi = false
    private var saveJob: Job? = null
    private var backdropAnimator: ValueAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        setupStyleTiles()
        setupListeners()

        currentConfig = ServiceBridge.loadConfig()
        bindConfigToUi(currentConfig)
        applyPreviewBackdrop(light = false, animate = false)

        ServiceBridge.addListener(this)
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshConnectionState()
        currentConfig = ServiceBridge.loadConfig()
        bindConfigToUi(currentConfig)
    }

    override fun onDestroy() {
        backdropAnimator?.cancel()
        saveJob?.cancel()
        ServiceBridge.removeListener(this)
        super.onDestroy()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.rootCoordinator)
        contentContainer = findViewById(R.id.contentContainer)

        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)
        btnViewLogs = findViewById(R.id.btnViewLogs)

        tvPreviewState = findViewById(R.id.tvPreviewState)
        previewScreenBackdrop = findViewById(R.id.previewScreenBackdrop)
        previewLiquidNav = findViewById(R.id.previewLiquidNav)
        tvPreviewMusicTag = findViewById(R.id.tvPreviewMusicTag)
        skeletonViews = listOf(
            findViewById(R.id.skeletonAvatar),
            findViewById(R.id.skeletonLine1),
            findViewById(R.id.skeletonLine2),
            findViewById(R.id.skeletonCard)
        )
        btnSimMusic = findViewById(R.id.btnSimMusic)
        btnToggleBackdrop = findViewById(R.id.btnToggleBackdrop)

        switchEnabled = findViewById(R.id.switchEnabled)
        tvStyleDesc = findViewById(R.id.tvStyleDesc)
        toggleCornerGroup = findViewById(R.id.toggleCornerGroup)

        styleTileMap = mapOf(
            PillStyle.AUTO to findViewById(R.id.styleAuto),
            PillStyle.AURORA to findViewById(R.id.styleAurora),
            PillStyle.GLACIER to findViewById(R.id.styleGlacier),
            PillStyle.CYBER to findViewById(R.id.styleCyber),
            PillStyle.AMBER to findViewById(R.id.styleAmber),
            PillStyle.STEALTH to findViewById(R.id.styleStealth)
        )

        sliderWidth = findViewById(R.id.sliderWidth)
        tvWidthValue = findViewById(R.id.tvWidthValue)
        sliderThickness = findViewById(R.id.sliderThickness)
        tvThicknessValue = findViewById(R.id.tvThicknessValue)
        sliderBottomOffset = findViewById(R.id.sliderBottomOffset)
        tvBottomOffsetValue = findViewById(R.id.tvBottomOffsetValue)
        sliderOpacity = findViewById(R.id.sliderOpacity)
        tvOpacityValue = findViewById(R.id.tvOpacityValue)

        switchMusicRhythm = findViewById(R.id.switchMusicRhythm)
        layoutMusicSensitivity = findViewById(R.id.layoutMusicSensitivity)
        sliderMusicSensitivity = findViewById(R.id.sliderMusicSensitivity)
        tvMusicSensitivityValue = findViewById(R.id.tvMusicSensitivityValue)
        switchTouchGlow = findViewById(R.id.switchTouchGlow)
        switchOledProtection = findViewById(R.id.switchOledProtection)
        switchHideLandscape = findViewById(R.id.switchHideLandscape)
        switchHideIcon = findViewById(R.id.switchHideIcon)
        btnResetDefaults = findViewById(R.id.btnResetDefaults)
    }

    private fun applyEdgeToEdgeInsets() {
        val baseTop = contentContainer.paddingTop
        val baseBottom = contentContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(contentContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(
                top = baseTop + bars.top,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun setupStyleTiles() {
        val meta = mapOf(
            PillStyle.AUTO to Triple(R.drawable.bg_swatch_auto, "极简自适应", "深浅无感切换"),
            PillStyle.AURORA to Triple(R.drawable.bg_swatch_aurora, "极光流光", "动态极光流动"),
            PillStyle.GLACIER to Triple(R.drawable.bg_swatch_glacier, "冰川青蓝", "通透冷冽渐变"),
            PillStyle.CYBER to Triple(R.drawable.bg_swatch_cyber, "赛博霓虹", "霓虹撞色流光"),
            PillStyle.AMBER to Triple(R.drawable.bg_swatch_amber, "琥珀流金", "温暖流金微光"),
            PillStyle.STEALTH to Triple(R.drawable.bg_swatch_stealth, "隐形沉浸", "零干扰纯手势")
        )
        for ((style, card) in styleTileMap) {
            val (swatchRes, name, tag) = meta[style] ?: continue
            card.findViewById<View>(R.id.viewStyleSwatch).setBackgroundResource(swatchRes)
            card.findViewById<TextView>(R.id.tvStyleName).text = name
            card.findViewById<TextView>(R.id.tvStyleTag).text = tag
            card.setOnClickListener {
                updateConfig(currentConfig.copy(style = style), immediatePersist = true)
                previewLiquidNav.triggerTouchGlow(0.5f)
            }
        }
    }

    private fun setupListeners() {
        // Preview controls
        btnSimMusic.setOnClickListener {
            previewSimulatedMusic = !previewSimulatedMusic
            if (previewSimulatedMusic && !currentConfig.musicRhythmEnabled) {
                updateConfig(currentConfig.copy(musicRhythmEnabled = true), immediatePersist = true)
            }
            applySimulatedMusicUi()
        }

        btnToggleBackdrop.setOnClickListener {
            previewLightBackdrop = !previewLightBackdrop
            applyPreviewBackdrop(light = previewLightBackdrop, animate = true)
        }

        // Also allow tapping anywhere on the preview bezel screen to fire touch glow!
        previewScreenBackdrop.setOnClickListener {
            previewLiquidNav.triggerTouchGlow(0.5f)
        }

        // LSPosed / Root actions
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemUiScope(
                onApproved = {
                    showSnack("已授予 SystemUI 作用域，点击「重启 SystemUI」即可立即生效")
                    ServiceBridge.refreshConnectionState()
                },
                onFailed = { err ->
                    showSnack("申请失败：$err（可手动在 LSPosed 管理器勾选「系统界面」）")
                }
            )
        }

        btnRestartSystemUi.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("重启 SystemUI")
                .setMessage("将通过 Root 权限重启系统界面 (com.android.systemui)，屏幕会短暂黑屏约 1–2 秒并回到锁屏，不会影响后台应用。")
                .setPositiveButton("立即重启") { _, _ ->
                    lifecycleScope.launch {
                        val res = withContext(Dispatchers.IO) { RootBridge.restartSystemUi() }
                        res.onSuccess {
                            showSnack("正在重启 SystemUI...")
                        }.onFailure { err ->
                            showSnack("重启失败：${err.message}")
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }

        btnViewLogs.setOnClickListener {
            lifecycleScope.launch {
                val logs = withContext(Dispatchers.IO) { RootBridge.readLiquidNavLogcat() }
                showLogcatDialog(logs)
            }
        }

        // Switches
        switchEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(currentConfig.copy(enabled = checked), immediatePersist = true)
        }

        toggleCornerGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (bindingUi || !isChecked) return@addOnButtonCheckedListener
            val corner = if (checkedId == R.id.btnCornerRounded) CornerStyle.ROUNDED else CornerStyle.CAPSULE
            updateConfig(currentConfig.copy(cornerStyle = corner), immediatePersist = true)
        }

        // Geometry & Opacity Sliders (live preview + throttled live RemotePreferences push)
        sliderWidth.addOnChangeListener { _, value, fromUser ->
            if (bindingUi || !fromUser) return@addOnChangeListener
            updateConfig(currentConfig.copy(widthDp = value), immediatePersist = false)
        }
        sliderWidth.addOnSliderTouchListener(flushOnStopListener())

        sliderThickness.addOnChangeListener { _, value, fromUser ->
            if (bindingUi || !fromUser) return@addOnChangeListener
            updateConfig(currentConfig.copy(thicknessDp = value), immediatePersist = false)
        }
        sliderThickness.addOnSliderTouchListener(flushOnStopListener())

        sliderBottomOffset.addOnChangeListener { _, value, fromUser ->
            if (bindingUi || !fromUser) return@addOnChangeListener
            updateConfig(currentConfig.copy(bottomOffsetDp = value), immediatePersist = false)
        }
        sliderBottomOffset.addOnSliderTouchListener(flushOnStopListener())

        sliderOpacity.addOnChangeListener { _, value, fromUser ->
            if (bindingUi || !fromUser) return@addOnChangeListener
            updateConfig(currentConfig.copy(opacityPercent = value.roundToInt()), immediatePersist = false)
        }
        sliderOpacity.addOnSliderTouchListener(flushOnStopListener())

        // Dynamic Effects & Protection
        switchMusicRhythm.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(currentConfig.copy(musicRhythmEnabled = checked), immediatePersist = true)
            if (!checked && previewSimulatedMusic) {
                previewSimulatedMusic = false
                applySimulatedMusicUi()
            }
        }

        sliderMusicSensitivity.addOnChangeListener { _, value, fromUser ->
            if (bindingUi || !fromUser) return@addOnChangeListener
            updateConfig(currentConfig.copy(musicSensitivity = value.roundToInt()), immediatePersist = false)
        }
        sliderMusicSensitivity.addOnSliderTouchListener(flushOnStopListener())

        switchTouchGlow.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(currentConfig.copy(touchGlowEnabled = checked), immediatePersist = true)
            if (checked) {
                previewLiquidNav.triggerTouchGlow(0.5f)
            }
        }

        switchOledProtection.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(currentConfig.copy(oledBurnInProtection = checked), immediatePersist = true)
        }

        switchHideLandscape.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            updateConfig(currentConfig.copy(hideInLandscape = checked), immediatePersist = true)
        }

        switchHideIcon.setOnCheckedChangeListener { _, isChecked ->
            if (bindingUi) return@setOnCheckedChangeListener
            setLauncherIconHidden(isChecked)
            showSnack(
                if (isChecked) "已隐藏桌面图标，后续可从 LSPosed 管理器模块列表打开"
                else "已恢复桌面图标"
            )
        }

        btnResetDefaults.setOnClickListener {
            updateConfig(LiquidNavConfig.DEFAULT, immediatePersist = true)
            previewLiquidNav.triggerTouchGlow(0.5f)
            showSnack("已恢复默认灵动配置")
        }
    }

    private fun flushOnStopListener() = object : Slider.OnSliderTouchListener {
        override fun onStartTrackingTouch(slider: Slider) = Unit
        override fun onStopTrackingTouch(slider: Slider) {
            persistConfig(currentConfig, debounceMs = 0L)
        }
    }

    private fun updateConfig(newConfig: LiquidNavConfig, immediatePersist: Boolean) {
        val clean = newConfig.sanitized()
        currentConfig = clean
        bindConfigToUi(clean)
        persistConfig(clean, debounceMs = if (immediatePersist) 0L else 75L)
    }

    private fun persistConfig(config: LiquidNavConfig, debounceMs: Long) {
        saveJob?.cancel()
        saveJob = lifecycleScope.launch(Dispatchers.IO) {
            if (debounceMs > 0L) delay(debounceMs)
            ServiceBridge.saveConfig(config)
        }
    }

    private fun bindConfigToUi(config: LiquidNavConfig) {
        bindingUi = true
        try {
            switchEnabled.isChecked = config.enabled
            tvStyleDesc.text = "${config.style.displayName}：${config.style.subtitle}"

            val selectedStroke = ContextCompat.getColor(this, R.color.card_selected_stroke)
            val normalStroke = ContextCompat.getColor(this, R.color.card_stroke)
            val selectedBg = ContextCompat.getColor(this, R.color.card_selected_bg)
            val normalBg = ContextCompat.getColor(this, R.color.card_subtle_bg)
            val strokePxSelected = (2f * resources.displayMetrics.density).roundToInt()
            val strokePxNormal = (1.2f * resources.displayMetrics.density).roundToInt()

            for ((style, card) in styleTileMap) {
                val isSelected = style == config.style
                card.strokeColor = if (isSelected) selectedStroke else normalStroke
                card.strokeWidth = if (isSelected) strokePxSelected else strokePxNormal
                card.setCardBackgroundColor(if (isSelected) selectedBg else normalBg)
            }

            toggleCornerGroup.check(
                if (config.cornerStyle == CornerStyle.ROUNDED) R.id.btnCornerRounded else R.id.btnCornerCapsule
            )

            sliderWidth.value = snapToStep(config.widthDp, 60f, 220f, 2f)
            tvWidthValue.text = "${config.widthDp.roundToInt()} dp"

            sliderThickness.value = snapToStep(config.thicknessDp, 2.0f, 9.0f, 0.5f)
            tvThicknessValue.text = String.format(Locale.US, "%.1f dp", config.thicknessDp)

            sliderBottomOffset.value = snapToStep(config.bottomOffsetDp, 2f, 20f, 1f)
            tvBottomOffsetValue.text = "${config.bottomOffsetDp.roundToInt()} dp"

            sliderOpacity.value = snapToStep(config.opacityPercent.toFloat(), 0f, 100f, 2f)
            tvOpacityValue.text = if (config.opacityPercent == 0) "0% · 隐形沉浸" else "${config.opacityPercent}%"

            switchMusicRhythm.isChecked = config.musicRhythmEnabled
            sliderMusicSensitivity.value = snapToStep(config.musicSensitivity.toFloat(), 10f, 100f, 5f)
            tvMusicSensitivityValue.text = "${config.musicSensitivity}%"
            sliderMusicSensitivity.isEnabled = config.musicRhythmEnabled
            layoutMusicSensitivity.alpha = if (config.musicRhythmEnabled) 1f else 0.45f

            switchTouchGlow.isChecked = config.touchGlowEnabled
            switchOledProtection.isChecked = config.oledBurnInProtection
            switchHideLandscape.isChecked = config.hideInLandscape
            switchHideIcon.isChecked = isLauncherIconHidden()

            previewLiquidNav.setConfig(config)
            updatePreviewStateLabel()
        } finally {
            bindingUi = false
        }
    }

    private fun applySimulatedMusicUi() {
        previewLiquidNav.setSimulatedMusicActive(previewSimulatedMusic)
        tvPreviewMusicTag.visibility = if (previewSimulatedMusic) View.VISIBLE else View.GONE
        btnSimMusic.text = if (previewSimulatedMusic) "停止音乐律动模拟" else "模拟音乐播放律动"
        updatePreviewStateLabel()
    }

    private fun applyPreviewBackdrop(light: Boolean, animate: Boolean) {
        val targetBg = ContextCompat.getColor(
            this,
            if (light) R.color.preview_light_bg else R.color.preview_dark_bg
        )
        val startBg = ContextCompat.getColor(
            this,
            if (light) R.color.preview_dark_bg else R.color.preview_light_bg
        )
        val skeletonColor = ContextCompat.getColor(
            this,
            if (light) R.color.preview_light_skeleton else R.color.preview_dark_skeleton
        )

        val bgDrawable = (previewScreenBackdrop.background?.mutate() as? GradientDrawable)
        if (animate && bgDrawable != null) {
            backdropAnimator?.cancel()
            backdropAnimator = ValueAnimator.ofObject(ArgbEvaluator(), startBg, targetBg).apply {
                duration = 280L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    bgDrawable.setColor(anim.animatedValue as Int)
                }
                start()
            }
        } else {
            bgDrawable?.setColor(targetBg)
        }

        for (v in skeletonViews) {
            (v.background?.mutate() as? GradientDrawable)?.setColor(skeletonColor)
        }

        // Android SystemUI darkIntensity: 1f = light backdrop (dark pill), 0f = dark backdrop (light pill)
        val targetDarkIntensity = if (light) 1f else 0f
        if (animate) {
            previewLiquidNav.animateDarkIntensity(targetDarkIntensity)
        } else {
            previewLiquidNav.setDarkIntensity(targetDarkIntensity)
        }

        btnToggleBackdrop.text = if (light) "切换深色应用底色" else "切换浅色应用底色"
        updatePreviewStateLabel()
    }

    private fun updatePreviewStateLabel() {
        val backdropLabel = if (previewLightBackdrop) "浅色底色" else "深色底色"
        val styleLabel = if (!currentConfig.enabled) "已停用" else currentConfig.style.displayName
        val musicSuffix = if (previewSimulatedMusic) " · 律动" else ""
        tvPreviewState.text = "$backdropLabel · $styleLabel$musicSuffix"
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        renderStatusCard(state)
        currentConfig = ServiceBridge.loadConfig()
        bindConfigToUi(currentConfig)
    }

    private fun renderStatusCard(state: ServiceBridge.ConnectionState) {
        val okBg = ContextCompat.getColor(this, R.color.status_ok_bg)
        val okFg = ContextCompat.getColor(this, R.color.status_ok_fg)
        val warnBg = ContextCompat.getColor(this, R.color.status_warn_bg)
        val warnFg = ContextCompat.getColor(this, R.color.status_warn_fg)

        when {
            !state.bound -> {
                tvStatusBadge.text = "未激活"
                tvStatusBadge.setTextColor(warnFg)
                tvStatusBadge.backgroundTintList = ColorStateList.valueOf(warnBg)

                tvStatusTitle.text = "LSPosed API 102 服务未连接"
                tvStatusDetail.text =
                    "请在 LSPosed 管理器中启用「灵动小白条」并勾选「系统界面 (com.android.systemui)」，随后重启 SystemUI 即可实时生效。"
                btnRequestScope.visibility = View.VISIBLE
                btnRequestScope.isEnabled = false
                btnRequestScope.text = "等待 LSPosed 激活"
            }

            !state.hasSystemUiScope -> {
                tvStatusBadge.text = "缺少作用域"
                tvStatusBadge.setTextColor(warnFg)
                tvStatusBadge.backgroundTintList = ColorStateList.valueOf(warnBg)

                tvStatusTitle.text = "${state.frameworkName} ${state.frameworkVersion} · API ${state.apiVersion}"
                tvStatusDetail.text =
                    "LSPosed 服务已连接，但尚未勾选「系统界面 (com.android.systemui)」。点击下方按钮一键申请作用域。"
                btnRequestScope.visibility = View.VISIBLE
                btnRequestScope.isEnabled = true
                btnRequestScope.text = "授权 SystemUI 作用域"
            }

            else -> {
                tvStatusBadge.text = "已激活 · API ${state.apiVersion}"
                tvStatusBadge.setTextColor(okFg)
                tvStatusBadge.backgroundTintList = ColorStateList.valueOf(okBg)

                tvStatusTitle.text = "${state.frameworkName} ${state.frameworkVersion} · SystemUI 已就绪"
                tvStatusDetail.text =
                    "作用域 com.android.systemui 已授权，RemotePreferences 实时通道在线。滑块与风格切换将即刻同步到底部手势条。"
                btnRequestScope.visibility = View.GONE
            }
        }
    }

    private fun showLogcatDialog(logs: String) {
        val tv = TextView(this).apply {
            text = logs
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(44, 28, 44, 28)
        }
        val scroll = ScrollView(this).apply {
            addView(tv)
            post { fullScroll(View.FOCUS_DOWN) }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("LiquidNav 运行日志 (logcat -s LiquidNav)")
            .setView(scroll)
            .setPositiveButton("复制日志") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("LiquidNav Log", logs))
                showSnack("已复制运行日志")
            }
            .setNeutralButton("刷新") { _, _ ->
                lifecycleScope.launch {
                    val fresh = withContext(Dispatchers.IO) { RootBridge.readLiquidNavLogcat() }
                    showLogcatDialog(fresh)
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun snapToStep(value: Float, min: Float, max: Float, step: Float): Float {
        val clamped = value.coerceIn(min, max)
        val steps = ((clamped - min) / step).roundToInt()
        return (min + steps * step).coerceIn(min, max)
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(packageName, "$packageName.MainActivityLauncher")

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

    private fun showSnack(msg: String) {
        Snackbar.make(rootView, msg, Snackbar.LENGTH_SHORT).show()
    }
}
