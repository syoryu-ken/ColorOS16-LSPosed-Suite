package io.github.colorosnova.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import io.github.colorosnova.R
import kotlin.math.roundToInt

/**
 * Host navigation interface implemented by [MainActivity] so [OverviewFragment] can jump
 * directly to any subsystem tab and sub-panel.
 */
interface NovaNavigationHost {
    fun navigateToSubsystem(menuItemId: Int, subPanelIndex: Int = 0)
    fun refreshTopBadge()
}

/**
 * Shared Material 3 / ColorOS 16 visual component builders for all 5 ColorOSNova tabs.
 */
internal object NovaUiKit {

    fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).roundToInt()

    fun dpF(context: Context, value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)

    fun color(context: Context, @ColorRes id: Int): Int = ContextCompat.getColor(context, id)

    fun toast(context: Context?, msg: String) {
        if (context == null) return
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun vSpace(context: Context, dpHeight: Float): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, dpHeight)
        )
    }

    fun hSpace(context: Context, dpWidth: Float): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            dp(context, dpWidth),
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    }

    fun divider(context: Context, verticalMarginDp: Float = 8f): View = View(context).apply {
        setBackgroundColor(color(context, R.color.divider_line))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, 1f).coerceAtLeast(1)
        ).apply {
            topMargin = dp(context, verticalMarginDp)
            bottomMargin = dp(context, verticalMarginDp)
        }
    }

    fun card(
        context: Context,
        bottomMarginDp: Float = 14f,
        paddingHorizontalDp: Float = 16f,
        paddingVerticalDp: Float = 14f,
        block: LinearLayout.() -> Unit
    ): MaterialCardView {
        val cardView = MaterialCardView(context).apply {
            radius = dpF(context, 20f)
            cardElevation = 0f
            setCardBackgroundColor(color(context, R.color.card_bg))
            strokeWidth = dp(context, 1f).coerceAtLeast(1)
            strokeColor = color(context, R.color.card_stroke)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, bottomMarginDp)
            }
        }
        val inner = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                dp(context, paddingHorizontalDp),
                dp(context, paddingVerticalDp),
                dp(context, paddingHorizontalDp),
                dp(context, paddingVerticalDp)
            )
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        inner.block()
        cardView.addView(inner)
        return cardView
    }

    fun sectionTitle(context: Context, title: String, subtitle: String? = null): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 8f)
            }
            addView(TextView(context).apply {
                text = title
                setTextColor(color(context, R.color.text_primary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTypeface(null, Typeface.BOLD)
            })
            if (!subtitle.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = subtitle
                    setTextColor(color(context, R.color.text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(context, 2f), 0, 0)
                })
            }
        }
    }

    fun statusPill(context: Context, text: String, ok: Boolean): TextView {
        return TextView(context).apply {
            setStatusPillStyle(this, text, ok)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(context, 10f), dp(context, 4f), dp(context, 10f), dp(context, 4f))
        }
    }

    fun setStatusPillStyle(tv: TextView, text: String, ok: Boolean) {
        val ctx = tv.context
        tv.text = text
        tv.setBackgroundResource(if (ok) R.drawable.bg_status_pill_ok else R.drawable.bg_status_pill_warn)
        tv.setTextColor(color(ctx, if (ok) R.color.status_ok_fg else R.color.status_warn_fg))
    }

    class SwitchHandle(
        val root: LinearLayout,
        val switchView: MaterialSwitch,
        private val onChange: (Boolean) -> Unit
    ) {
        private var silent = false

        fun setCheckedSilent(checked: Boolean) {
            silent = true
            switchView.isChecked = checked
            silent = false
        }

        internal fun dispatchChange(checked: Boolean) {
            if (!silent) onChange(checked)
        }
    }

    fun switchRow(
        context: Context,
        title: String,
        subtitle: String? = null,
        checked: Boolean = false,
        onChanged: (Boolean) -> Unit
    ): SwitchHandle {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 4f), 0, dp(context, 4f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 12f)
            }
        }
        textCol.addView(TextView(context).apply {
            text = title
            setTextColor(color(context, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(null, Typeface.BOLD)
        })
        if (!subtitle.isNullOrBlank()) {
            textCol.addView(TextView(context).apply {
                text = subtitle
                setTextColor(color(context, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, dp(context, 2f), 0, 0)
            })
        }
        val sw = MaterialSwitch(context).apply {
            isChecked = checked
        }
        val handle = SwitchHandle(row, sw, onChanged)
        sw.setOnCheckedChangeListener { _, isChecked ->
            handle.dispatchChange(isChecked)
        }
        row.setOnClickListener {
            sw.toggle()
        }
        row.addView(textCol)
        row.addView(sw)
        return handle
    }

    class SliderHandle(
        val root: LinearLayout,
        val slider: Slider,
        val valueText: TextView,
        private val formatter: (Float) -> String,
        private val onChange: (Float) -> Unit
    ) {
        private var silent = false

        fun setValueSilent(value: Float) {
            silent = true
            val clamped = value.coerceIn(slider.valueFrom, slider.valueTo)
            val stepped = if (slider.stepSize > 0f) {
                val steps = ((clamped - slider.valueFrom) / slider.stepSize).roundToInt()
                (slider.valueFrom + steps * slider.stepSize).coerceIn(slider.valueFrom, slider.valueTo)
            } else {
                clamped
            }
            slider.value = stepped
            valueText.text = formatter(stepped)
            silent = false
        }

        internal fun dispatchChange(value: Float) {
            valueText.text = formatter(value)
            if (!silent) onChange(value)
        }
    }

    fun sliderRow(
        context: Context,
        title: String,
        valueFrom: Float,
        valueTo: Float,
        stepSize: Float,
        initialValue: Float,
        formatter: (Float) -> String,
        onChanged: (Float) -> Unit
    ): SliderHandle {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 4f), 0, dp(context, 2f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        header.addView(TextView(context).apply {
            text = title
            setTextColor(color(context, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val clampedInit = initialValue.coerceIn(valueFrom, valueTo)
        val steppedInit = if (stepSize > 0f) {
            val steps = ((clampedInit - valueFrom) / stepSize).roundToInt()
            (valueFrom + steps * stepSize).coerceIn(valueFrom, valueTo)
        } else {
            clampedInit
        }
        val tvVal = TextView(context).apply {
            text = formatter(steppedInit)
            setTextColor(color(context, R.color.accent_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.BOLD)
        }
        header.addView(tvVal)
        root.addView(header)

        val slider = Slider(context).apply {
            this.valueFrom = valueFrom
            this.valueTo = valueTo
            if (stepSize > 0f) {
                this.stepSize = stepSize
            }
            this.value = steppedInit
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val handle = SliderHandle(root, slider, tvVal, formatter, onChanged)
        slider.addOnChangeListener { _, v, fromUser ->
            if (fromUser) {
                handle.dispatchChange(v)
            }
        }
        root.addView(slider)
        return handle
    }

    data class ChipItem(
        val label: String,
        val swatchColor: Int? = null
    )

    class ChipSelectorHandle(
        val group: ChipGroup,
        private val chips: List<Chip>,
        private val onSelected: (Int) -> Unit
    ) {
        private var silent = false

        fun selectSilent(index: Int) {
            val safeIdx = index.coerceIn(0, (chips.size - 1).coerceAtLeast(0))
            silent = true
            chips.forEachIndexed { i, chip -> chip.isChecked = (i == safeIdx) }
            silent = false
        }

        internal fun dispatchSelected(index: Int) {
            if (!silent) onSelected(index)
        }
    }

    fun chipSelector(
        context: Context,
        items: List<ChipItem>,
        selectedIndex: Int = 0,
        onSelected: (Int) -> Unit
    ): ChipSelectorHandle {
        val group = ChipGroup(context).apply {
            isSingleSelection = true
            isSelectionRequired = true
            chipSpacingHorizontal = dp(context, 8f)
            chipSpacingVertical = dp(context, 4f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val chips = mutableListOf<Chip>()
        val handle = ChipSelectorHandle(group, chips, onSelected)

        val selectedBg = color(context, R.color.card_selected_bg)
        val normalBg = color(context, R.color.card_subtle_bg)
        val selectedStroke = color(context, R.color.card_selected_stroke)
        val normalStroke = color(context, R.color.card_stroke)
        val textPrimary = color(context, R.color.text_primary)
        val accent = color(context, R.color.accent_primary)

        val bgStateList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(selectedBg, normalBg)
        )
        val strokeStateList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(selectedStroke, normalStroke)
        )
        val textStateList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, textPrimary)
        )

        items.forEachIndexed { idx, item ->
            val chip = Chip(context).apply {
                id = View.generateViewId()
                text = item.label
                isCheckable = true
                isCheckedIconVisible = false
                chipBackgroundColor = bgStateList
                chipStrokeColor = strokeStateList
                chipStrokeWidth = dpF(context, 1f)
                setTextColor(textStateList)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                if (item.swatchColor != null) {
                    val dotSize = dp(context, 12f)
                    chipIcon = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(item.swatchColor)
                        setStroke(dp(context, 1f), Color.argb(90, 255, 255, 255))
                        setSize(dotSize, dotSize)
                    }
                    isChipIconVisible = true
                    chipIconTint = null
                    chipIconSize = dpF(context, 12f)
                }
                isChecked = (idx == selectedIndex)
            }
            chips.add(chip)
            group.addView(chip)
        }

        group.setOnCheckedStateChangeListener { _, checkedIds ->
            val id = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val idx = chips.indexOfFirst { it.id == id }
            if (idx >= 0) {
                handle.dispatchSelected(idx)
            }
        }
        return handle
    }

    class SegmentedToggleHandle(
        val root: LinearLayout,
        private val buttons: List<TextView>,
        private val onSelected: (Int) -> Unit
    ) {
        var currentIndex: Int = 0
            private set

        fun select(index: Int, notify: Boolean = false) {
            val safeIdx = index.coerceIn(0, (buttons.size - 1).coerceAtLeast(0))
            currentIndex = safeIdx
            val ctx = root.context
            buttons.forEachIndexed { idx, tv ->
                if (idx == safeIdx) {
                    tv.background = GradientDrawable().apply {
                        setColor(color(ctx, R.color.accent_primary))
                        cornerRadius = dpF(ctx, 13f)
                    }
                    tv.setTextColor(Color.WHITE)
                    tv.setTypeface(null, Typeface.BOLD)
                } else {
                    tv.background = null
                    tv.setTextColor(color(ctx, R.color.text_secondary))
                    tv.setTypeface(null, Typeface.NORMAL)
                }
            }
            if (notify) onSelected(safeIdx)
        }
    }

    fun segmentedToggle(
        context: Context,
        labels: List<String>,
        initialIndex: Int = 0,
        bottomMarginDp: Float = 14f,
        onSelected: (Int) -> Unit
    ): SegmentedToggleHandle {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply {
                setColor(color(context, R.color.card_subtle_bg))
                cornerRadius = dpF(context, 16f)
                setStroke(dp(context, 1f).coerceAtLeast(1), color(context, R.color.card_stroke))
            }
            val pad = dp(context, 4f)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, bottomMarginDp)
            }
        }
        val buttons = mutableListOf<TextView>()
        val handle = SegmentedToggleHandle(container, buttons, onSelected)
        labels.forEachIndexed { idx, label ->
            val tv = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(dp(context, 10f), dp(context, 9f), dp(context, 10f), dp(context, 9f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    if (handle.currentIndex != idx) {
                        handle.select(idx, notify = true)
                    }
                }
            }
            buttons.add(tv)
            container.addView(tv)
        }
        handle.select(initialIndex, notify = false)
        return handle
    }

    fun primaryButton(
        context: Context,
        text: String,
        onClick: () -> Unit
    ): MaterialButton {
        return MaterialButton(context).apply {
            this.text = text
            isAllCaps = false
            cornerRadius = dp(context, 14f)
            backgroundTintList = ColorStateList.valueOf(color(context, R.color.accent_primary))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setOnClickListener { onClick() }
        }
    }

    fun tonalButton(
        context: Context,
        text: String,
        onClick: () -> Unit
    ): MaterialButton {
        return MaterialButton(context).apply {
            this.text = text
            isAllCaps = false
            cornerRadius = dp(context, 14f)
            backgroundTintList = ColorStateList.valueOf(color(context, R.color.card_selected_bg))
            setTextColor(color(context, R.color.accent_primary))
            strokeWidth = dp(context, 1f).coerceAtLeast(1)
            strokeColor = ColorStateList.valueOf(color(context, R.color.card_stroke))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setOnClickListener { onClick() }
        }
    }

    fun outlinedButton(
        context: Context,
        text: String,
        onClick: () -> Unit
    ): MaterialButton {
        return MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            this.text = text
            isAllCaps = false
            cornerRadius = dp(context, 14f)
            strokeWidth = dp(context, 1f).coerceAtLeast(1)
            strokeColor = ColorStateList.valueOf(color(context, R.color.card_stroke))
            setTextColor(color(context, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setOnClickListener { onClick() }
        }
    }
}
