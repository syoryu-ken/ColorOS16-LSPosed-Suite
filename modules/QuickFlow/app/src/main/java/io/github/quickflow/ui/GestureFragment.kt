package io.github.quickflow.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import io.github.quickflow.R
import io.github.quickflow.model.PrefKeys
import io.github.quickflow.model.StatusBarLongPressAction
import io.github.quickflow.model.TorchKeyChoice
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Tab 2 (手势盲操): Pillar 1 Screen-off Volume Key Blind Control +
 * Pillar 2 Status Bar One-Handed Gestures with interactive Practice Strip.
 */
class GestureFragment : Fragment() {

    private var bindingUi = false

    private lateinit var switchVolMusicSkip: MaterialSwitch
    private lateinit var sliderVolThreshold: Slider
    private lateinit var tvVolThresholdVal: TextView
    private lateinit var switchVolSwapDir: MaterialSwitch
    private lateinit var tvVolDirectionHint: TextView
    private lateinit var switchVolHaptic: MaterialSwitch
    private lateinit var switchVolTorch: MaterialSwitch
    private lateinit var chipGroupTorchKey: ChipGroup

    private lateinit var practiceView: StatusBarPracticeView
    private lateinit var tvPracticeFeedback: TextView

    private lateinit var switchSbDoubleTap: MaterialSwitch
    private lateinit var sliderSbDoubleTap: Slider
    private lateinit var tvSbDoubleTapVal: TextView
    private lateinit var switchSbSlideBrightness: MaterialSwitch
    private lateinit var sliderSbSensitivity: Slider
    private lateinit var tvSbSensitivityVal: TextView
    private lateinit var switchSbHapticTicks: MaterialSwitch
    private lateinit var chipGroupSbLongPress: ChipGroup
    private lateinit var sliderSbLongPress: Slider
    private lateinit var tvSbLongPressVal: TextView

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_gesture, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        switchVolMusicSkip = view.findViewById(R.id.switchVolMusicSkip)
        sliderVolThreshold = view.findViewById(R.id.sliderVolThreshold)
        tvVolThresholdVal = view.findViewById(R.id.tvVolThresholdVal)
        switchVolSwapDir = view.findViewById(R.id.switchVolSwapDir)
        tvVolDirectionHint = view.findViewById(R.id.tvVolDirectionHint)
        switchVolHaptic = view.findViewById(R.id.switchVolHaptic)
        switchVolTorch = view.findViewById(R.id.switchVolTorch)
        chipGroupTorchKey = view.findViewById(R.id.chipGroupTorchKey)

        practiceView = view.findViewById(R.id.statusBarPracticeView)
        tvPracticeFeedback = view.findViewById(R.id.tvPracticeFeedback)

        switchSbDoubleTap = view.findViewById(R.id.switchSbDoubleTap)
        sliderSbDoubleTap = view.findViewById(R.id.sliderSbDoubleTap)
        tvSbDoubleTapVal = view.findViewById(R.id.tvSbDoubleTapVal)
        switchSbSlideBrightness = view.findViewById(R.id.switchSbSlideBrightness)
        sliderSbSensitivity = view.findViewById(R.id.sliderSbSensitivity)
        tvSbSensitivityVal = view.findViewById(R.id.tvSbSensitivityVal)
        switchSbHapticTicks = view.findViewById(R.id.switchSbHapticTicks)
        chipGroupSbLongPress = view.findViewById(R.id.chipGroupSbLongPress)
        sliderSbLongPress = view.findViewById(R.id.sliderSbLongPress)
        tvSbLongPressVal = view.findViewById(R.id.tvSbLongPressVal)

        practiceView.settingsProvider = { ServiceBridge.readSettings() }
        practiceView.onFeedback = { msg -> tvPracticeFeedback.text = msg }

        setupListeners()
        refreshUi()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isAdded) refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun setupListeners() {
        // --- Pillar 1 ---
        switchVolMusicSkip.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.VOL_MUSIC_SKIP_ENABLED, checked)
        }

        sliderVolThreshold.addOnChangeListener { _, value, fromUser ->
            val ms = value.roundToInt()
            tvVolThresholdVal.text = "$ms ms"
            if (fromUser && !bindingUi) {
                ServiceBridge.setInt(PrefKeys.VOL_LONG_PRESS_MS, ms)
            }
        }

        switchVolSwapDir.setOnCheckedChangeListener { _, checked ->
            updateDirectionHint(checked)
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.VOL_SWAP_DIRECTION, checked)
        }

        switchVolHaptic.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.VOL_HAPTIC_ENABLED, checked)
        }

        switchVolTorch.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.VOL_TORCH_ENABLED, checked)
        }

        chipGroupTorchKey.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val choice = when (checkedIds.first()) {
                R.id.chipTorchDown -> TorchKeyChoice.VOLUME_DOWN
                R.id.chipTorchBoth -> TorchKeyChoice.BOTH
                else -> TorchKeyChoice.VOLUME_UP
            }
            ServiceBridge.setString(PrefKeys.VOL_TORCH_KEY, choice.key)
        }

        // --- Pillar 2 ---
        switchSbDoubleTap.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.SB_DOUBLE_TAP_SLEEP_ENABLED, checked)
        }

        sliderSbDoubleTap.addOnChangeListener { _, value, fromUser ->
            val ms = value.roundToInt()
            tvSbDoubleTapVal.text = "$ms ms"
            if (fromUser && !bindingUi) {
                ServiceBridge.setInt(PrefKeys.SB_DOUBLE_TAP_WINDOW_MS, ms)
            }
        }

        switchSbSlideBrightness.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.SB_SLIDE_BRIGHTNESS_ENABLED, checked)
        }

        sliderSbSensitivity.addOnChangeListener { _, value, fromUser ->
            val pct = value.roundToInt()
            tvSbSensitivityVal.text = String.format(Locale.US, "%.1fx", pct / 100f)
            if (fromUser && !bindingUi) {
                ServiceBridge.setInt(PrefKeys.SB_SLIDE_SENSITIVITY_PCT, pct)
            }
        }

        switchSbHapticTicks.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) ServiceBridge.setBool(PrefKeys.SB_SLIDE_HAPTIC_TICKS, checked)
        }

        chipGroupSbLongPress.setOnCheckedStateChangeListener { _, checkedIds ->
            if (bindingUi || checkedIds.isEmpty()) return@setOnCheckedStateChangeListener
            val action = when (checkedIds.first()) {
                R.id.chipSbLpRinger -> StatusBarLongPressAction.TOGGLE_RINGER
                R.id.chipSbLpLock -> StatusBarLongPressAction.LOCK_SCREEN
                R.id.chipSbLpNone -> StatusBarLongPressAction.NONE
                else -> StatusBarLongPressAction.TORCH
            }
            ServiceBridge.setString(PrefKeys.SB_LONG_PRESS_ACTION, action.key)
        }

        sliderSbLongPress.addOnChangeListener { _, value, fromUser ->
            val ms = value.roundToInt()
            tvSbLongPressVal.text = "$ms ms"
            if (fromUser && !bindingUi) {
                ServiceBridge.setInt(PrefKeys.SB_LONG_PRESS_MS, ms)
            }
        }
    }

    private fun refreshUi() {
        if (!::switchVolMusicSkip.isInitialized) return
        val s = ServiceBridge.readSettings()
        bindingUi = true
        try {
            switchVolMusicSkip.isChecked = s.volMusicSkipEnabled
            val volStep = ((s.volLongPressMs / 10) * 10).coerceIn(250, 800)
            sliderVolThreshold.value = volStep.toFloat()
            tvVolThresholdVal.text = "$volStep ms"

            switchVolSwapDir.isChecked = s.volSwapDirection
            updateDirectionHint(s.volSwapDirection)
            switchVolHaptic.isChecked = s.volHapticEnabled
            switchVolTorch.isChecked = s.volTorchEnabled
            chipGroupTorchKey.check(
                when (s.volTorchKey) {
                    TorchKeyChoice.VOLUME_DOWN -> R.id.chipTorchDown
                    TorchKeyChoice.BOTH -> R.id.chipTorchBoth
                    TorchKeyChoice.VOLUME_UP -> R.id.chipTorchUp
                }
            )

            switchSbDoubleTap.isChecked = s.sbDoubleTapSleepEnabled
            val dtStep = ((s.sbDoubleTapWindowMs / 10) * 10).coerceIn(220, 450)
            sliderSbDoubleTap.value = dtStep.toFloat()
            tvSbDoubleTapVal.text = "$dtStep ms"

            switchSbSlideBrightness.isChecked = s.sbSlideBrightnessEnabled
            val sensStep = ((s.sbSlideSensitivityPct / 10) * 10).coerceIn(50, 200)
            sliderSbSensitivity.value = sensStep.toFloat()
            tvSbSensitivityVal.text = String.format(Locale.US, "%.1fx", sensStep / 100f)

            switchSbHapticTicks.isChecked = s.sbSlideHapticTicks
            chipGroupSbLongPress.check(
                when (s.sbLongPressAction) {
                    StatusBarLongPressAction.TOGGLE_RINGER -> R.id.chipSbLpRinger
                    StatusBarLongPressAction.LOCK_SCREEN -> R.id.chipSbLpLock
                    StatusBarLongPressAction.NONE -> R.id.chipSbLpNone
                    StatusBarLongPressAction.TORCH -> R.id.chipSbLpTorch
                }
            )
            val lpStep = ((s.sbLongPressMs / 25) * 25).coerceIn(350, 900)
            sliderSbLongPress.value = lpStep.toFloat()
            tvSbLongPressVal.text = "$lpStep ms"
        } finally {
            bindingUi = false
        }
    }

    private fun updateDirectionHint(swapped: Boolean) {
        tvVolDirectionHint.text = if (swapped) {
            "已反转：音量+ 上一曲 / 音量- 下一曲"
        } else {
            "默认：音量+ 下一曲 / 音量- 上一曲"
        }
    }
}
