package io.github.netpulse.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import io.github.netpulse.BuildConfig
import io.github.netpulse.R
import io.github.netpulse.bridge.RootBridge
import io.github.netpulse.bridge.ServiceBridge
import io.github.netpulse.model.BarPosition
import io.github.netpulse.model.DisplayMode
import io.github.netpulse.model.NetPulseConfig
import io.github.netpulse.model.PeakTier
import io.github.netpulse.model.PreviewSpeedMapper
import io.github.netpulse.model.SpeedFormatter
import io.github.netpulse.view.NetSpeedView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive Material 3 configuration & live status bar preview dashboard for NetPulse.
 */
class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var config: NetPulseConfig = NetPulseConfig.DEFAULT
    private var isUpdatingUi: Boolean = false
    private var previewDarkBar: Boolean = true
    private var simulatedDownloadBps: Long = 2_516_582L // ~2.40 MB/s initial vibrant demo

    // Status banner
    private lateinit var rootCoordinator: View
    private lateinit var cardStatus: MaterialCardView
    private lateinit var ivStatusIcon: ImageView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton

    // Live preview
    private lateinit var toggleBarTheme: MaterialButtonToggleGroup
    private lateinit var previewStatusBar: LinearLayout
    private lateinit var tvMockClock: TextView
    private lateinit var ivMockWifi: ImageView
    private lateinit var ivMockSignal: ImageView
    private lateinit var ivMockBattery: ImageView
    private lateinit var tvMockBattery: TextView
    private lateinit var slotLeft: FrameLayout
    private lateinit var slotCenterRight: FrameLayout
    private lateinit var slotRight: FrameLayout
    private lateinit var previewSpeedView: NetSpeedView
    private lateinit var tvTierBadge: TextView
    private lateinit var tvSimulatedReadout: TextView
    private lateinit var sliderSimSpeed: Slider

    // Controls
    private lateinit var switchMaster: MaterialSwitch
    private lateinit var toggleDisplayMode: MaterialButtonToggleGroup
    private lateinit var toggleBarPosition: MaterialButtonToggleGroup
    private lateinit var toggleRefresh: MaterialButtonToggleGroup
    private lateinit var toggleThreshold: MaterialButtonToggleGroup

    private lateinit var tvFontSizeValue: TextView
    private lateinit var sliderFontSize: Slider
    private lateinit var tvMarginValue: TextView
    private lateinit var sliderMargin: Slider

    private lateinit var switchPeakColor: MaterialSwitch
    private lateinit var switchBoldText: MaterialSwitch
    private lateinit var switchShowArrows: MaterialSwitch
    private lateinit var rowSwapLines: View
    private lateinit var switchSwapLines: MaterialSwitch
    private lateinit var switchHideSystemSpeed: MaterialSwitch
    private lateinit var switchHideLauncherIcon: MaterialSwitch

    private lateinit var btnResetDefaults: MaterialButton
    private lateinit var tvFooterVersion: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupEdgeToEdgeInsets()
        setupPreviewEngine()
        setupListeners()

        config = ServiceBridge.currentConfig(this)
        renderConfigToUi(config)
        applySimulatedSpeed(simulatedDownloadBps, syncSlider = true)

        tvFooterVersion.text = getString(R.string.footer_version, BuildConfig.VERSION_NAME)

        observeBridgeFlows()
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshScopeStatus()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun bindViews() {
        rootCoordinator = findViewById(R.id.rootCoordinator)
        cardStatus = findViewById(R.id.cardStatus)
        ivStatusIcon = findViewById(R.id.ivStatusIcon)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)

        toggleBarTheme = findViewById(R.id.toggleBarTheme)
        previewStatusBar = findViewById(R.id.previewStatusBar)
        tvMockClock = findViewById(R.id.tvMockClock)
        ivMockWifi = findViewById(R.id.ivMockWifi)
        ivMockSignal = findViewById(R.id.ivMockSignal)
        ivMockBattery = findViewById(R.id.ivMockBattery)
        tvMockBattery = findViewById(R.id.tvMockBattery)
        slotLeft = findViewById(R.id.slotLeft)
        slotCenterRight = findViewById(R.id.slotCenterRight)
        slotRight = findViewById(R.id.slotRight)
        previewSpeedView = findViewById(R.id.previewSpeedView)
        tvTierBadge = findViewById(R.id.tvTierBadge)
        tvSimulatedReadout = findViewById(R.id.tvSimulatedReadout)
        sliderSimSpeed = findViewById(R.id.sliderSimSpeed)

        switchMaster = findViewById(R.id.switchMaster)
        toggleDisplayMode = findViewById(R.id.toggleDisplayMode)
        toggleBarPosition = findViewById(R.id.toggleBarPosition)
        toggleRefresh = findViewById(R.id.toggleRefresh)
        toggleThreshold = findViewById(R.id.toggleThreshold)

        tvFontSizeValue = findViewById(R.id.tvFontSizeValue)
        sliderFontSize = findViewById(R.id.sliderFontSize)
        tvMarginValue = findViewById(R.id.tvMarginValue)
        sliderMargin = findViewById(R.id.sliderMargin)

        switchPeakColor = findViewById(R.id.switchPeakColor)
        switchBoldText = findViewById(R.id.switchBoldText)
        switchShowArrows = findViewById(R.id.switchShowArrows)
        rowSwapLines = findViewById(R.id.rowSwapLines)
        switchSwapLines = findViewById(R.id.switchSwapLines)
        switchHideSystemSpeed = findViewById(R.id.switchHideSystemSpeed)
        switchHideLauncherIcon = findViewById(R.id.switchHideLauncherIcon)

        btnResetDefaults = findViewById(R.id.btnResetDefaults)
        tvFooterVersion = findViewById(R.id.tvFooterVersion)
    }

    private fun setupEdgeToEdgeInsets() {
        val appBar = findViewById<View>(R.id.appBarLayout)
        val scrollView = findViewById<View>(R.id.scrollView)
        val baseScrollBottom = scrollView.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(rootCoordinator) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            appBar.updatePadding(top = bars.top)
            scrollView.updatePadding(bottom = baseScrollBottom + bars.bottom)
            insets
        }
    }

    private fun setupPreviewEngine() {
        previewSpeedView.setLivePolling(false)
        previewSpeedView.setCollapseOnAutoHide(false)
        applyPreviewBarTheme(isDark = true)
    }

    private fun observeBridgeFlows() {
        uiScope.launch {
            ServiceBridge.status.collectLatest { status ->
                renderServiceStatus(status)
            }
        }
        uiScope.launch {
            ServiceBridge.config.collectLatest { latest ->
                if (latest != config) {
                    config = latest
                    renderConfigToUi(latest)
                }
            }
        }
    }

    private fun setupListeners() {
        // Scope request & SystemUI restart
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemUiScope { approved, detail ->
                runOnUiThread {
                    val msg = if (approved) {
                        getString(R.string.toast_scope_approved)
                    } else {
                        getString(R.string.toast_scope_failed, detail.orEmpty())
                    }
                    Snackbar.make(rootCoordinator, msg, Snackbar.LENGTH_SHORT).show()
                }
            }
        }

        btnRestartSystemUi.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_restart_title)
                .setMessage(R.string.dialog_restart_msg)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                    uiScope.launch {
                        val res = RootBridge.restartSystemUi()
                        val msg = if (res.success) {
                            getString(R.string.toast_restart_ok)
                        } else {
                            getString(R.string.toast_restart_fail, res.output)
                        }
                        Snackbar.make(rootCoordinator, msg, Snackbar.LENGTH_LONG).show()
                    }
                }
                .show()
        }

        // Preview bar dark/light backdrop toggle
        toggleBarTheme.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            applyPreviewBarTheme(isDark = (checkedId == R.id.btnBarDark))
        }

        // Speed simulator slider (0 KB/s .. 85 MB/s logarithmic)
        sliderSimSpeed.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val dlBps = PreviewSpeedMapper.sliderToDownloadBps(value.roundToInt())
            applySimulatedSpeed(dlBps, syncSlider = false)
        }

        // Quick preset chips
        findViewById<Chip>(R.id.chipPresetIdle).setOnClickListener {
            applySimulatedSpeed(0L, syncSlider = true)
        }
        findViewById<Chip>(R.id.chipPresetLow).setOnClickListener {
            applySimulatedSpeed(5L * SpeedFormatter.ONE_KB, syncSlider = true)
        }
        findViewById<Chip>(R.id.chipPresetFast).setOnClickListener {
            applySimulatedSpeed((2.4 * SpeedFormatter.ONE_MB).toLong(), syncSlider = true)
        }
        findViewById<Chip>(R.id.chipPresetUltra).setOnClickListener {
            applySimulatedSpeed(45L * SpeedFormatter.ONE_MB, syncSlider = true)
        }
        findViewById<Chip>(R.id.chipPresetMax).setOnClickListener {
            applySimulatedSpeed(PreviewSpeedMapper.MAX_DOWNLOAD_BPS, syncSlider = true)
        }

        // Master switch
        switchMaster.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) updateConfig { it.copy(enabled = checked) }
        }

        // Display mode
        toggleDisplayMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            val mode = if (checkedId == R.id.btnModeSingle) DisplayMode.SINGLE else DisplayMode.DUAL
            updateConfig { it.copy(displayMode = mode) }
        }

        // Status bar position
        toggleBarPosition.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            val pos = when (checkedId) {
                R.id.btnPosLeft -> BarPosition.LEFT
                R.id.btnPosCenterRight -> BarPosition.CENTER_RIGHT
                else -> BarPosition.RIGHT
            }
            updateConfig { it.copy(position = pos) }
        }

        // Refresh interval
        toggleRefresh.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            val ms = when (checkedId) {
                R.id.btnRefreshFast -> NetPulseConfig.REFRESH_FAST_MS
                R.id.btnRefreshEco -> NetPulseConfig.REFRESH_ECO_MS
                else -> NetPulseConfig.REFRESH_NORMAL_MS
            }
            updateConfig { it.copy(refreshIntervalMs = ms) }
        }

        // Auto-hide threshold
        toggleThreshold.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isUpdatingUi || !isChecked) return@addOnButtonCheckedListener
            val threshold = when (checkedId) {
                R.id.btnThreshold1k -> NetPulseConfig.THRESHOLD_1KB
                R.id.btnThreshold10k -> NetPulseConfig.THRESHOLD_10KB
                else -> NetPulseConfig.THRESHOLD_ALWAYS_SHOW
            }
            updateConfig { it.copy(hideThresholdBps = threshold) }
        }

        // Font size slider
        sliderFontSize.addOnChangeListener { _, value, fromUser ->
            tvFontSizeValue.text = String.format(Locale.US, getString(R.string.value_sp_fmt), value)
            if (fromUser && !isUpdatingUi) {
                updateConfig { it.copy(fontSizeSp = value) }
            }
        }

        // Margin slider
        sliderMargin.addOnChangeListener { _, value, fromUser ->
            val dp = value.roundToInt()
            tvMarginValue.text = String.format(Locale.US, getString(R.string.value_dp_fmt), dp)
            if (fromUser && !isUpdatingUi) {
                updateConfig { it.copy(horizontalMarginDp = dp) }
            }
        }

        // Style toggles
        switchPeakColor.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) updateConfig { it.copy(peakColorEnabled = checked) }
        }
        switchBoldText.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) updateConfig { it.copy(boldText = checked) }
        }
        switchShowArrows.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) updateConfig { it.copy(showArrows = checked) }
        }
        switchSwapLines.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) updateConfig { it.copy(swapLines = checked) }
        }
        switchHideSystemSpeed.setOnCheckedChangeListener { _, checked ->
            if (!isUpdatingUi) updateConfig { it.copy(hideSystemSpeed = checked) }
        }
        switchHideLauncherIcon.setOnCheckedChangeListener { _, hide ->
            if (!isUpdatingUi) {
                ServiceBridge.setLauncherIconEnabled(this, enabled = !hide)
            }
        }

        // Reset defaults
        btnResetDefaults.setOnClickListener {
            ServiceBridge.resetConfig(this)
            config = NetPulseConfig.DEFAULT
            renderConfigToUi(config)
            Snackbar.make(rootCoordinator, R.string.toast_reset_done, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun updateConfig(transform: (NetPulseConfig) -> NetPulseConfig) {
        val next = transform(config).sanitized()
        config = next
        ServiceBridge.saveConfig(this, next)
        applyConfigToPreview(next)
        updateDualOnlyControls(next)
    }

    private fun renderConfigToUi(cfg: NetPulseConfig) {
        isUpdatingUi = true
        try {
            switchMaster.isChecked = cfg.enabled

            toggleDisplayMode.check(
                if (cfg.displayMode == DisplayMode.SINGLE) R.id.btnModeSingle else R.id.btnModeDual
            )
            toggleBarPosition.check(
                when (cfg.position) {
                    BarPosition.LEFT -> R.id.btnPosLeft
                    BarPosition.CENTER_RIGHT -> R.id.btnPosCenterRight
                    BarPosition.RIGHT -> R.id.btnPosRight
                }
            )
            toggleRefresh.check(
                when (cfg.refreshIntervalMs) {
                    NetPulseConfig.REFRESH_FAST_MS -> R.id.btnRefreshFast
                    NetPulseConfig.REFRESH_ECO_MS -> R.id.btnRefreshEco
                    else -> R.id.btnRefreshNormal
                }
            )
            toggleThreshold.check(
                when (cfg.hideThresholdBps) {
                    NetPulseConfig.THRESHOLD_1KB -> R.id.btnThreshold1k
                    NetPulseConfig.THRESHOLD_10KB -> R.id.btnThreshold10k
                    else -> R.id.btnThresholdAlways
                }
            )

            val snappedFont = ((cfg.fontSizeSp * 2f).roundToInt() / 2f).coerceIn(
                NetPulseConfig.MIN_FONT_SIZE_SP,
                NetPulseConfig.MAX_FONT_SIZE_SP
            )
            sliderFontSize.value = snappedFont
            tvFontSizeValue.text = String.format(Locale.US, getString(R.string.value_sp_fmt), snappedFont)

            sliderMargin.value = cfg.horizontalMarginDp.toFloat().coerceIn(
                NetPulseConfig.MIN_MARGIN_DP.toFloat(),
                NetPulseConfig.MAX_MARGIN_DP.toFloat()
            )
            tvMarginValue.text = String.format(Locale.US, getString(R.string.value_dp_fmt), cfg.horizontalMarginDp)

            switchPeakColor.isChecked = cfg.peakColorEnabled
            switchBoldText.isChecked = cfg.boldText
            switchShowArrows.isChecked = cfg.showArrows
            switchSwapLines.isChecked = cfg.swapLines
            switchHideSystemSpeed.isChecked = cfg.hideSystemSpeed
            switchHideLauncherIcon.isChecked = !ServiceBridge.isLauncherIconEnabled(this)

            updateDualOnlyControls(cfg)
            applyConfigToPreview(cfg)
        } finally {
            isUpdatingUi = false
        }
    }

    private fun updateDualOnlyControls(cfg: NetPulseConfig) {
        val dual = (cfg.displayMode == DisplayMode.DUAL)
        switchSwapLines.isEnabled = dual
        rowSwapLines.alpha = if (dual) 1.0f else 0.48f
    }

    private fun applyConfigToPreview(cfg: NetPulseConfig) {
        mountPreviewIntoSlot(cfg.position)
        previewSpeedView.applyConfig(cfg)
        refreshTelemetryBadges()
    }

    private fun mountPreviewIntoSlot(position: BarPosition) {
        val targetSlot = when (position) {
            BarPosition.LEFT -> slotLeft
            BarPosition.CENTER_RIGHT -> slotCenterRight
            BarPosition.RIGHT -> slotRight
        }
        if (previewSpeedView.parent === targetSlot) return
        (previewSpeedView.parent as? ViewGroup)?.removeView(previewSpeedView)
        targetSlot.addView(
            previewSpeedView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL
            )
        )
    }

    private fun applyPreviewBarTheme(isDark: Boolean) {
        previewDarkBar = isDark
        previewStatusBar.setBackgroundResource(
            if (isDark) R.drawable.bg_status_bar_dark else R.drawable.bg_status_bar_light
        )
        val iconColor = if (isDark) Color.WHITE else 0xFF0F172A.toInt()
        tvMockClock.setTextColor(iconColor)
        tvMockBattery.setTextColor(iconColor)
        val tintList = ColorStateList.valueOf(iconColor)
        ivMockWifi.imageTintList = tintList
        ivMockSignal.imageTintList = tintList
        ivMockBattery.imageTintList = tintList
        previewSpeedView.setIconTint(iconColor)
        refreshTelemetryBadges()
    }

    private fun applySimulatedSpeed(downloadBps: Long, syncSlider: Boolean) {
        simulatedDownloadBps = downloadBps.coerceIn(0L, PreviewSpeedMapper.MAX_DOWNLOAD_BPS)
        val uploadBps = PreviewSpeedMapper.pairedUploadBps(simulatedDownloadBps)
        if (syncSlider) {
            val targetProgress = PreviewSpeedMapper.downloadBpsToSlider(simulatedDownloadBps).toFloat()
            if (sliderSimSpeed.value != targetProgress) {
                sliderSimSpeed.value = targetProgress
            }
        }
        previewSpeedView.setSimulatedSpeed(downloadBps = simulatedDownloadBps, uploadBps = uploadBps)
        refreshTelemetryBadges()
    }

    private fun refreshTelemetryBadges() {
        val uploadBps = PreviewSpeedMapper.pairedUploadBps(simulatedDownloadBps)
        val dlStr = SpeedFormatter.formatSpeed(simulatedDownloadBps)
        val ulStr = SpeedFormatter.formatSpeed(uploadBps)
        tvSimulatedReadout.text = "${SpeedFormatter.ARROW_DOWN} $dlStr    ${SpeedFormatter.ARROW_UP} $ulStr"

        val autoHidden = SpeedFormatter.shouldHide(simulatedDownloadBps, uploadBps, config.hideThresholdBps)
        val dominantBps = if (config.displayMode == DisplayMode.SINGLE) {
            SpeedFormatter.safeTotalBps(simulatedDownloadBps, uploadBps)
        } else {
            maxOf(simulatedDownloadBps, uploadBps)
        }
        val tier = SpeedFormatter.evaluatePeakTier(dominantBps, config.peakColorEnabled)

        when {
            !config.enabled -> {
                tvTierBadge.setText(R.string.preview_disabled_badge)
                tvTierBadge.setTextColor(ContextCompat.getColor(this, R.color.np_text_secondary))
            }
            autoHidden -> {
                tvTierBadge.setText(R.string.preview_autohide_badge)
                tvTierBadge.setTextColor(ContextCompat.getColor(this, R.color.np_status_warn_fg))
            }
            tier == PeakTier.ULTRA -> {
                tvTierBadge.setText(R.string.preview_tier_ultra)
                tvTierBadge.setTextColor(ContextCompat.getColor(this, R.color.np_peak_ultra))
            }
            tier == PeakTier.FAST -> {
                tvTierBadge.setText(R.string.preview_tier_fast)
                tvTierBadge.setTextColor(ContextCompat.getColor(this, R.color.np_peak_fast))
            }
            else -> {
                tvTierBadge.setText(R.string.preview_tier_normal)
                tvTierBadge.setTextColor(ContextCompat.getColor(this, R.color.np_text_secondary))
            }
        }
    }

    private fun renderServiceStatus(status: ServiceBridge.ServiceStatus) {
        when {
            status.isBound && status.isSystemUiInScope -> {
                cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.np_status_active_bg))
                val fg = ContextCompat.getColor(this, R.color.np_status_active_fg)
                ivStatusIcon.setImageResource(R.drawable.ic_status_active)
                ivStatusIcon.imageTintList = ColorStateList.valueOf(fg)
                tvStatusTitle.setText(R.string.status_active_title)
                tvStatusTitle.setTextColor(fg)
                tvStatusDetail.text = getString(
                    R.string.status_active_detail,
                    status.frameworkName.ifBlank { "LSPosed" },
                    status.frameworkVersion,
                    status.apiVersion
                )
                btnRequestScope.visibility = View.GONE
            }

            status.isBound -> {
                cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.np_status_warn_bg))
                val fg = ContextCompat.getColor(this, R.color.np_status_warn_fg)
                ivStatusIcon.setImageResource(R.drawable.ic_status_warn)
                ivStatusIcon.imageTintList = ColorStateList.valueOf(fg)
                tvStatusTitle.setText(R.string.status_scope_missing_title)
                tvStatusTitle.setTextColor(fg)
                tvStatusDetail.text = getString(
                    R.string.status_scope_missing_detail,
                    status.frameworkName.ifBlank { "LSPosed" },
                    status.apiVersion
                )
                btnRequestScope.visibility = View.VISIBLE
            }

            else -> {
                cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.np_status_inactive_bg))
                val fg = ContextCompat.getColor(this, R.color.np_status_inactive_fg)
                ivStatusIcon.setImageResource(R.drawable.ic_status_warn)
                ivStatusIcon.imageTintList = ColorStateList.valueOf(fg)
                tvStatusTitle.setText(R.string.status_inactive_title)
                tvStatusTitle.setTextColor(ContextCompat.getColor(this, R.color.np_text_primary))
                tvStatusDetail.setText(R.string.status_inactive_detail)
                btnRequestScope.visibility = View.GONE
            }
        }
    }
}
