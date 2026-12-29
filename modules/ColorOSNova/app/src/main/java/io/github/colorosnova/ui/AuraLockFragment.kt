package io.github.colorosnova.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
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
import io.github.colorosnova.model.edgeaura.AppColorResolver
import io.github.colorosnova.model.edgeaura.AuraStyle
import io.github.colorosnova.model.edgeaura.AuraTheme
import io.github.colorosnova.model.edgeaura.ChargeColorMapper
import io.github.colorosnova.model.edgeaura.EdgeAuraConfig
import io.github.colorosnova.model.edgeaura.EdgeAuraPrefKeys
import io.github.colorosnova.model.lockzen.BadgeStyle
import io.github.colorosnova.model.lockzen.CardStyle
import io.github.colorosnova.model.lockzen.ClampRules
import io.github.colorosnova.model.lockzen.ClockGradientPreset
import io.github.colorosnova.model.lockzen.LockZenConfig
import io.github.colorosnova.model.lockzen.QuoteCategory
import io.github.colorosnova.model.lockzen.RotationPolicy
import io.github.colorosnova.model.lockzen.ZenQuotes
import io.github.colorosnova.render.ClockStyleHelper
import io.github.colorosnova.render.EdgeAuraView
import io.github.colorosnova.render.ZenQuoteBannerView
import java.util.Locale

/**
 * Tab 4: AuraLock — unified controller with segmented toggle for:
 *  - Panel 0: EdgeAura (曲面极光) with live EdgeAuraView OLED phone preview + SystemUI live triggers
 *  - Panel 1: LockZen (禅意锁屏) with live lockscreen clock + ZenQuoteBannerView + declutter preview
 */
class AuraLockFragment : Fragment() {

    private var activeSubPanel: Int = 0
    private lateinit var subToggle: NovaUiKit.SegmentedToggleHandle
    private lateinit var edgeAuraPanel: LinearLayout
    private lateinit var lockZenPanel: LinearLayout

    // EdgeAura state & views
    private var edgeConfig: EdgeAuraConfig = EdgeAuraConfig.DEFAULT
    private var previewStyleOverride: AuraStyle? = null
    private var previewPaletteOverride: IntArray? = null
    private var previewOverrideLabel: String = ""

    private lateinit var edgeAuraPreviewView: EdgeAuraView
    private lateinit var tvEdgePreviewTag: TextView
    private lateinit var tvEdgeStyleDesc: TextView
    private lateinit var swEdgeMaster: NovaUiKit.SwitchHandle

    // LockZen state & views
    private var zenConfig: LockZenConfig = LockZenConfig()
    private var previewScreenOnCount: Int = 0

    private lateinit var tvZenPreviewCarrier: TextView
    private lateinit var tvZenPreviewClock: TextView
    private lateinit var zenPreviewBanner: ZenQuoteBannerView
    private lateinit var tvZenPreviewIndication: TextView
    private lateinit var tvZenShortcutLeft: TextView
    private lateinit var tvZenShortcutRight: TextView
    private lateinit var swZenMaster: NovaUiKit.SwitchHandle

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

        edgeConfig = NovaServiceBridge.loadEdgeAuraConfig()
        zenConfig = NovaServiceBridge.loadLockZenConfig()

        subToggle = NovaUiKit.segmentedToggle(
            ctx,
            labels = listOf("曲面极光 · EdgeAura", "禅意锁屏 · LockZen"),
            initialIndex = activeSubPanel,
            bottomMarginDp = 14f
        ) { idx ->
            activeSubPanel = idx
            applySubPanelVisibility()
        }
        col.addView(subToggle.root)

        edgeAuraPanel = buildEdgeAuraPanel(ctx)
        lockZenPanel = buildLockZenPanel(ctx)
        col.addView(edgeAuraPanel)
        col.addView(lockZenPanel)

        applySubPanelVisibility()
        renderEdgeAuraPreview()
        renderLockZenPreview(animateQuote = false)
        return root
    }

    override fun onResume() {
        super.onResume()
        if (view != null) {
            syncExternalChanges()
            updateEdgePreviewActiveState()
        }
    }

    override fun onPause() {
        if (::edgeAuraPreviewView.isInitialized) {
            edgeAuraPreviewView.setPreviewActive(false)
        }
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            syncExternalChanges()
        }
        updateEdgePreviewActiveState()
    }

    private fun syncExternalChanges() {
        edgeConfig = NovaServiceBridge.loadEdgeAuraConfig()
        zenConfig = NovaServiceBridge.loadLockZenConfig()
        swEdgeMaster.setCheckedSilent(edgeConfig.enabled)
        swZenMaster.setCheckedSilent(zenConfig.moduleEnabled)
        renderEdgeAuraPreview()
        renderLockZenPreview(animateQuote = false)
    }

    private fun applySubPanelVisibility() {
        edgeAuraPanel.visibility = if (activeSubPanel == 0) View.VISIBLE else View.GONE
        lockZenPanel.visibility = if (activeSubPanel == 1) View.VISIBLE else View.GONE
        updateEdgePreviewActiveState()
    }

    private fun updateEdgePreviewActiveState() {
        if (!::edgeAuraPreviewView.isInitialized) return
        val shouldAnimate = isAdded && isResumed && !isHidden && activeSubPanel == 0 && edgeConfig.enabled
        edgeAuraPreviewView.setPreviewActive(shouldAnimate)
    }

    // =========================================================================
    // Panel 0: EdgeAura (曲面极光)
    // =========================================================================

    private fun buildEdgeAuraPanel(ctx: Context): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            // 1. Live Phone OLED EdgeAuraView Preview Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(
                    ctx,
                    "曲面极光实时渲染预览",
                    "与 SystemUI 悬浮层共享同一硬件加速 EdgeAuraView 渲染引擎"
                ))

                val phoneFrame = FrameLayout(ctx).apply {
                    background = GradientDrawable().apply {
                        setColor(0xFF060913.toInt())
                        cornerRadius = NovaUiKit.dpF(ctx, 26f)
                        setStroke(NovaUiKit.dp(ctx, 1.5f), 0xFF1E293B.toInt())
                    }
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(
                        NovaUiKit.dp(ctx, 200f),
                        NovaUiKit.dp(ctx, 290f)
                    ).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                }

                // Punch-hole camera indicator
                phoneFrame.addView(View(ctx).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0xFF1E293B.toInt())
                    }
                    layoutParams = FrameLayout.LayoutParams(
                        NovaUiKit.dp(ctx, 10f),
                        NovaUiKit.dp(ctx, 10f),
                        Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    ).apply {
                        topMargin = NovaUiKit.dp(ctx, 10f)
                    }
                })

                val mockContent = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                mockContent.addView(TextView(ctx).apply {
                    text = "09:41"
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                    setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL))
                    gravity = Gravity.CENTER
                })
                tvEdgePreviewTag = TextView(ctx).apply {
                    setTextColor(0xCC94A3B8.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    gravity = Gravity.CENTER
                    setPadding(NovaUiKit.dp(ctx, 14f), NovaUiKit.dp(ctx, 6f), NovaUiKit.dp(ctx, 14f), 0)
                }
                mockContent.addView(tvEdgePreviewTag)
                phoneFrame.addView(mockContent)

                edgeAuraPreviewView = EdgeAuraView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setPreviewMode(true, scaleFactor = 0.56f)
                }
                phoneFrame.addView(edgeAuraPreviewView)
                addView(phoneFrame)

                addView(NovaUiKit.vSpace(ctx, 12f))

                // Preview mode quick buttons
                val previewChips = NovaUiKit.chipSelector(
                    ctx,
                    listOf(
                        NovaUiKit.ChipItem("当前主题"),
                        NovaUiKit.ChipItem("微信绿", AppColorResolver.WECHAT.colorInt),
                        NovaUiKit.ChipItem("B站粉", AppColorResolver.BILIBILI.colorInt),
                        NovaUiKit.ChipItem("快充涌动", ChargeColorMapper.primaryColorForBatteryLevel(68))
                    ),
                    selectedIndex = 0
                ) { idx ->
                    when (idx) {
                        0 -> {
                            previewStyleOverride = null
                            previewPaletteOverride = null
                            previewOverrideLabel = ""
                        }
                        1 -> {
                            previewStyleOverride = null
                            previewPaletteOverride = AppColorResolver.buildNeonPalette(AppColorResolver.WECHAT.colorInt)
                            previewOverrideLabel = "微信品牌色预览"
                        }
                        2 -> {
                            previewStyleOverride = null
                            previewPaletteOverride = AppColorResolver.buildNeonPalette(AppColorResolver.BILIBILI.colorInt)
                            previewOverrideLabel = "哔哩哔哩品牌色预览"
                        }
                        3 -> {
                            previewStyleOverride = AuraStyle.CHARGE_SURGE
                            previewPaletteOverride = ChargeColorMapper.paletteForBatteryLevel(68)
                            previewOverrideLabel = "充电流光涌动预览"
                        }
                    }
                    renderEdgeAuraPreview()
                }
                addView(previewChips.group)

                addView(NovaUiKit.divider(ctx, 8f))

                addView(TextView(ctx).apply {
                    text = "实机系统界面即时点亮测试（通过 RemotePreferences 推送至 SystemUI）"
                    setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(0, 0, 0, NovaUiKit.dp(ctx, 8f))
                })

                val testRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                testRow.addView(NovaUiKit.tonalButton(ctx, "通知光效") {
                    fireRealEdgeTest(EdgeAuraPrefKeys.TEST_TYPE_NOTIFY, "通知光效")
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
                testRow.addView(NovaUiKit.hSpace(ctx, 6f))
                testRow.addView(NovaUiKit.tonalButton(ctx, "充电涌动") {
                    fireRealEdgeTest(EdgeAuraPrefKeys.TEST_TYPE_CHARGE, "充电流光")
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
                testRow.addView(NovaUiKit.hSpace(ctx, 6f))
                testRow.addView(NovaUiKit.outlinedButton(ctx, "微信") {
                    fireRealEdgeTest(EdgeAuraPrefKeys.TEST_TYPE_WECHAT, "微信品牌极光")
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f) })
                testRow.addView(NovaUiKit.hSpace(ctx, 6f))
                testRow.addView(NovaUiKit.outlinedButton(ctx, "B站") {
                    fireRealEdgeTest(EdgeAuraPrefKeys.TEST_TYPE_BILI, "B站品牌极光")
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f) })
                addView(testRow)
            })

            // 2. Style, Theme & Trigger Rules Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "光效样式与霓虹配色", "支持 4 种原生极光轨迹与 6 套精选高饱和配色"))

                swEdgeMaster = NovaUiKit.switchRow(
                    ctx,
                    "启用 EdgeAura 曲面极光",
                    "总开关，支持通知与插电充电独立触发",
                    checked = edgeConfig.enabled
                ) { v ->
                    updateEdge { copy(enabled = v) }
                    updateEdgePreviewActiveState()
                }
                addView(swEdgeMaster.root)
                addView(NovaUiKit.divider(ctx, 6f))

                addView(NovaUiKit.chipSelector(
                    ctx,
                    AuraStyle.entries.map { NovaUiKit.ChipItem(it.displayName) },
                    selectedIndex = AuraStyle.entries.indexOf(edgeConfig.style)
                ) { idx ->
                    updateEdge { copy(style = AuraStyle.entries[idx]) }
                }.group)

                tvEdgeStyleDesc = TextView(ctx).apply {
                    setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, NovaUiKit.dp(ctx, 4f), 0, NovaUiKit.dp(ctx, 8f))
                }
                addView(tvEdgeStyleDesc)

                addView(NovaUiKit.chipSelector(
                    ctx,
                    AuraTheme.entries.map { NovaUiKit.ChipItem(it.displayName, it.accentColor) },
                    selectedIndex = AuraTheme.entries.indexOf(edgeConfig.theme)
                ) { idx ->
                    updateEdge { copy(theme = AuraTheme.entries[idx]) }
                }.group)

                addView(NovaUiKit.divider(ctx, 8f))
                addView(NovaUiKit.switchRow(
                    ctx,
                    "新通知触发极光",
                    "挂钩 NotificationListener 实时响应应用消息",
                    checked = edgeConfig.notifyEnabled
                ) { v -> updateEdge { copy(notifyEnabled = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "接入充电触发流光涌动",
                    "根据当前电量自动切换红/琥珀/翡翠/满电能量色",
                    checked = edgeConfig.chargeEnabled
                ) { v -> updateEdge { copy(chargeEnabled = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "按热门应用品牌自动取色",
                    "内置微信、QQ、B站、微博、支付宝、抖音、网易云、Telegram 等 10 款品牌色",
                    checked = edgeConfig.perAppColorEnabled
                ) { v -> updateEdge { copy(perAppColorEnabled = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "过滤静音 / 常驻后台通知",
                    "自动忽略下载进度、前台服务与静音通知，避免误亮",
                    checked = edgeConfig.ignoreSilentOrOngoing
                ) { v -> updateEdge { copy(ignoreSilentOrOngoing = v) } }.root)
            })

            // 3. Geometry & Timing Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "光带形态与动画节奏"))

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "光带核心线宽",
                    EdgeAuraConfig.MIN_STROKE_WIDTH_DP,
                    EdgeAuraConfig.MAX_STROKE_WIDTH_DP,
                    0.5f,
                    edgeConfig.strokeWidthDp,
                    { String.format(Locale.US, "%.1f dp", it) }
                ) { v -> updateEdge { copy(strokeWidthDp = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "外晕辉光强度",
                    EdgeAuraConfig.MIN_GLOW_INTENSITY.toFloat(),
                    EdgeAuraConfig.MAX_GLOW_INTENSITY.toFloat(),
                    2f,
                    edgeConfig.glowIntensity.toFloat(),
                    { "${it.toInt()}%" }
                ) { v -> updateEdge { copy(glowIntensity = v.toInt()) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "屏幕圆角贴合半径",
                    EdgeAuraConfig.MIN_CORNER_RADIUS_DP,
                    EdgeAuraConfig.MAX_CORNER_RADIUS_DP,
                    2f,
                    edgeConfig.cornerRadiusDp,
                    { "${it.toInt()} dp" }
                ) { v -> updateEdge { copy(cornerRadiusDp = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "流光动画速度",
                    EdgeAuraConfig.MIN_SPEED_MULTIPLIER,
                    EdgeAuraConfig.MAX_SPEED_MULTIPLIER,
                    0.1f,
                    edgeConfig.speedMultiplier,
                    { String.format(Locale.US, "%.1fx", it) }
                ) { v -> updateEdge { copy(speedMultiplier = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "单次点亮持续时长",
                    EdgeAuraConfig.MIN_DURATION_MS.toFloat(),
                    EdgeAuraConfig.MAX_DURATION_MS.toFloat(),
                    250f,
                    edgeConfig.durationMs.toFloat(),
                    { String.format(Locale.US, "%.2f 秒", it / 1000f) }
                ) { v -> updateEdge { copy(durationMs = v.toInt()) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "单次循环圈数",
                    EdgeAuraConfig.MIN_REPEAT_COUNT.toFloat(),
                    EdgeAuraConfig.MAX_REPEAT_COUNT.toFloat(),
                    1f,
                    edgeConfig.repeatCount.toFloat(),
                    { "${it.toInt()} 圈" }
                ) { v -> updateEdge { copy(repeatCount = v.toInt()) } }.root)
            })
        }
    }

    private fun updateEdge(transform: EdgeAuraConfig.() -> EdgeAuraConfig) {
        edgeConfig = edgeConfig.transform().clamped()
        NovaServiceBridge.saveEdgeAuraConfig(edgeConfig)
        renderEdgeAuraPreview()
    }

    private fun renderEdgeAuraPreview() {
        tvEdgeStyleDesc.text = edgeConfig.style.subtitle
        val activeStyle = previewStyleOverride ?: edgeConfig.style
        tvEdgePreviewTag.text = if (!edgeConfig.enabled) {
            "EdgeAura 已关闭"
        } else if (previewOverrideLabel.isNotBlank()) {
            "${activeStyle.displayName} · $previewOverrideLabel"
        } else {
            "${activeStyle.displayName} · ${edgeConfig.theme.displayName}"
        }
        edgeAuraPreviewView.updatePreviewConfig(
            newConfig = edgeConfig,
            styleOverride = previewStyleOverride,
            paletteOverride = previewPaletteOverride
        )
        updateEdgePreviewActiveState()
    }

    private fun fireRealEdgeTest(testType: String, label: String) {
        val ok = NovaServiceBridge.triggerEdgeAuraTest(testType)
        NovaUiKit.toast(
            context,
            if (ok) "已向 SystemUI 推送「$label」实机测试" else "未连接到 LSPosed 服务，无法触发实机光效"
        )
    }

    // =========================================================================
    // Panel 1: LockZen (禅意锁屏)
    // =========================================================================

    private fun buildLockZenPanel(ctx: Context): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            // 1. Live Lockscreen Preview Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(
                    ctx,
                    "禅意锁屏实时预览",
                    "真实渲染渐变锁屏时钟、禅意诗笺卡片与锁屏净化效果"
                ))

                val lockFrame = FrameLayout(ctx).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(
                            0xFF0F172A.toInt(),
                            0xFF1E293B.toInt(),
                            0xFF312E81.toInt(),
                            0xFF134E4A.toInt()
                        )
                    ).apply {
                        cornerRadius = NovaUiKit.dpF(ctx, 22f)
                        setStroke(NovaUiKit.dp(ctx, 1f).coerceAtLeast(1), 0x33FFFFFF)
                    }
                    clipToOutline = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        NovaUiKit.dp(ctx, 290f)
                    )
                }

                // Top status carrier preview
                tvZenPreviewCarrier = TextView(ctx).apply {
                    text = "中国移动 5G"
                    setTextColor(0xCCFFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.START
                    ).apply {
                        setMargins(NovaUiKit.dp(ctx, 16f), NovaUiKit.dp(ctx, 12f), 0, 0)
                    }
                }
                lockFrame.addView(tvZenPreviewCarrier)

                // Center clock + ZenQuoteBannerView stack
                val centerCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    clipChildren = false
                    clipToPadding = false
                    setPadding(NovaUiKit.dp(ctx, 16f), NovaUiKit.dp(ctx, 34f), NovaUiKit.dp(ctx, 16f), NovaUiKit.dp(ctx, 42f))
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }

                tvZenPreviewClock = TextView(ctx).apply {
                    text = "09:41"
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 54f)
                    setTypeface(Typeface.create("sans-serif-thin", Typeface.BOLD))
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                }
                ClockStyleHelper.ensureBoundsSyncListener(tvZenPreviewClock) { zenConfig }
                centerCol.addView(tvZenPreviewClock)

                centerCol.addView(NovaUiKit.vSpace(ctx, 10f))

                zenPreviewBanner = ZenQuoteBannerView(ctx, previewMode = true).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                centerCol.addView(zenPreviewBanner)
                lockFrame.addView(centerCol)

                // Bottom lockscreen indication & shortcuts preview
                val bottomBar = FrameLayout(ctx).apply {
                    setPadding(NovaUiKit.dp(ctx, 18f), 0, NovaUiKit.dp(ctx, 18f), NovaUiKit.dp(ctx, 14f))
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM
                    )
                }
                tvZenShortcutLeft = createLockShortcutBadge(ctx, "☀").apply {
                    layoutParams = FrameLayout.LayoutParams(
                        NovaUiKit.dp(ctx, 32f),
                        NovaUiKit.dp(ctx, 32f),
                        Gravity.START or Gravity.CENTER_VERTICAL
                    )
                }
                tvZenPreviewIndication = TextView(ctx).apply {
                    text = "上滑或轻触指纹解锁"
                    setTextColor(0xB3FFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER
                    )
                }
                tvZenShortcutRight = createLockShortcutBadge(ctx, "◎").apply {
                    layoutParams = FrameLayout.LayoutParams(
                        NovaUiKit.dp(ctx, 32f),
                        NovaUiKit.dp(ctx, 32f),
                        Gravity.END or Gravity.CENTER_VERTICAL
                    )
                }
                bottomBar.addView(tvZenShortcutLeft)
                bottomBar.addView(tvZenPreviewIndication)
                bottomBar.addView(tvZenShortcutRight)
                lockFrame.addView(bottomBar)

                addView(lockFrame)

                addView(NovaUiKit.vSpace(ctx, 10f))

                val previewBtnRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                previewBtnRow.addView(NovaUiKit.tonalButton(ctx, "换一句预览 ✦") {
                    previewScreenOnCount++
                    renderLockZenPreview(animateQuote = true)
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
                previewBtnRow.addView(NovaUiKit.hSpace(ctx, 8f))
                previewBtnRow.addView(NovaUiKit.outlinedButton(ctx, "编辑自定义语录") {
                    showCustomQuotesDialog()
                }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
                addView(previewBtnRow)
            })

            // 2. Quote Banner Settings Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "禅意语录与诗笺排版", "内置 50 首古诗词 · 24 条禅语 · 22 条英文格言 + 自定义词库"))

                swZenMaster = NovaUiKit.switchRow(
                    ctx,
                    "启用 LockZen 禅意锁屏",
                    "总开关，自动注入 ColorOS 锁屏时钟容器",
                    checked = zenConfig.moduleEnabled
                ) { v -> updateZen { copy(moduleEnabled = v) } }
                addView(swZenMaster.root)
                addView(NovaUiKit.divider(ctx, 4f))

                addView(NovaUiKit.switchRow(
                    ctx,
                    "显示锁屏诗词 / 禅意语录卡片",
                    null,
                    checked = zenConfig.quoteEnabled
                ) { v -> updateZen { copy(quoteEnabled = v) } }.root)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    QuoteCategory.entries.map { NovaUiKit.ChipItem(it.displayName) },
                    selectedIndex = QuoteCategory.entries.indexOf(zenConfig.quoteCategory)
                ) { idx ->
                    updateZen { copy(quoteCategory = QuoteCategory.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    RotationPolicy.entries.map { NovaUiKit.ChipItem("轮换：${it.displayName}") },
                    selectedIndex = RotationPolicy.entries.indexOf(zenConfig.rotationPolicy)
                ) { idx ->
                    updateZen { copy(rotationPolicy = RotationPolicy.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    CardStyle.entries.map { NovaUiKit.ChipItem("卡片：${it.displayName}") },
                    selectedIndex = CardStyle.entries.indexOf(zenConfig.cardStyle)
                ) { idx ->
                    updateZen { copy(cardStyle = CardStyle.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    BadgeStyle.entries.map { NovaUiKit.ChipItem("眉饰：${it.displayName}") },
                    selectedIndex = BadgeStyle.entries.indexOf(zenConfig.badgeStyle)
                ) { idx ->
                    updateZen { copy(badgeStyle = BadgeStyle.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.sliderRow(
                    ctx,
                    "语录字号",
                    ClampRules.MIN_FONT_SIZE_SP,
                    ClampRules.MAX_FONT_SIZE_SP,
                    0.5f,
                    zenConfig.quoteFontSizeSp,
                    { String.format(Locale.US, "%.1f sp", it) }
                ) { v -> updateZen { copy(quoteFontSizeSp = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "字间距",
                    ClampRules.MIN_LETTER_SPACING,
                    ClampRules.MAX_LETTER_SPACING,
                    0.02f,
                    zenConfig.quoteLetterSpacing,
                    { String.format(Locale.US, "%.2f em", it) }
                ) { v -> updateZen { copy(quoteLetterSpacing = v) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "卡片不透明度",
                    ClampRules.MIN_QUOTE_OPACITY.toFloat(),
                    ClampRules.MAX_QUOTE_OPACITY.toFloat(),
                    2f,
                    zenConfig.quoteOpacity.toFloat(),
                    { "${it.toInt()}%" }
                ) { v -> updateZen { copy(quoteOpacity = v.toInt()) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "垂直位置偏移 (Y)",
                    ClampRules.MIN_Y_OFFSET_DP.toFloat(),
                    ClampRules.MAX_Y_OFFSET_DP.toFloat(),
                    6f,
                    zenConfig.quoteYOffsetDp.toFloat(),
                    { "${if (it > 0) "+" else ""}${it.toInt()} dp" }
                ) { v -> updateZen { copy(quoteYOffsetDp = v.toInt()) } }.root)
            })

            // 3. Lockscreen Clock Aesthetics Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "锁屏渐变时钟美学", "为原生 ColorOS 锁屏数字时钟赋予晨曦/冰川/极光渐变与柔影"))

                addView(NovaUiKit.switchRow(
                    ctx,
                    "启用时钟渐变着色与柔影",
                    null,
                    checked = zenConfig.clockGradientEnabled
                ) { v -> updateZen { copy(clockGradientEnabled = v) } }.root)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.chipSelector(
                    ctx,
                    ClockGradientPreset.entries.map { NovaUiKit.ChipItem(it.displayName, it.midColor) },
                    selectedIndex = ClockGradientPreset.entries.indexOf(zenConfig.clockGradientPreset)
                ) { idx ->
                    updateZen { copy(clockGradientPreset = ClockGradientPreset.entries[idx]) }
                }.group)

                addView(NovaUiKit.vSpace(ctx, 6f))
                addView(NovaUiKit.sliderRow(
                    ctx,
                    "时钟缩放比例",
                    ClampRules.MIN_CLOCK_SCALE_PERCENT.toFloat(),
                    ClampRules.MAX_CLOCK_SCALE_PERCENT.toFloat(),
                    5f,
                    zenConfig.clockScalePercent.toFloat(),
                    { "${it.toInt()}%" }
                ) { v -> updateZen { copy(clockScalePercent = v.toInt()) } }.root)

                addView(NovaUiKit.sliderRow(
                    ctx,
                    "时钟不透明度",
                    ClampRules.MIN_CLOCK_OPACITY.toFloat(),
                    ClampRules.MAX_CLOCK_OPACITY.toFloat(),
                    5f,
                    zenConfig.clockOpacity.toFloat(),
                    { "${it.toInt()}%" }
                ) { v -> updateZen { copy(clockOpacity = v.toInt()) } }.root)
            })

            // 4. Lockscreen Declutter Card
            addView(NovaUiKit.card(ctx) {
                addView(NovaUiKit.sectionTitle(ctx, "锁屏界面净化"))

                addView(NovaUiKit.switchRow(
                    ctx,
                    "隐藏锁屏左上角运营商名称",
                    null,
                    checked = zenConfig.hideCarrier
                ) { v -> updateZen { copy(hideCarrier = v) } }.root)
                addView(NovaUiKit.switchRow(
                    ctx,
                    "隐藏底部解锁提示文案",
                    null,
                    checked = zenConfig.hideIndication
                ) { v -> updateZen { copy(hideIndication = v) } }.root)
                addView(NovaUiKit.sliderRow(
                    ctx,
                    "底部左右快捷图标不透明度",
                    ClampRules.MIN_SHORTCUT_OPACITY.toFloat(),
                    ClampRules.MAX_SHORTCUT_OPACITY.toFloat(),
                    5f,
                    zenConfig.shortcutOpacity.toFloat(),
                    { "${it.toInt()}%" }
                ) { v -> updateZen { copy(shortcutOpacity = v.toInt()) } }.root)
            })
        }
    }

    private fun createLockShortcutBadge(ctx: Context, glyph: String): TextView {
        return TextView(ctx).apply {
            text = glyph
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(66, 255, 255, 255))
            }
        }
    }

    private fun updateZen(transform: LockZenConfig.() -> LockZenConfig) {
        zenConfig = zenConfig.transform().sanitized()
        NovaServiceBridge.saveLockZenConfig(zenConfig)
        renderLockZenPreview(animateQuote = false)
    }

    private fun renderLockZenPreview(animateQuote: Boolean) {
        val cfg = zenConfig.sanitized()
        ClockStyleHelper.applyStyle(tvZenPreviewClock, cfg, applyTransform = true)

        val previewPolicy = if (animateQuote) RotationPolicy.SCREEN_ON else cfg.rotationPolicy
        val quote = ZenQuotes.selectQuote(
            category = cfg.quoteCategory,
            policy = previewPolicy,
            customRaw = cfg.customQuotesRaw,
            screenOnCount = previewScreenOnCount
        )
        zenPreviewBanner.applyState(cfg, quote, animateChange = animateQuote)

        tvZenPreviewCarrier.visibility =
            if (cfg.moduleEnabled && cfg.hideCarrier) View.INVISIBLE else View.VISIBLE
        tvZenPreviewIndication.visibility =
            if (cfg.moduleEnabled && cfg.hideIndication) View.INVISIBLE else View.VISIBLE

        val shortcutAlpha = if (cfg.moduleEnabled) cfg.shortcutOpacity / 100f else 1f
        tvZenShortcutLeft.alpha = shortcutAlpha
        tvZenShortcutRight.alpha = shortcutAlpha
    }

    private fun showCustomQuotesDialog() {
        val ctx = context ?: return
        val input = EditText(ctx).apply {
            setText(zenConfig.customQuotesRaw)
            hint = "每行一句，可用「—」分隔作者，例如：\n心如明镜，物来则应 — 禅语"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            maxLines = 9
            gravity = Gravity.TOP or Gravity.START
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        }
        val wrap = FrameLayout(ctx).apply {
            val p = NovaUiKit.dp(ctx, 18f)
            setPadding(p, NovaUiKit.dp(ctx, 8f), p, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle("自定义锁屏语录库")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                updateZen { copy(customQuotesRaw = input.text?.toString().orEmpty()) }
                NovaUiKit.toast(context, "已保存自定义语录")
            }
            .setNeutralButton("填入示例") { _, _ ->
                updateZen {
                    copy(
                        customQuotesRaw = ZenQuotes.DEFAULT_CUSTOM_SAMPLE,
                        quoteCategory = QuoteCategory.CUSTOM
                    )
                }
                NovaUiKit.toast(context, "已填入示例语录并切换至自定义分类")
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
