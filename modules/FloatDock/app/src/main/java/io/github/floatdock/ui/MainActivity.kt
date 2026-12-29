package io.github.floatdock.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import io.github.floatdock.BuildConfig
import io.github.floatdock.R
import io.github.floatdock.RootBridge
import io.github.floatdock.ServiceBridge
import io.github.floatdock.model.DockAction
import io.github.floatdock.model.FloatDockConfig
import io.github.floatdock.model.GlassStyle
import io.github.floatdock.model.PieWheelMath
import io.github.floatdock.model.TriggerSide
import io.github.floatdock.render.PieWheelView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Main companion configuration & live interactive sandbox screen for FloatDock (单手快捷轮盘).
 */
class MainActivity : AppCompatActivity() {

    private data class SlotViewHolder(
        val card: MaterialCardView,
        val indexBadge: TextView,
        val shortLabel: TextView,
        val title: TextView,
        val iconView: ActionIconView
    )

    private lateinit var rootCoordinator: CoordinatorLayout
    private lateinit var mainScrollView: NestedScrollView
    private lateinit var contentContainer: LinearLayout

    // Header & master toggle
    private lateinit var tvMasterSubtitle: TextView
    private lateinit var switchMasterEnabled: MaterialSwitch

    // LSPosed service status card
    private lateinit var cardServiceStatus: MaterialCardView
    private lateinit var viewStatusDot: View
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var chipScopeStatus: TextView
    private lateinit var chipTargetStatus: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnRestartSystemUi: MaterialButton
    private lateinit var btnRefreshStatus: MaterialButton

    // Interactive pie-wheel sandbox card
    private lateinit var tvSandboxStatus: TextView
    private lateinit var sandboxLayout: PieWheelSandboxLayout
    private lateinit var sandboxPieWheel: PieWheelView

    // 6-slot action editor
    private lateinit var btnResetSlots: MaterialButton
    private lateinit var slotGridContainer: LinearLayout
    private val slotHolders = mutableListOf<SlotViewHolder>()

    // Trigger edge & handle geometry
    private lateinit var toggleTriggerSide: MaterialButtonToggleGroup
    private lateinit var btnSideLeft: MaterialButton
    private lateinit var btnSideRight: MaterialButton
    private lateinit var btnSideBoth: MaterialButton
    private lateinit var tvHandleWidthValue: TextView
    private lateinit var sliderHandleWidth: Slider
    private lateinit var tvHandleHeightValue: TextView
    private lateinit var sliderHandleHeight: Slider
    private lateinit var tvVerticalPosValue: TextView
    private lateinit var sliderVerticalPos: Slider
    private lateinit var tvHandleAlphaValue: TextView
    private lateinit var sliderHandleAlpha: Slider

    // Wheel appearance & behavior
    private lateinit var tvWheelRadiusValue: TextView
    private lateinit var sliderWheelRadius: Slider
    private lateinit var toggleGlassStyle: MaterialButtonToggleGroup
    private lateinit var btnGlassAuto: MaterialButton
    private lateinit var btnGlassDark: MaterialButton
    private lateinit var btnGlassLight: MaterialButton
    private lateinit var switchHaptic: MaterialSwitch
    private lateinit var switchHideLandscape: MaterialSwitch

    // Footer
    private lateinit var btnResetAll: MaterialButton
    private lateinit var tvFooterVersion: TextView

    private var currentConfig: FloatDockConfig = FloatDockConfig()
    private var isBindingConfig: Boolean = false
    private var isTrackingSlider: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        bindViews()
        applyEdgeToEdgeInsets()
        buildSlotGrid()
        setupSandbox()
        setupControls()
        observeState()

        tvFooterVersion.text = getString(R.string.footer_format, BuildConfig.VERSION_NAME)
        applyConfigToUi(ServiceBridge.getCurrentConfig())
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshStatus()
    }

    private fun bindViews() {
        rootCoordinator = findViewById(R.id.rootCoordinator)
        mainScrollView = findViewById(R.id.mainScrollView)
        contentContainer = findViewById(R.id.contentContainer)

        tvMasterSubtitle = findViewById(R.id.tvMasterSubtitle)
        switchMasterEnabled = findViewById(R.id.switchMasterEnabled)

        cardServiceStatus = findViewById(R.id.cardServiceStatus)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        chipScopeStatus = findViewById(R.id.chipScopeStatus)
        chipTargetStatus = findViewById(R.id.chipTargetStatus)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnRestartSystemUi = findViewById(R.id.btnRestartSystemUi)
        btnRefreshStatus = findViewById(R.id.btnRefreshStatus)

        tvSandboxStatus = findViewById(R.id.tvSandboxStatus)
        sandboxLayout = findViewById(R.id.sandboxLayout)
        sandboxPieWheel = findViewById(R.id.sandboxPieWheel)

        btnResetSlots = findViewById(R.id.btnResetSlots)
        slotGridContainer = findViewById(R.id.slotGridContainer)

        toggleTriggerSide = findViewById(R.id.toggleTriggerSide)
        btnSideLeft = findViewById(R.id.btnSideLeft)
        btnSideRight = findViewById(R.id.btnSideRight)
        btnSideBoth = findViewById(R.id.btnSideBoth)
        tvHandleWidthValue = findViewById(R.id.tvHandleWidthValue)
        sliderHandleWidth = findViewById(R.id.sliderHandleWidth)
        tvHandleHeightValue = findViewById(R.id.tvHandleHeightValue)
        sliderHandleHeight = findViewById(R.id.sliderHandleHeight)
        tvVerticalPosValue = findViewById(R.id.tvVerticalPosValue)
        sliderVerticalPos = findViewById(R.id.sliderVerticalPos)
        tvHandleAlphaValue = findViewById(R.id.tvHandleAlphaValue)
        sliderHandleAlpha = findViewById(R.id.sliderHandleAlpha)

        tvWheelRadiusValue = findViewById(R.id.tvWheelRadiusValue)
        sliderWheelRadius = findViewById(R.id.sliderWheelRadius)
        toggleGlassStyle = findViewById(R.id.toggleGlassStyle)
        btnGlassAuto = findViewById(R.id.btnGlassAuto)
        btnGlassDark = findViewById(R.id.btnGlassDark)
        btnGlassLight = findViewById(R.id.btnGlassLight)
        switchHaptic = findViewById(R.id.switchHaptic)
        switchHideLandscape = findViewById(R.id.switchHideLandscape)

        btnResetAll = findViewById(R.id.btnResetAll)
        tvFooterVersion = findViewById(R.id.tvFooterVersion)
    }

    private fun applyEdgeToEdgeInsets() {
        val baseTop = contentContainer.paddingTop
        val baseBottom = contentContainer.paddingBottom
        val baseLeft = contentContainer.paddingLeft
        val baseRight = contentContainer.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(contentContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = baseLeft + bars.left,
                top = baseTop + bars.top,
                right = baseRight + bars.right,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }

    private fun buildSlotGrid() {
        slotGridContainer.removeAllViews()
        slotHolders.clear()
        val inflater = LayoutInflater.from(this)
        val gapPx = (8 * resources.displayMetrics.density).toInt()
        val rowCount = DockAction.SLOT_COUNT / 2

        for (row in 0 until rowCount) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (row < rowCount - 1) bottomMargin = gapPx
                }
            }

            for (col in 0 until 2) {
                val slotIndex = row * 2 + col
                val cardView = inflater.inflate(R.layout.item_dock_slot, rowLayout, false) as MaterialCardView
                val lp = cardView.layoutParams as LinearLayout.LayoutParams
                if (col == 0) lp.marginEnd = gapPx / 2 else lp.marginStart = gapPx / 2
                cardView.layoutParams = lp

                val holder = SlotViewHolder(
                    card = cardView,
                    indexBadge = cardView.findViewById(R.id.tvSlotIndex),
                    shortLabel = cardView.findViewById(R.id.tvSlotShortLabel),
                    title = cardView.findViewById(R.id.tvSlotTitle),
                    iconView = cardView.findViewById(R.id.viewSlotIcon)
                )
                holder.indexBadge.text = getString(R.string.slot_position_format, slotIndex + 1)
                cardView.setOnClickListener { showActionPickerDialog(slotIndex) }

                slotHolders.add(holder)
                rowLayout.addView(cardView)
            }
            slotGridContainer.addView(rowLayout)
        }
    }

    private fun setupSandbox() {
        sandboxLayout.attachPieWheel(sandboxPieWheel)
        sandboxLayout.callback = object : PieWheelSandboxLayout.SandboxCallback {
            override fun onSandboxSectorChanged(sectorIndex: Int, action: DockAction?) {
                if (sectorIndex == PieWheelMath.SECTOR_NONE || action == null) {
                    setSandboxBadge(
                        text = getString(R.string.sandbox_status_deadzone),
                        bgColorRes = R.color.fd_status_error_bg,
                        textColorRes = R.color.fd_status_error_text
                    )
                } else {
                    setSandboxBadge(
                        text = getString(R.string.sandbox_status_sector, sectorIndex + 1, action.shortLabel),
                        bgColorRes = R.color.fd_primary_container,
                        textColorRes = R.color.fd_on_primary_container
                    )
                }
            }

            override fun onSandboxActionCommitted(action: DockAction) {
                setSandboxBadge(
                    text = getString(R.string.sandbox_status_committed, action.title),
                    bgColorRes = R.color.fd_status_active_bg,
                    textColorRes = R.color.fd_status_active_text
                )
            }

            override fun onSandboxGestureCancelled() {
                setSandboxBadge(
                    text = getString(R.string.sandbox_status_cancelled),
                    bgColorRes = R.color.fd_badge_bg,
                    textColorRes = R.color.fd_badge_text
                )
            }
        }
    }

    private fun setSandboxBadge(text: String, bgColorRes: Int, textColorRes: Int) {
        tvSandboxStatus.text = text
        tvSandboxStatus.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
        tvSandboxStatus.setTextColor(ContextCompat.getColor(this, textColorRes))
    }

    private fun setupControls() {
        switchMasterEnabled.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingConfig) return@setOnCheckedChangeListener
            commitConfig(currentConfig.copy(enabled = isChecked))
        }

        btnRefreshStatus.setOnClickListener {
            ServiceBridge.refreshStatus()
            showSnackbar(getString(R.string.btn_refresh_status))
        }

        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemUiScope { _, message ->
                showSnackbar(message)
            }
        }

        btnRestartSystemUi.setOnClickListener {
            confirmRestartSystemUi()
        }

        btnResetSlots.setOnClickListener {
            commitConfig(currentConfig.copy(slots = DockAction.DEFAULT_SLOTS))
            showSnackbar(getString(R.string.msg_slots_reset))
        }

        toggleTriggerSide.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isBindingConfig || !isChecked) return@addOnButtonCheckedListener
            val side = when (checkedId) {
                R.id.btnSideLeft -> TriggerSide.LEFT
                R.id.btnSideBoth -> TriggerSide.BOTH
                else -> TriggerSide.RIGHT
            }
            commitConfig(currentConfig.copy(triggerSide = side))
        }

        toggleGlassStyle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isBindingConfig || !isChecked) return@addOnButtonCheckedListener
            val style = when (checkedId) {
                R.id.btnGlassDark -> GlassStyle.DARK
                R.id.btnGlassLight -> GlassStyle.LIGHT
                else -> GlassStyle.AUTO
            }
            commitConfig(currentConfig.copy(glassStyle = style))
        }

        bindSlider(sliderHandleWidth) { value ->
            currentConfig = currentConfig.copy(handleWidthDp = value)
            tvHandleWidthValue.text = getString(R.string.value_dp_format, value)
        }
        bindSlider(sliderHandleHeight) { value ->
            currentConfig = currentConfig.copy(handleHeightDp = value)
            tvHandleHeightValue.text = getString(R.string.value_dp_format, value)
        }
        bindSlider(sliderVerticalPos) { value ->
            currentConfig = currentConfig.copy(verticalPosPercent = value)
            tvVerticalPosValue.text = getString(R.string.value_percent_format, value)
        }
        bindSlider(sliderHandleAlpha) { value ->
            currentConfig = currentConfig.copy(handleAlphaPercent = value)
            tvHandleAlphaValue.text = formatAlphaLabel(value)
        }
        bindSlider(sliderWheelRadius) { value ->
            currentConfig = currentConfig.copy(wheelRadiusDp = value)
            tvWheelRadiusValue.text = getString(R.string.value_dp_format, value)
        }

        switchHaptic.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingConfig) return@setOnCheckedChangeListener
            commitConfig(currentConfig.copy(hapticEnabled = isChecked))
        }

        switchHideLandscape.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingConfig) return@setOnCheckedChangeListener
            commitConfig(currentConfig.copy(hideInLandscape = isChecked))
        }

        btnResetAll.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_reset_all_title)
                .setMessage(R.string.dialog_reset_all_message)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                    commitConfig(FloatDockConfig())
                    showSnackbar(getString(R.string.msg_all_reset))
                }
                .show()
        }
    }

    private fun bindSlider(slider: Slider, onDraftUpdated: (Int) -> Unit) {
        slider.addOnChangeListener { _, value, fromUser ->
            if (isBindingConfig || !fromUser) return@addOnChangeListener
            onDraftUpdated(value.toInt())
            sandboxLayout.updateConfig(currentConfig)
            if (!isTrackingSlider) {
                ServiceBridge.saveConfig(currentConfig)
            }
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(s: Slider) {
                isTrackingSlider = true
            }

            override fun onStopTrackingTouch(s: Slider) {
                isTrackingSlider = false
                ServiceBridge.saveConfig(currentConfig)
            }
        })
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    ServiceBridge.status.collect { status ->
                        renderServiceStatus(status)
                    }
                }
                launch {
                    ServiceBridge.config.collect { cfg ->
                        if (!isTrackingSlider) {
                            applyConfigToUi(cfg)
                        }
                    }
                }
            }
        }
    }

    private fun commitConfig(newConfig: FloatDockConfig) {
        val safe = newConfig.clamped()
        currentConfig = safe
        applyConfigToUi(safe)
        ServiceBridge.saveConfig(safe)
    }

    private fun applyConfigToUi(config: FloatDockConfig) {
        val safe = config.clamped()
        currentConfig = safe
        isBindingConfig = true
        try {
            switchMasterEnabled.isChecked = safe.enabled
            tvMasterSubtitle.text = getString(
                if (safe.enabled) R.string.master_switch_on else R.string.master_switch_off
            )

            val sideBtnId = when (safe.triggerSide) {
                TriggerSide.LEFT -> R.id.btnSideLeft
                TriggerSide.RIGHT -> R.id.btnSideRight
                TriggerSide.BOTH -> R.id.btnSideBoth
            }
            if (toggleTriggerSide.checkedButtonId != sideBtnId) {
                toggleTriggerSide.check(sideBtnId)
            }

            sliderHandleWidth.value = safe.handleWidthDp.toFloat()
            tvHandleWidthValue.text = getString(R.string.value_dp_format, safe.handleWidthDp)

            sliderHandleHeight.value = safe.handleHeightDp.toFloat()
            tvHandleHeightValue.text = getString(R.string.value_dp_format, safe.handleHeightDp)

            sliderVerticalPos.value = safe.verticalPosPercent.toFloat()
            tvVerticalPosValue.text = getString(R.string.value_percent_format, safe.verticalPosPercent)

            sliderHandleAlpha.value = safe.handleAlphaPercent.toFloat()
            tvHandleAlphaValue.text = formatAlphaLabel(safe.handleAlphaPercent)

            sliderWheelRadius.value = safe.wheelRadiusDp.toFloat()
            tvWheelRadiusValue.text = getString(R.string.value_dp_format, safe.wheelRadiusDp)

            val glassBtnId = when (safe.glassStyle) {
                GlassStyle.AUTO -> R.id.btnGlassAuto
                GlassStyle.DARK -> R.id.btnGlassDark
                GlassStyle.LIGHT -> R.id.btnGlassLight
            }
            if (toggleGlassStyle.checkedButtonId != glassBtnId) {
                toggleGlassStyle.check(glassBtnId)
            }

            switchHaptic.isChecked = safe.hapticEnabled
            switchHideLandscape.isChecked = safe.hideInLandscape

            val iconTint = ContextCompat.getColor(this, R.color.fd_icon_tint)
            safe.slots.forEachIndexed { idx, action ->
                val holder = slotHolders.getOrNull(idx) ?: return@forEachIndexed
                holder.title.text = action.title
                holder.shortLabel.text = action.shortLabel
                holder.iconView.setAction(action, iconTint)
            }

            sandboxLayout.updateConfig(safe)
        } finally {
            isBindingConfig = false
        }
    }

    private fun renderServiceStatus(status: ServiceBridge.ServiceStatus) {
        val dotColorRes: Int
        if (!status.isConnected) {
            dotColorRes = R.color.fd_status_error
            tvStatusTitle.setText(R.string.status_disconnected)
            tvStatusDetail.setText(R.string.status_disconnected_hint)
        } else if (!status.scopeActive) {
            dotColorRes = R.color.fd_status_warn
            tvStatusTitle.setText(R.string.status_connected_no_scope)
            tvStatusDetail.text = buildFrameworkSummary(status)
        } else if (status.runningInSystemUi) {
            dotColorRes = R.color.fd_status_active
            tvStatusTitle.setText(R.string.status_connected_running)
            tvStatusDetail.text = buildFrameworkSummary(status)
        } else {
            dotColorRes = R.color.fd_status_warn
            tvStatusTitle.setText(R.string.status_connected_waiting)
            tvStatusDetail.text = buildFrameworkSummary(status)
        }
        viewStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, dotColorRes))

        if (status.scopeActive) {
            chipScopeStatus.setText(R.string.status_scope_granted)
            chipScopeStatus.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.fd_status_active_bg))
            chipScopeStatus.setTextColor(ContextCompat.getColor(this, R.color.fd_status_active_text))
        } else {
            chipScopeStatus.setText(R.string.status_scope_missing)
            chipScopeStatus.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.fd_status_warn_bg))
            chipScopeStatus.setTextColor(ContextCompat.getColor(this, R.color.fd_status_warn_text))
        }

        if (status.runningInSystemUi) {
            chipTargetStatus.setText(R.string.status_target_running)
            chipTargetStatus.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.fd_primary_container))
            chipTargetStatus.setTextColor(ContextCompat.getColor(this, R.color.fd_on_primary_container))
        } else {
            chipTargetStatus.setText(R.string.status_target_idle)
            chipTargetStatus.backgroundTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.fd_badge_bg))
            chipTargetStatus.setTextColor(ContextCompat.getColor(this, R.color.fd_badge_text))
        }

        btnRequestScope.isEnabled = status.isConnected
    }

    private fun buildFrameworkSummary(status: ServiceBridge.ServiceStatus): String {
        val verPart = if (status.frameworkVersion.isNotBlank()) " ${status.frameworkVersion}" else ""
        return "${status.frameworkName}$verPart · API ${status.apiVersion} · 已连接 RemotePreferences"
    }

    private fun showActionPickerDialog(slotIndex: Int) {
        val currentAction = currentConfig.slots.getOrNull(slotIndex)
        val iconTint = ContextCompat.getColor(this, R.color.fd_icon_tint)
        val inflater = LayoutInflater.from(this)

        val listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val vPad = (8 * resources.displayMetrics.density).toInt()
            setPadding(0, vPad, 0, vPad)
        }
        val scrollView = ScrollView(this).apply {
            addView(listLayout)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.picker_dialog_title, slotIndex + 1))
            .setView(scrollView)
            .setNegativeButton(R.string.dialog_cancel, null)
            .create()

        for (action in DockAction.entries) {
            val row = inflater.inflate(R.layout.item_action_option, listLayout, false)
            val iconView = row.findViewById<ActionIconView>(R.id.viewOptionIcon)
            val titleView = row.findViewById<TextView>(R.id.tvOptionTitle)
            val descView = row.findViewById<TextView>(R.id.tvOptionDesc)
            val selectedBadge = row.findViewById<TextView>(R.id.tvOptionSelectedBadge)

            iconView.setAction(action, iconTint)
            titleView.text = action.title
            descView.text = action.description
            selectedBadge.visibility = if (action == currentAction) View.VISIBLE else View.GONE

            row.setOnClickListener {
                val updatedSlots = currentConfig.slots.toMutableList()
                if (slotIndex in updatedSlots.indices) {
                    updatedSlots[slotIndex] = action
                    commitConfig(currentConfig.copy(slots = updatedSlots))
                }
                dialog.dismiss()
            }
            listLayout.addView(row)
        }

        dialog.show()
    }

    private fun confirmRestartSystemUi() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_restart_title)
            .setMessage(R.string.dialog_restart_message)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_confirm) { _, _ ->
                executeRestartSystemUi()
            }
            .show()
    }

    private fun executeRestartSystemUi() {
        btnRestartSystemUi.isEnabled = false
        showSnackbar(getString(R.string.msg_restarting_systemui))
        lifecycleScope.launch {
            val result = RootBridge.restartSystemUi()
            btnRestartSystemUi.isEnabled = true
            if (result.success) {
                showSnackbar(getString(R.string.msg_restart_success))
                delay(1500L)
                ServiceBridge.refreshStatus()
            } else {
                val reason = result.output.ifBlank { "exitCode=${result.exitCode}" }
                showSnackbar(getString(R.string.msg_restart_failed, reason))
            }
        }
    }

    private fun formatAlphaLabel(percent: Int): String {
        return if (percent <= 0) {
            getString(R.string.value_alpha_hidden)
        } else {
            getString(R.string.value_percent_format, percent)
        }
    }

    private fun showSnackbar(message: String) {
        Snackbar.make(rootCoordinator, message, Snackbar.LENGTH_SHORT).show()
    }
}
