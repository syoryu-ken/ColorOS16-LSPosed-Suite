package io.github.colorosnova.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.colorosnova.R
import io.github.colorosnova.model.liquidnav.CornerStyle
import io.github.colorosnova.model.liquidnav.LiquidNavConfig
import io.github.colorosnova.model.liquidnav.PillStyle
import io.github.colorosnova.model.pulsebar.BarAlignment
import io.github.colorosnova.model.pulsebar.BatteryPreset
import io.github.colorosnova.model.pulsebar.ClockFormatter
import io.github.colorosnova.model.pulsebar.DeclutterCategory
import io.github.colorosnova.model.pulsebar.PulseBarConfig
import io.github.colorosnova.render.BatteryBarView
import io.github.colorosnova.render.LiquidNavView
import java.util.Calendar
import java.util.Locale

/**
 * Tab 3: Bars — unified controller with segmented toggle for:
 *  - Panel 0: PulseBar (灵动状态栏) with live BatteryBarView + ticking clock + declutter preview
 *  - Panel 1: LiquidNav (灵动小白条) with interactive touch-glow & music-wave LiquidNavView preview
 */
class BarsFragment : Fragment() {

    private var activeSubPanel: Int = 0
    private lateinit var subToggle: NovaUiKit.SegmentedToggleHandle
    private lateinit var pulseBarPanel: LinearLayout
    private lateinit var liquidNavPanel: LinearLayout

    // PulseBar state & preview views
    private var pulseConfig: PulseBarConfig = PulseBarConfig.DEFAULT
    private var pulsePreviewDarkBg: Boolean = true
    private var pulsePreviewBattery: Int = 78
    private var pulsePreviewCharging: Boolean = true

    private lateinit var pulsePreviewFrame: FrameLayout
    private lateinit var pulseBatteryBarView: BatteryBarView
    private lateinit var tvPulsePreviewClock: TextView
    private lateinit var tvPulsePreviewBattery: TextView
    private lateinit var tvPulsePreviewSignal: TextView
    private val declutterPreviewBadges = LinkedHashMap<DeclutterCategory, TextView>()
    private lateinit var tvPulsePrefixSummary: TextView
    private lateinit var swPulseMaster: NovaUiKit.SwitchHandle

    // LiquidNav state & preview views
    private var liquidConfig: LiquidNavConfig = LiquidNavConfig.DEFAULT
    private var liquidPreviewDarkBg: Boolean = true
    private var liquidPreviewMusic: Boolean = false

    private lateinit var liquidPreviewBox: FrameLayout
    private lateinit var liquidSkeletonTop: View
    private lateinit var liquidSkeletonMid: View
    private lateinit var tvLiquidHint: TextView
    private lateinit var liquidNavView: LiquidNavView
    private lateinit var swLiquidMaster: NovaUiKit.SwitchHandle

    private val clockHandler = Handler(Looper.getMainLooper())
    private val clockTickRunnable = object : Runnable {
        override fun run() {
            if (!isAdded || isHidden || view == null) return
            updatePulseClockPreview()
            val delay = ClockFormatter.millisUntilNextSecond(System.currentTimeMillis())
            clockHandler.postDelayed(this, delay)
        }
    }

    fun selectSubPanel(index: Int) {
        val safe = index.coerceIn(0, 1)
        activeSubPanel = safe
        if (::subToggle.isInitialized) {
            subToggle.select(safe, notify = false)
            applySubPanelVisibility()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_scroll_host, container, false)
        val col = root.findViewById<LinearLayout>(R.id.contentColumn)
        val ctx = requireContext()

        pulseConfig = NovaServiceBridge.loadPulseBarConfig()
        liquidConfig = NovaServiceBridge.loadLiquidNavConfig()

        subToggle = NovaUiKit.segmentedToggle(
            ctx,
            labels = listOf("灵动状态栏 · PulseBar", "灵动小白条 · LiquidNav"),
            initialIndex = activeSubPanel,
            bottomMarginDp = 14f
        ) { idx ->
            activeSubPanel = idx
            applySubPanelVisibility()
        }
        col.addView(subToggle.root)

        pulseBarPanel = buildPulseBarPanel(ctx)
        liquidNavPanel = buildLiquidNavPanel(ctx)
        col.addView(pulseBarPanel)
        col.addView(liquidNavPanel)

        applySubPanelVisibility()
        renderPulseBarPreview()
        renderLiquidNavPreview()
        return root
    }

    override fun onResume() {
        super.onResume()
        if (view != null) {
            syncExternalChanges()
            startClockTickerIfVisible()
        }
    }

    override fun onPause() {
        clockHandler.removeCallbacks(clockTickRunnable)
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            clockHandler.removeCallbacks(clockTickRunnable)
        } else if (view != null) {
            syncExternalChanges()
            startClockTickerIfVisible()
        }
    }

    override fun onDestroyView() {
        clockHandler.removeCallbacks(clockTickRunnable)
        super.onDestroyView()
    }

    private fun syncExternalChanges() {
        pulseConfig = NovaServiceBridge.loadPulseBarConfig()
        liquidConfig = NovaServiceBridge.loadLiquidNavConfig()
        swPulseMaster.setCheckedSilent(pulseConfig.moduleEnabled)
        swLiquidMaster.setCheckedSilent(liquidConfig.enabled)
        renderPulseBarPreview()
        renderLiquidNavPreview()
    }

    private fun applySubPanelVisibility() {
        pulseBarPanel.visibility = if (activeSubPanel == 0) View.VISIBLE else View.GONE
        liquidNavPanel.visibility = if (activeSubPanel == 1) View.VISIBLE else View.GONE
        if (activeSubPanel == 0) {
            startClockTickerIfVisible()
        } else {
            clockHandler.removeCallbacks(clockTickRunnable)
        }
    }

    private fun startClockTickerIfVisible() {
        clockHandler.removeCallbacks(clockTickRunnable)
        if (isAdded && !isHidden && activeSubPanel == 0) {
            clockHandler.post(clockTickRunnable)
        }
    }

    // =========================================================================
    // Panel 0: PulseBar (灵动状态栏)
    // =========================================================================

    private fun buildPulseBarPanel(ctx: Context): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            // 1. Live Status Bar Preview Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(
                    ctx,
                    "状态栏实时预览",
                    "所见即所得预览顶部极光电量条、秒表时钟与右侧图标净化效果"
                ))

                val bgToggle = NovaUiKit.segmentedToggle(
                    ctx,
                    labels = listOf(getString(R.string.preview_dark_bg), getString(R.string.preview_light_bg)),
                    initialIndex = 0,
                    bottomMarginDp = 10f
                ) { idx ->
                    pulsePreviewDarkBg = (idx == 0)
                    renderPulseBarPreview()
                }
                addView(bgToggle.root)

                // Mock status bar frame
                pulsePreviewFrame = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        NovaUiKit.dp(ctx, 56f)
                    )
                    clipToOutline = true
                }

                // Status bar content row
                val barRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(
                        NovaUiKit.dp(ctx, 14f),
                        NovaUiKit.dp(ctx, 12f),
                        NovaUiKit.dp(ctx, 14f),
                        NovaUiKit.dp(ctx, 8f)
                    )
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }

                tvPulsePreviewClock = TextView(ctx).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                barRow.addView(tvPulsePreviewClock)

                val iconsRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val badgeLabels = mapOf(
                    DeclutterCategory.ALARM to "闹",
                    DeclutterCategory.VPN to "VPN",
                    DeclutterCategory.NFC to "NFC",
                    DeclutterCategory.BLUETOOTH to "BT",
                    DeclutterCategory.VOLTE to "HD",
                    DeclutterCategory.HOTSPOT to "热",
                    DeclutterCategory.ZEN to "静"
                )
                declutterPreviewBadges.clear()
                for (cat in DeclutterCategory.entries) {
                    val tv = TextView(ctx).apply {
                        text = badgeLabels[cat]
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        setTypeface(null, Typeface.BOLD)
                        setPadding(NovaUiKit.dp(ctx, 4f), NovaUiKit.dp(ctx, 1f), NovaUiKit.dp(ctx, 4f), NovaUiKit.dp(ctx, 1f))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            marginEnd = NovaUiKit.dp(ctx, 3f)
                        }
                    }
                    declutterPreviewBadges[cat] = tv
                    iconsRow.addView(tv)
                }
                tvPulsePreviewSignal = TextView(ctx).apply {
                    text = "5G"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    setTypeface(null, Typeface.BOLD)
                    setPadding(NovaUiKit.dp(ctx, 3f), 0, NovaUiKit.dp(ctx, 5f), 0)
                }
                tvPulsePreviewBattery = TextView(ctx).apply {
                    text = "78%"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(null, Typeface.BOLD)
                }
                iconsRow.addView(tvPulsePreviewSignal)
                iconsRow.addView(tvPulsePreviewBattery)
                barRow.addView(iconsRow)

                // Real BatteryBarView pinned to top edge
                pulseBatteryBarView = BatteryBarView(ctx).apply {
                    setSystemBatteryMode(false)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP
                    )
                }

                pulsePreviewFrame.addView(barRow)
                pulsePreviewFrame.addView(pulseBatteryBarView)
                addView(pulsePreviewFrame)

                addView(NovaUiKit.vSpace(ctx, 8f))

                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "模拟预览电量",
                    valueFrom = 0f,
                    valueTo = 100f,
                    stepSize = 1f,
                    initialValue = pulsePreviewBattery.toFloat(),
                    formatter = { "${it.toInt()}%" }
                ) { v ->
                    pulsePreviewBattery = v.toInt()
                    renderPulseBarPreview(animateBattery = true)
                }.root)

                addView(NovaUiKit.switchRow(
                    ctx,
                    title = "预览充电流光动画",
                    subtitle = "实时模拟插电时的白色极光脉冲扫过效果",
                    checked = pulsePreviewCharging
                ) { charging ->
                    pulsePreviewCharging = charging
                    renderPulseBarPreview()
                }.root)
            })

            // 2. Battery Bar Settings Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "顶部极光电量条", "挂钩 PhoneStatusBarView 顶缘硬件加速渲染"))

                swPulseMaster = NovaUiKit.switchRow(
                    ctx,
                    "启用 PulseBar 灵动状态栏",
                    "总开关，关闭后所有状态栏修改立即还原",
                    checked = pulseConfig.moduleEnabled
                ) { v -> updatePulse { copy(moduleEnabled = v) } }
                addView(swPulseMaster.root)
                addView(NovaUiKit.divider(ctx, 4f))

                addView(NovaUiKit.switchRow(
                    ctx,
                    "显示顶部极光电量条",
                    null,
                    checked = pulseConfig.batteryBarEnabled
                ) { v -> updatePulse { copy(batteryBarEnabled = v) } }.root)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    BatteryPreset.entries.map { NovaUiKit.ChipItem(it.displayName, it.previewColors.first()) },
                    selectedIndex = BatteryPreset.entries.indexOf(pulseConfig.batteryBarPreset)
                ) { idx ->
                    updatePulse { copy(batteryBarPreset = BatteryPreset.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "电量条厚度",
                    valueFrom = PulseBarConfig.MIN_HEIGHT_DP,
                    valueTo = PulseBarConfig.MAX_HEIGHT_DP,
                    stepSize = 0.5f,
                    initialValue = pulseConfig.batteryBarHeightDp,
                    formatter = { String.format(Locale.US, "%.1f dp", it) }
                ) { v -> updatePulse { copy(batteryBarHeightDp = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "不透明度",
                    valueFrom = PulseBarConfig.MIN_OPACITY.toFloat(),
                    valueTo = PulseBarConfig.MAX_OPACITY.toFloat(),
                    stepSize = 2f,
                    initialValue = pulseConfig.batteryBarOpacity.toFloat(),
                    formatter = { "${it.toInt()}%" }
                ) { v -> updatePulse { copy(batteryBarOpacity = v.toInt()) } }.root)

                addView(NovaUiKit.vSpace(ctx, 4f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    BarAlignment.entries.map { NovaUiKit.ChipItem("对齐：${it.displayName}") },
                    selectedIndex = BarAlignment.entries.indexOf(pulseConfig.batteryBarAlignment)
                ) { idx ->
                    updatePulse { copy(batteryBarAlignment = BarAlignment.entries[idx]) }
                }.group)

                addView(NovaUiKit.divider(ctx, 6f))
                addView(NovaUiKit.switchRow(
                    ctx,
                    "圆角端点",
                    null,
                    checked = pulseConfig.batteryBarRoundedCap
                ) { v -> updatePulse { copy(batteryBarRoundedCap = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "充电脉冲流光",
                    "息屏自动暂停动画，零后台耗电",
                    checked = pulseConfig.batteryBarChargingShimmer
                ) { v -> updatePulse { copy(batteryBarChargingShimmer = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "满电 (100%) 自动隐藏",
                    null,
                    checked = pulseConfig.batteryBarHideWhenFull
                ) { v -> updatePulse { copy(batteryBarHideWhenFull = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "全屏视频/游戏自动隐藏",
                    null,
                    checked = pulseConfig.batteryBarHideInFullscreen
                ) { v -> updatePulse { copy(batteryBarHideInFullscreen = v) } }.root)
            })

            // 3. Clock Beautifier Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "状态栏时钟增强", "支持秒显、日期、中文星期、个性前缀与等宽防抖"))

                addView(NovaUiKit.switchRow(
                    ctx,
                    "启用时钟美化",
                    null,
                    checked = pulseConfig.clockEnabled
                ) { v -> updatePulse { copy(clockEnabled = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "显示秒数 (HH:mm:ss)",
                    "息屏自动停止每秒定时刷新",
                    checked = pulseConfig.clockShowSeconds
                ) { v -> updatePulse { copy(clockShowSeconds = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "显示日期 (M/d)",
                    null,
                    checked = pulseConfig.clockShowDate
                ) { v -> updatePulse { copy(clockShowDate = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "显示中文星期 (周一~周日)",
                    null,
                    checked = pulseConfig.clockShowWeekday
                ) { v -> updatePulse { copy(clockShowWeekday = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "时钟字体加粗",
                    null,
                    checked = pulseConfig.clockBold
                ) { v -> updatePulse { copy(clockBold = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "等宽数字防抖 (tnum)",
                    "秒数跳动时宽度恒定不抖动",
                    checked = pulseConfig.clockTabularNums
                ) { v -> updatePulse { copy(clockTabularNums = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "时钟字号缩放",
                    valueFrom = PulseBarConfig.MIN_FONT_SCALE.toFloat(),
                    valueTo = PulseBarConfig.MAX_FONT_SCALE.toFloat(),
                    stepSize = 5f,
                    initialValue = pulseConfig.clockFontScalePercent.toFloat(),
                    formatter = { "${it.toInt()}%" }
                ) { v -> updatePulse { copy(clockFontScalePercent = v.toInt()) } }.root)

                addView(NovaUiKit.divider(ctx, 6f))
                val prefixRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                tvPulsePrefixSummary = TextView(ctx).apply {
                    text = formatPrefixLabel(pulseConfig.clockPrefix)
                    setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                prefixRow.addView(tvPulsePrefixSummary)
                prefixRow.addView(NovaUiKit.tonalButton(ctx, "编辑前缀") {
                    showClockPrefixDialog()
                })
                addView(prefixRow)
            })

            // 4. 7-Slot Icon Declutter Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(
                    ctx,
                    "状态栏图标净化（7 槽位）",
                    "隐藏冗余系统图标，Wi-Fi / 蜂窝信号 / 电量安全白名单永不误伤"
                ))
                DeclutterCategory.entries.forEachIndexed { idx, cat ->
                    if (idx > 0) addView(NovaUiKit.divider(ctx, 2f))
                    addView(NovaUiKit.switchRow(
                        ctx,
                        title = cat.title,
                        subtitle = "匹配槽位：${cat.slotHint}",
                        checked = pulseConfig.isCategoryHidden(cat)
                    ) { hidden ->
                        updatePulse {
                            when (cat) {
                                DeclutterCategory.ALARM -> copy(hideAlarm = hidden)
                                DeclutterCategory.VPN -> copy(hideVpn = hidden)
                                DeclutterCategory.NFC -> copy(hideNfc = hidden)
                                DeclutterCategory.BLUETOOTH -> copy(hideBluetooth = hidden)
                                DeclutterCategory.VOLTE -> copy(hideVolte = hidden)
                                DeclutterCategory.HOTSPOT -> copy(hideHotspot = hidden)
                                DeclutterCategory.ZEN -> copy(hideZen = hidden)
                            }
                        }
                    }.root)
                }
            })
        }
    }

    private fun updatePulse(transform: PulseBarConfig.() -> PulseBarConfig) {
        pulseConfig = pulseConfig.transform().normalized()
        NovaServiceBridge.savePulseBarConfig(pulseConfig)
        renderPulseBarPreview()
    }

    private fun renderPulseBarPreview(animateBattery: Boolean = false) {
        val ctx = context ?: return
        val bgColor = NovaUiKit.color(
            ctx,
            if (pulsePreviewDarkBg) R.color.preview_screen_dark else R.color.preview_screen_light
        )
        val fgColor = NovaUiKit.color(
            ctx,
            if (pulsePreviewDarkBg) R.color.preview_fg_on_dark else R.color.preview_fg_on_light
        )
        pulsePreviewFrame.background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = NovaUiKit.dpF(ctx, 14f)
            setStroke(NovaUiKit.dp(ctx, 1f).coerceAtLeast(1), NovaUiKit.color(ctx, R.color.card_stroke))
        }
        tvPulsePreviewClock.setTextColor(fgColor)
        tvPulsePreviewSignal.setTextColor(fgColor)
        tvPulsePreviewBattery.setTextColor(fgColor)
        tvPulsePreviewBattery.text = if (pulsePreviewCharging) "⚡${pulsePreviewBattery}%" else "${pulsePreviewBattery}%"

        pulseBatteryBarView.applyConfig(pulseConfig)
        pulseBatteryBarView.setPreviewBatteryState(pulsePreviewBattery, pulsePreviewCharging, animateBattery)

        val chipBg = if (pulsePreviewDarkBg) Color.argb(46, 255, 255, 255) else Color.argb(26, 15, 23, 42)
        for ((cat, tv) in declutterPreviewBadges) {
            val hidden = pulseConfig.moduleEnabled && pulseConfig.isCategoryHidden(cat)
            tv.visibility = if (hidden) View.GONE else View.VISIBLE
            tv.setTextColor(fgColor)
            tv.background = GradientDrawable().apply {
                setColor(chipBg)
                cornerRadius = NovaUiKit.dpF(ctx, 4f)
            }
        }
        tvPulsePrefixSummary.text = formatPrefixLabel(pulseConfig.clockPrefix)
        updatePulseClockPreview()
    }

    private fun updatePulseClockPreview() {
        val baseSp = 12.5f
        val effectiveSp = if (pulseConfig.moduleEnabled && pulseConfig.clockEnabled) {
            baseSp * (pulseConfig.clockFontScalePercent / 100f)
        } else {
            baseSp
        }
        tvPulsePreviewClock.setTextSize(TypedValue.COMPLEX_UNIT_SP, effectiveSp)
        tvPulsePreviewClock.setTypeface(
            null,
            if (pulseConfig.moduleEnabled && pulseConfig.clockEnabled && pulseConfig.clockBold) {
                Typeface.BOLD
            } else {
                Typeface.NORMAL
            }
        )
        tvPulsePreviewClock.fontFeatureSettings =
            if (pulseConfig.moduleEnabled && pulseConfig.clockEnabled && pulseConfig.clockTabularNums) "tnum" else null

        val cal = Calendar.getInstance()
        tvPulsePreviewClock.text = if (pulseConfig.moduleEnabled && pulseConfig.clockEnabled) {
            ClockFormatter.format(cal, pulseConfig, is24Hour = true)
        } else {
            String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        }
    }

    private fun formatPrefixLabel(prefix: String): String =
        if (prefix.isBlank()) "自定义前缀：（未设置）" else "自定义前缀：「$prefix」"

    private fun showClockPrefixDialog() {
        val ctx = context ?: return
        val input = EditText(ctx).apply {
            setText(pulseConfig.clockPrefix)
            hint = "如 ✦、NOVA 或留空（最多 12 字）"
            setSingleLine(true)
        }
        val wrap = FrameLayout(ctx).apply {
            val p = NovaUiKit.dp(ctx, 20f)
            setPadding(p, NovaUiKit.dp(ctx, 8f), p, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("自定义状态栏时钟前缀")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                updatePulse { copy(clockPrefix = input.text?.toString().orEmpty()) }
            }
            .setNeutralButton("清空") { _, _ ->
                updatePulse { copy(clockPrefix = "") }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // =========================================================================
    // Panel 1: LiquidNav (灵动小白条)
    // =========================================================================

    private fun buildLiquidNavPanel(ctx: Context): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            // 1. Live Interactive LiquidNavView Preview Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(
                    ctx,
                    "底部手势小白条实时互动预览",
                    "轻触或左右滑动下方小白条即可体验液态触控微光与音乐声波律动"
                ))

                val bgToggle = NovaUiKit.segmentedToggle(
                    ctx,
                    labels = listOf(getString(R.string.preview_dark_bg), getString(R.string.preview_light_bg)),
                    initialIndex = 0,
                    bottomMarginDp = 10f
                ) { idx ->
                    liquidPreviewDarkBg = (idx == 0)
                    renderLiquidNavPreview(animateBackdrop = true)
                }
                addView(bgToggle.root)

                liquidPreviewBox = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        NovaUiKit.dp(ctx, 138f)
                    )
                    clipToOutline = true
                }

                // Mock app content skeleton inside phone bottom preview
                val skeletonCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(
                        NovaUiKit.dp(ctx, 18f),
                        NovaUiKit.dp(ctx, 16f),
                        NovaUiKit.dp(ctx, 18f),
                        NovaUiKit.dp(ctx, 44f)
                    )
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                liquidSkeletonTop = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(NovaUiKit.dp(ctx, 140f), NovaUiKit.dp(ctx, 12f))
                }
                liquidSkeletonMid = View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        NovaUiKit.dp(ctx, 26f)
                    ).apply {
                        topMargin = NovaUiKit.dp(ctx, 10f)
                    }
                }
                tvLiquidHint = TextView(ctx).apply {
                    text = "轻触或滑动下方小白条体验触控流光"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setPadding(0, NovaUiKit.dp(ctx, 8f), 0, 0)
                }
                skeletonCol.addView(liquidSkeletonTop)
                skeletonCol.addView(liquidSkeletonMid)
                skeletonCol.addView(tvLiquidHint)

                liquidNavView = LiquidNavView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        NovaUiKit.dp(ctx, 44f),
                        Gravity.BOTTOM
                    )
                }

                liquidPreviewBox.addView(skeletonCol)
                liquidPreviewBox.addView(liquidNavView)
                addView(liquidPreviewBox)

                addView(NovaUiKit.vSpace(ctx, 10f))

                val actionRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                val btnMusicSim = NovaUiKit.tonalButton(ctx, "模拟音乐律动：关") {}
                btnMusicSim.setOnClickListener {
                    liquidPreviewMusic = !liquidPreviewMusic
                    btnMusicSim.text = if (liquidPreviewMusic) "模拟音乐律动：开" else "模拟音乐律动：关"
                    liquidNavView.setSimulatedMusicActive(liquidPreviewMusic)
                }
                btnMusicSim.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

                val btnTouchTest = NovaUiKit.outlinedButton(ctx, "触发触控流光") {
                    liquidNavView.triggerTouchGlow(0.5f)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                actionRow.addView(btnMusicSim)
                actionRow.addView(NovaUiKit.hSpace(ctx, 8f))
                actionRow.addView(btnTouchTest)
                addView(actionRow)
            })

            // 2. Pill Style & Dimensions Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "视觉主题与几何尺寸", "6 款液态流光风格，隐形模式依然完整保留全屏手势"))

                swLiquidMaster = NovaUiKit.switchRow(
                    ctx,
                    "启用 LiquidNav 灵动小白条",
                    "实时接管系统底部导航手势胶囊渲染",
                    checked = liquidConfig.enabled
                ) { v -> updateLiquid { copy(enabled = v) } }
                addView(swLiquidMaster.root)
                addView(NovaUiKit.divider(ctx, 6f))

                val styleSwatches = mapOf(
                    PillStyle.AUTO to 0xFFE2E8F0.toInt(),
                    PillStyle.AURORA to 0xFF818CF8.toInt(),
                    PillStyle.GLACIER to 0xFF38BDF8.toInt(),
                    PillStyle.CYBER to 0xFFFF2E93.toInt(),
                    PillStyle.AMBER to 0xFFF59E0B.toInt(),
                    PillStyle.STEALTH to 0xFF64748B.toInt()
                )
                addView(NovaUiKit.chipSelector(
                    ctx,
                    PillStyle.entries.map { NovaUiKit.ChipItem(it.displayName, styleSwatches[it]) },
                    selectedIndex = PillStyle.entries.indexOf(liquidConfig.style)
                ) { idx ->
                    updateLiquid { copy(style = PillStyle.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    CornerStyle.entries.map { NovaUiKit.ChipItem(it.displayName) },
                    selectedIndex = CornerStyle.entries.indexOf(liquidConfig.cornerStyle)
                ) { idx ->
                    updateLiquid { copy(cornerStyle = CornerStyle.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "小白条宽度",
                    valueFrom = LiquidNavConfig.MIN_WIDTH_DP,
                    valueTo = LiquidNavConfig.MAX_WIDTH_DP,
                    stepSize = 4f,
                    initialValue = liquidConfig.widthDp,
                    formatter = { "${it.toInt()} dp" }
                ) { v -> updateLiquid { copy(widthDp = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "小白条厚度",
                    valueFrom = LiquidNavConfig.MIN_THICKNESS_DP,
                    valueTo = LiquidNavConfig.MAX_THICKNESS_DP,
                    stepSize = 0.5f,
                    initialValue = liquidConfig.thicknessDp,
                    formatter = { String.format(Locale.US, "%.1f dp", it) }
                ) { v -> updateLiquid { copy(thicknessDp = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "距屏幕底缘高度",
                    valueFrom = LiquidNavConfig.MIN_BOTTOM_OFFSET_DP,
                    valueTo = LiquidNavConfig.MAX_BOTTOM_OFFSET_DP,
                    stepSize = 1f,
                    initialValue = liquidConfig.bottomOffsetDp,
                    formatter = { "${it.toInt()} dp" }
                ) { v -> updateLiquid { copy(bottomOffsetDp = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "不透明度",
                    valueFrom = LiquidNavConfig.MIN_OPACITY_PERCENT.toFloat(),
                    valueTo = LiquidNavConfig.MAX_OPACITY_PERCENT.toFloat(),
                    stepSize = 2f,
                    initialValue = liquidConfig.opacityPercent.toFloat(),
                    formatter = { "${it.toInt()}%" }
                ) { v -> updateLiquid { copy(opacityPercent = v.toInt()) } }.root)
            })

            // 3. Music Rhythm, Touch Glow & OLED Protection Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "动态交互与 OLED 护屏"))

                addView(NovaUiKit.switchRow(
                    ctx,
                    "音乐律动波形",
                    "播放音乐时底部小白条化作灵动声波起伏",
                    checked = liquidConfig.musicRhythmEnabled
                ) { v -> updateLiquid { copy(musicRhythmEnabled = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    title = "律动灵敏度",
                    valueFrom = LiquidNavConfig.MIN_MUSIC_SENSITIVITY.toFloat(),
                    valueTo = LiquidNavConfig.MAX_MUSIC_SENSITIVITY.toFloat(),
                    stepSize = 5f,
                    initialValue = liquidConfig.musicSensitivity.toFloat(),
                    formatter = { "${it.toInt()}%" }
                ) { v -> updateLiquid { copy(musicSensitivity = v.toInt()) } }.root)

                addView(NovaUiKit.divider(ctx, 4f))
                addView(NovaUiKit.switchRow(
                    ctx,
                    "触控上滑流光反馈",
                    "手指接触底部手势区触发局部高光涟漪",
                    checked = liquidConfig.touchGlowEnabled
                ) { v -> updateLiquid { copy(touchGlowEnabled = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "OLED 像素微移防烧屏",
                    "每 3 分钟在 ±2px / ±1.5px 范围内无感漂移",
                    checked = liquidConfig.oledBurnInProtection
                ) { v -> updateLiquid { copy(oledBurnInProtection = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "横屏沉浸自动隐藏",
                    "横屏看视频或玩游戏时自动隐藏底部小白条",
                    checked = liquidConfig.hideInLandscape
                ) { v -> updateLiquid { copy(hideInLandscape = v) } }.root)
            })
        }
    }

    private fun updateLiquid(transform: LiquidNavConfig.() -> LiquidNavConfig) {
        liquidConfig = liquidConfig.transform().sanitized()
        NovaServiceBridge.saveLiquidNavConfig(liquidConfig)
        renderLiquidNavPreview(animateBackdrop = false)
    }

    private fun renderLiquidNavPreview(animateBackdrop: Boolean = false) {
        val ctx = context ?: return
        val bgColor = NovaUiKit.color(
            ctx,
            if (liquidPreviewDarkBg) R.color.preview_screen_dark else R.color.preview_screen_light
        )
        val skelColor = NovaUiKit.color(
            ctx,
            if (liquidPreviewDarkBg) R.color.preview_skeleton_dark else R.color.preview_skeleton_light
        )
        val hintColor = if (liquidPreviewDarkBg) Color.argb(175, 226, 232, 240) else Color.argb(175, 30, 41, 59)

        liquidPreviewBox.background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = NovaUiKit.dpF(ctx, 16f)
            setStroke(NovaUiKit.dp(ctx, 1f).coerceAtLeast(1), NovaUiKit.color(ctx, R.color.card_stroke))
        }
        liquidSkeletonTop.background = GradientDrawable().apply {
            setColor(skelColor)
            cornerRadius = NovaUiKit.dpF(ctx, 6f)
        }
        liquidSkeletonMid.background = GradientDrawable().apply {
            setColor(skelColor)
            cornerRadius = NovaUiKit.dpF(ctx, 10f)
        }
        tvLiquidHint.setTextColor(hintColor)

        liquidNavView.setConfig(liquidConfig)
        val targetDarkIntensity = if (liquidPreviewDarkBg) 0f else 1f
        if (animateBackdrop) {
            liquidNavView.animateDarkIntensity(targetDarkIntensity)
        } else {
            liquidNavView.setDarkIntensity(targetDarkIntensity)
        }
    }
}
