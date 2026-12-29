package io.github.glassdock.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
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
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import io.github.glassdock.BuildConfig
import io.github.glassdock.R
import io.github.glassdock.model.GlassConfig
import io.github.glassdock.model.GlassPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    private lateinit var rootView: View
    private lateinit var contentContainer: View
    private lateinit var tvHeaderVersion: TextView

    // Live Preview Card
    private lateinit var glassDockPreview: GlassDockPreviewView
    private lateinit var tvPreviewSummary: TextView
    private lateinit var togglePreviewTheme: MaterialButtonToggleGroup

    // Status & Quick Actions Card
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var tvScopeLauncher: TextView
    private lateinit var tvScopeSystemUi: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnRestartLauncher: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton
    private lateinit var btnViewLogs: MaterialButton

    // Dock Glass Card
    private lateinit var switchDockEnabled: MaterialSwitch
    private lateinit var chipGroupPresets: ChipGroup
    private lateinit var chipPresetIos: Chip
    private lateinit var chipPresetAurora: Chip
    private lateinit var chipPresetObsidian: Chip
    private lateinit var chipPresetMinimal: Chip
    private lateinit var tvPresetDesc: TextView
    private lateinit var sliderCornerRadius: Slider
    private lateinit var tvCornerRadiusValue: TextView
    private lateinit var sliderLightAlpha: Slider
    private lateinit var tvLightAlphaValue: TextView
    private lateinit var sliderDarkAlpha: Slider
    private lateinit var tvDarkAlphaValue: TextView
    private lateinit var sliderHorizontalMargin: Slider
    private lateinit var tvHorizontalMarginValue: TextView
    private lateinit var sliderBottomMargin: Slider
    private lateinit var tvBottomMarginValue: TextView
    private lateinit var switchRimHighlight: MaterialSwitch
    private lateinit var switchElevation: MaterialSwitch

    // Desktop Clean Card
    private lateinit var switchHideLabels: MaterialSwitch
    private lateinit var switchHideDots: MaterialSwitch
    private lateinit var sliderIconScale: Slider
    private lateinit var tvIconScaleValue: TextView

    // SystemUI Card
    private lateinit var switchSystemUiEnabled: MaterialSwitch
    private lateinit var sliderNotifAlpha: Slider
    private lateinit var tvNotifAlphaValue: TextView
    private lateinit var switchNotifBorder: MaterialSwitch
    private lateinit var sliderScrimDim: Slider
    private lateinit var tvScrimDimValue: TextView

    // Module Card
    private lateinit var switchMasterEnabled: MaterialSwitch
    private lateinit var switchHideAppIcon: MaterialSwitch
    private lateinit var btnResetDefaults: MaterialButton

    private var config: GlassConfig = GlassConfig.DEFAULT
    private var previewDarkMode: Boolean = false
    private var bindingUi: Boolean = false

    private val saveHandler = Handler(Looper.getMainLooper())
    private var pendingSaveRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        previewDarkMode = isActivityDarkMode()

        bindViews()
        applyWindowInsets()
        setupListeners()

        config = ServiceBridge.readConfig()
        renderConfigToUi()
        ServiceBridge.addListener(this)
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshConnectionState()
        config = ServiceBridge.readConfig()
        renderConfigToUi()
    }

    override fun onDestroy() {
        pendingSaveRunnable?.let {
            saveHandler.removeCallbacks(it)
            ServiceBridge.saveConfig(config)
        }
        ServiceBridge.removeListener(this)
        super.onDestroy()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.rootCoordinator)
        contentContainer = findViewById(R.id.contentContainer)
        tvHeaderVersion = findViewById(R.id.tvHeaderVersion)
        tvHeaderVersion.text = "v${BuildConfig.VERSION_NAME}"

        glassDockPreview = findViewById(R.id.glassDockPreview)
        tvPreviewSummary = findViewById(R.id.tvPreviewSummary)
        togglePreviewTheme = findViewById(R.id.togglePreviewTheme)

        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusBadge = findViewById(R.id.tvStatusBadge)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        tvScopeLauncher = findViewById(R.id.tvScopeLauncher)
        tvScopeSystemUi = findViewById(R.id.tvScopeSystemUi)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnRestartLauncher = findViewById(R.id.btnRestartLauncher)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)
        btnViewLogs = findViewById(R.id.btnViewLogs)

        switchDockEnabled = findViewById(R.id.switchDockEnabled)
        chipGroupPresets = findViewById(R.id.chipGroupPresets)
        chipPresetIos = findViewById(R.id.chipPresetIos)
        chipPresetAurora = findViewById(R.id.chipPresetAurora)
        chipPresetObsidian = findViewById(R.id.chipPresetObsidian)
        chipPresetMinimal = findViewById(R.id.chipPresetMinimal)
        tvPresetDesc = findViewById(R.id.tvPresetDesc)

        sliderCornerRadius = findViewById(R.id.sliderCornerRadius)
        tvCornerRadiusValue = findViewById(R.id.tvCornerRadiusValue)
        sliderLightAlpha = findViewById(R.id.sliderLightAlpha)
        tvLightAlphaValue = findViewById(R.id.tvLightAlphaValue)
        sliderDarkAlpha = findViewById(R.id.sliderDarkAlpha)
        tvDarkAlphaValue = findViewById(R.id.tvDarkAlphaValue)
        sliderHorizontalMargin = findViewById(R.id.sliderHorizontalMargin)
        tvHorizontalMarginValue = findViewById(R.id.tvHorizontalMarginValue)
        sliderBottomMargin = findViewById(R.id.sliderBottomMargin)
        tvBottomMarginValue = findViewById(R.id.tvBottomMarginValue)
        switchRimHighlight = findViewById(R.id.switchRimHighlight)
        switchElevation = findViewById(R.id.switchElevation)

        switchHideLabels = findViewById(R.id.switchHideLabels)
        switchHideDots = findViewById(R.id.switchHideDots)
        sliderIconScale = findViewById(R.id.sliderIconScale)
        tvIconScaleValue = findViewById(R.id.tvIconScaleValue)

        switchSystemUiEnabled = findViewById(R.id.switchSystemUiEnabled)
        sliderNotifAlpha = findViewById(R.id.sliderNotifAlpha)
        tvNotifAlphaValue = findViewById(R.id.tvNotifAlphaValue)
        switchNotifBorder = findViewById(R.id.switchNotifBorder)
        sliderScrimDim = findViewById(R.id.sliderScrimDim)
        tvScrimDimValue = findViewById(R.id.tvScrimDimValue)

        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)
        switchHideAppIcon = findViewById(R.id.switchHideAppIcon)
        btnResetDefaults = findViewById(R.id.btnResetDefaults)
    }

    private fun applyWindowInsets() {
        val baseTop = contentContainer.paddingTop
        val baseBottom = contentContainer.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(contentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(top = baseTop + bars.top, bottom = baseBottom + bars.bottom)
            insets
        }
    }

    private fun setupListeners() {
        // Preview Light / Dark toggle pill
        togglePreviewTheme.check(if (previewDarkMode) R.id.btnPreviewDark else R.id.btnPreviewLight)
        togglePreviewTheme.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            previewDarkMode = (checkedId == R.id.btnPreviewDark)
            updatePreviewOnly()
        }

        // Dual scope request
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestMissingScopes(
                onApproved = { approved ->
                    showSnack("已授予作用域：${approved.joinToString("、")}，建议重启桌面与 SystemUI")
                    ServiceBridge.refreshConnectionState()
                },
                onFailed = { err ->
                    showSnack("申请失败：$err（可在 LSPosed 管理器手动勾选桌面与系统界面）")
                }
            )
        }

        // 1-tap Root restart Launcher
        btnRestartLauncher.setOnClickListener {
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { RootBridge.restartLauncher() }
                showSnack(
                    if (ok) "已重启 ColorOS 桌面（com.android.launcher）"
                    else "重启桌面失败：请在 Magisk / KernelSU / APatch 授予本应用 Root 权限"
                )
            }
        }

        // 1-tap Root restart SystemUI
        btnRestartSystemUi.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("重启 SystemUI？")
                .setMessage("系统状态栏与通知面板将短暂黑屏约 1–2 秒并自动重新加载，使新的 SystemUI 作用域立即生效。")
                .setNegativeButton("取消", null)
                .setPositiveButton("立即重启") { _, _ ->
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) { RootBridge.restartSystemUi() }
                        showSnack(
                            if (ok) "已发送 SystemUI 重启指令"
                            else "重启失败：请授予本应用 Root 权限"
                        )
                    }
                }
                .show()
        }

        // Logcat viewer (`su -c "logcat -d -s GlassDock"`)
        btnViewLogs.setOnClickListener {
            openLogcatDialog()
        }

        // Preset chips
        chipGroupPresets.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi) return@setOnCheckedStateChangeListener
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val preset = when (id) {
                R.id.chipPresetIos -> GlassPreset.IOS_FROST
                R.id.chipPresetAurora -> GlassPreset.COLOROS_AURORA
                R.id.chipPresetObsidian -> GlassPreset.MIDNIGHT_OBSIDIAN
                R.id.chipPresetMinimal -> GlassPreset.MINIMAL_OUTLINE
                else -> return@setOnCheckedStateChangeListener
            }
            config = config.withPreset(preset)
            renderConfigToUi()
            persistConfigNow()
            showSnack("已应用「${preset.displayName}」预设")
        }

        // Switches
        switchMasterEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(masterEnabled = checked)
            updatePreviewOnly()
            persistConfigNow()
        }

        switchDockEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(dockEnabled = checked)
            updatePreviewOnly()
            persistConfigNow()
        }

        switchRimHighlight.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(dockRimHighlightEnabled = checked)
            updatePreviewOnly()
            persistConfigNow()
        }

        switchElevation.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(dockElevationEnabled = checked)
            updatePreviewOnly()
            persistConfigNow()
        }

        switchHideLabels.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(hideDesktopIconLabels = checked)
            updatePreviewOnly()
            persistConfigNow()
        }

        switchHideDots.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(hidePageIndicator = checked)
            updatePreviewOnly()
            persistConfigNow()
        }

        switchSystemUiEnabled.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(systemUiEnabled = checked)
            persistConfigNow()
        }

        switchNotifBorder.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            config = config.copy(notificationGlassBorderEnabled = checked)
            persistConfigNow()
        }

        switchHideAppIcon.setOnCheckedChangeListener { _, checked ->
            if (bindingUi) return@setOnCheckedChangeListener
            setLauncherIconHidden(checked)
            showSnack(if (checked) "已隐藏桌面图标，可从 LSPosed 模块列表打开" else "已恢复桌面图标")
        }

        // Sliders with instant 60fps preview + debounced live RemotePreferences sync
        bindSlider(sliderCornerRadius) { v ->
            config = config.copy(dockCornerRadiusDp = v)
            tvCornerRadiusValue.text = "$v dp"
            updatePreviewOnly()
        }

        bindSlider(sliderLightAlpha) { v ->
            config = config.copy(dockLightAlphaPercent = v)
            tvLightAlphaValue.text = "$v%"
            if (previewDarkMode) {
                previewDarkMode = false
                togglePreviewTheme.check(R.id.btnPreviewLight)
            }
            updatePreviewOnly()
        }

        bindSlider(sliderDarkAlpha) { v ->
            config = config.copy(dockDarkAlphaPercent = v)
            tvDarkAlphaValue.text = "$v%"
            if (!previewDarkMode) {
                previewDarkMode = true
                togglePreviewTheme.check(R.id.btnPreviewDark)
            }
            updatePreviewOnly()
        }

        bindSlider(sliderHorizontalMargin) { v ->
            config = config.copy(dockHorizontalMarginDp = v)
            tvHorizontalMarginValue.text = "$v dp"
            updatePreviewOnly()
        }

        bindSlider(sliderBottomMargin) { v ->
            config = config.copy(dockBottomMarginDp = v)
            tvBottomMarginValue.text = "$v dp"
            updatePreviewOnly()
        }

        bindSlider(sliderIconScale) { v ->
            config = config.copy(desktopIconScalePercent = v)
            tvIconScaleValue.text = "$v%"
            updatePreviewOnly()
        }

        bindSlider(sliderNotifAlpha) { v ->
            config = config.copy(notificationCardAlphaPercent = v)
            tvNotifAlphaValue.text = "$v%"
        }

        bindSlider(sliderScrimDim) { v ->
            config = config.copy(shadeScrimDimPercent = v)
            tvScrimDimValue.text = "$v%"
        }

        btnResetDefaults.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("恢复默认参数？")
                .setMessage("所有毛玻璃 Dock、桌面净化及 SystemUI 参数将恢复为「iOS 灵动白雾」初始推荐配置。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复默认") { _, _ ->
                    config = GlassConfig.DEFAULT
                    renderConfigToUi()
                    persistConfigNow()
                    showSnack("已恢复默认参数并同步")
                }
                .show()
        }
    }

    private fun bindSlider(slider: Slider, onIntChanged: (Int) -> Unit) {
        slider.addOnChangeListener { _, value, fromUser ->
            if (bindingUi || !fromUser) return@addOnChangeListener
            onIntChanged(value.roundToInt())
            scheduleDebouncedSave()
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                persistConfigNow()
            }
        })
    }

    private fun scheduleDebouncedSave() {
        pendingSaveRunnable?.let { saveHandler.removeCallbacks(it) }
        val task = Runnable {
            pendingSaveRunnable = null
            ServiceBridge.saveConfig(config)
        }
        pendingSaveRunnable = task
        saveHandler.postDelayed(task, 140L)
    }

    private fun persistConfigNow() {
        pendingSaveRunnable?.let {
            saveHandler.removeCallbacks(it)
            pendingSaveRunnable = null
        }
        ServiceBridge.saveConfig(config)
    }

    private fun renderConfigToUi() {
        bindingUi = true
        try {
            val c = config.clamped()
            switchMasterEnabled.isChecked = c.masterEnabled
            switchDockEnabled.isChecked = c.dockEnabled

            val chipId = when (c.preset) {
                GlassPreset.IOS_FROST -> R.id.chipPresetIos
                GlassPreset.COLOROS_AURORA -> R.id.chipPresetAurora
                GlassPreset.MIDNIGHT_OBSIDIAN -> R.id.chipPresetObsidian
                GlassPreset.MINIMAL_OUTLINE -> R.id.chipPresetMinimal
            }
            chipGroupPresets.check(chipId)
            tvPresetDesc.text = c.preset.subtitle

            sliderCornerRadius.value = c.dockCornerRadiusDp.toFloat()
            tvCornerRadiusValue.text = "${c.dockCornerRadiusDp} dp"

            sliderLightAlpha.value = c.dockLightAlphaPercent.toFloat()
            tvLightAlphaValue.text = "${c.dockLightAlphaPercent}%"

            sliderDarkAlpha.value = c.dockDarkAlphaPercent.toFloat()
            tvDarkAlphaValue.text = "${c.dockDarkAlphaPercent}%"

            sliderHorizontalMargin.value = c.dockHorizontalMarginDp.toFloat()
            tvHorizontalMarginValue.text = "${c.dockHorizontalMarginDp} dp"

            sliderBottomMargin.value = c.dockBottomMarginDp.toFloat()
            tvBottomMarginValue.text = "${c.dockBottomMarginDp} dp"

            switchRimHighlight.isChecked = c.dockRimHighlightEnabled
            switchElevation.isChecked = c.dockElevationEnabled

            switchHideLabels.isChecked = c.hideDesktopIconLabels
            switchHideDots.isChecked = c.hidePageIndicator
            sliderIconScale.value = c.desktopIconScalePercent.toFloat()
            tvIconScaleValue.text = "${c.desktopIconScalePercent}%"

            switchSystemUiEnabled.isChecked = c.systemUiEnabled
            sliderNotifAlpha.value = c.notificationCardAlphaPercent.toFloat()
            tvNotifAlphaValue.text = "${c.notificationCardAlphaPercent}%"
            switchNotifBorder.isChecked = c.notificationGlassBorderEnabled
            sliderScrimDim.value = c.shadeScrimDimPercent.toFloat()
            tvScrimDimValue.text = "${c.shadeScrimDimPercent}%"

            switchHideAppIcon.isChecked = isLauncherIconHidden()
        } finally {
            bindingUi = false
        }
        updatePreviewOnly()
    }

    private fun updatePreviewOnly() {
        glassDockPreview.updatePreview(config, previewDarkMode)
        val modeLabel = if (previewDarkMode) "深色壁纸" else "日间壁纸"
        val activeAlpha = if (previewDarkMode) config.dockDarkAlphaPercent else config.dockLightAlphaPercent
        tvPreviewSummary.text = if (!config.masterEnabled || !config.dockEnabled) {
            "$modeLabel · 胶囊 Dock 已关闭（原生外观）"
        } else {
            "$modeLabel · ${config.preset.displayName} · 圆角 ${config.dockCornerRadiusDp}dp · 浓度 $activeAlpha%"
        }
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        if (!state.bound) {
            tvStatusTitle.text = "LSPosed 服务未连接"
            setPillStyle(tvStatusBadge, "未激活", ok = false)
            tvStatusDetail.text = "请在 LSPosed 管理器中启用 GlassDock 并勾选系统桌面与系统界面"
            setPillStyle(tvScopeLauncher, "桌面 · 待授权", ok = false)
            setPillStyle(tvScopeSystemUi, "SystemUI · 待授权", ok = false)
            btnRequestScope.visibility = View.GONE
            return
        }

        // Reload remote preferences once bound
        config = ServiceBridge.readConfig()
        renderConfigToUi()

        tvStatusTitle.text = "${state.frameworkName} ${state.frameworkVersion}"
        if (state.allScopesGranted) {
            setPillStyle(tvStatusBadge, "API ${state.apiVersion} 已就绪", ok = true)
            tvStatusDetail.text = "双作用域均已授权，调整下方参数将实时同步至桌面与 SystemUI"
            btnRequestScope.visibility = View.GONE
        } else {
            setPillStyle(tvStatusBadge, "API ${state.apiVersion} 缺作用域", ok = false)
            tvStatusDetail.text = "检测到尚未完全授权作用域，可点击下方按钮一键申请"
            btnRequestScope.visibility = View.VISIBLE
        }

        setPillStyle(
            tvScopeLauncher,
            if (state.hasLauncherScope) "✓ 桌面 (launcher)" else "✗ 桌面 · 未授权",
            ok = state.hasLauncherScope
        )
        setPillStyle(
            tvScopeSystemUi,
            if (state.hasSystemUiScope) "✓ SystemUI" else "✗ SystemUI · 未授权",
            ok = state.hasSystemUiScope
        )
    }

    private fun setPillStyle(tv: TextView, text: String, ok: Boolean) {
        tv.text = text
        val bgRes = if (ok) R.color.status_ok_bg else R.color.status_warn_bg
        val fgRes = if (ok) R.color.status_ok_fg else R.color.status_warn_fg
        tv.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        tv.setTextColor(ContextCompat.getColor(this, fgRes))
    }

    private fun openLogcatDialog() {
        lifecycleScope.launch {
            val logs = withContext(Dispatchers.IO) { RootBridge.readGlassDockLogcat() }
            val tv = TextView(this@MainActivity).apply {
                text = logs
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                val p = (16 * resources.displayMetrics.density).roundToInt()
                setPadding(p, p, p, p)
            }
            val scroll = ScrollView(this@MainActivity).apply {
                addView(tv)
                post { fullScroll(View.FOCUS_DOWN) }
            }
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("GlassDock 运行日志 (logcat -s GlassDock)")
                .setView(scroll)
                .setNeutralButton("复制日志") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("GlassDock Logs", logs))
                    showSnack("日志已复制到剪贴板")
                }
                .setNegativeButton("清空缓存") { _, _ ->
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) { RootBridge.clearLogcat() }
                        showSnack(if (ok) "已清空 Logcat 缓冲区" else "清空失败（需要 Root 权限）")
                    }
                }
                .setPositiveButton("关闭", null)
                .show()
        }
    }

    private fun isActivityDarkMode(): Boolean {
        return (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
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

    private fun showSnack(msg: String) {
        Snackbar.make(rootView, msg, Snackbar.LENGTH_SHORT).show()
    }
}
