package io.github.colorosnova.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import io.github.colorosnova.R
import io.github.colorosnova.model.glassdock.GlassConfig
import io.github.colorosnova.model.glassdock.GlassPreset
import io.github.colorosnova.model.glassdock.GlassStyleCalculator
import io.github.colorosnova.render.GlassDockPreviewView

/**
 * Tab 5: GlassDock (桌面毛玻璃美学) — live miniature ColorOS desktop & floating frosted-glass
 * Dock preview, 4 glass presets, geometry/alpha tuning, clean desktop tweaks, and SystemUI
 * notification card & shade scrim glassmorphism controls.
 */
class GlassFragment : Fragment() {

    private var glassConfig: GlassConfig = GlassConfig.DEFAULT
    private var previewDarkMode: Boolean = false

    private lateinit var glassPreviewView: GlassDockPreviewView
    private lateinit var notifPreviewShell: LinearLayout
    private lateinit var notifPreviewCard: LinearLayout
    private lateinit var tvNotifPreviewTitle: TextView
    private lateinit var tvNotifPreviewBody: TextView
    private lateinit var tvPresetSubtitle: TextView

    private lateinit var swMaster: NovaUiKit.SwitchHandle
    private lateinit var swDockEnabled: NovaUiKit.SwitchHandle
    private lateinit var chipPresets: NovaUiKit.ChipSelectorHandle
    private lateinit var slCornerRadius: NovaUiKit.SliderHandle
    private lateinit var slLightAlpha: NovaUiKit.SliderHandle
    private lateinit var slDarkAlpha: NovaUiKit.SliderHandle
    private lateinit var slHorizontalMargin: NovaUiKit.SliderHandle
    private lateinit var slBottomMargin: NovaUiKit.SliderHandle
    private lateinit var swRimHighlight: NovaUiKit.SwitchHandle
    private lateinit var swElevation: NovaUiKit.SwitchHandle

    private lateinit var swHideLabels: NovaUiKit.SwitchHandle
    private lateinit var swHidePageIndicator: NovaUiKit.SwitchHandle
    private lateinit var slIconScale: NovaUiKit.SliderHandle

    private lateinit var swSystemUiEnabled: NovaUiKit.SwitchHandle
    private lateinit var slNotifAlpha: NovaUiKit.SliderHandle
    private lateinit var swNotifBorder: NovaUiKit.SwitchHandle
    private lateinit var slScrimDim: NovaUiKit.SliderHandle

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_scroll_host, container, false)
        val col = root.findViewById<LinearLayout>(R.id.contentColumn)
        val ctx = requireContext()

        glassConfig = NovaServiceBridge.loadGlassDockConfig()

        // 1. Live Desktop & Notification Glassmorphism Preview Card
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "桌面悬浮毛玻璃实时预览",
                "与 ColorOS Launcher Hotseat 共享同一硬件加速 GlassDockDrawable 渲染引擎"
            ))

            val modeToggle = NovaUiKit.segmentedToggle(
                ctx,
                labels = listOf(getString(R.string.preview_light_bg), getString(R.string.preview_dark_bg)),
                initialIndex = if (previewDarkMode) 1 else 0,
                bottomMarginDp = 10f
            ) { idx ->
                previewDarkMode = (idx == 1)
                renderPreview()
            }
            addView(modeToggle.root)

            glassPreviewView = GlassDockPreviewView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    NovaUiKit.dp(ctx, 214f)
                )
            }
            addView(glassPreviewView)

            addView(NovaUiKit.vSpace(ctx, 10f))

            // Compact live notification glass card & shade scrim preview strip
            notifPreviewShell = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                val p = NovaUiKit.dp(ctx, 10f)
                setPadding(p, p, p, p)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            notifPreviewCard = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(
                    NovaUiKit.dp(ctx, 12f),
                    NovaUiKit.dp(ctx, 9f),
                    NovaUiKit.dp(ctx, 12f),
                    NovaUiKit.dp(ctx, 9f)
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            tvNotifPreviewTitle = TextView(ctx).apply {
                text = "星辰美学 · 通知卡片透玻预览"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, Typeface.BOLD)
            }
            tvNotifPreviewBody = TextView(ctx).apply {
                text = "卡片透明度与下拉遮罩暗化比例将同步作用于 SystemUI 通知面板"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, NovaUiKit.dp(ctx, 2f), 0, 0)
            }
            notifPreviewCard.addView(tvNotifPreviewTitle)
            notifPreviewCard.addView(tvNotifPreviewBody)
            notifPreviewShell.addView(notifPreviewCard)
            addView(notifPreviewShell)
        })

        // 2. Floating Glass Dock Engine Card
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "悬浮毛玻璃 Dock 胶囊",
                "四套精选玻璃材质预设，明暗模式独立透明度自适应"
            ))

            swMaster = NovaUiKit.switchRow(
                ctx,
                title = "启用 GlassDock 毛玻璃美学",
                subtitle = "总开关，同时覆盖系统桌面与 SystemUI 通知面板",
                checked = glassConfig.masterEnabled
            ) { v -> updateGlass { copy(masterEnabled = v) } }
            addView(swMaster.root)
            addView(NovaUiKit.divider(ctx, 4f))

            swDockEnabled = NovaUiKit.switchRow(
                ctx,
                title = "显示桌面悬浮毛玻璃 Dock",
                subtitle = "自动匹配 Hotseat 图标高度并动态响应深浅色切换",
                checked = glassConfig.dockEnabled
            ) { v -> updateGlass { copy(dockEnabled = v) } }
            addView(swDockEnabled.root)

            addView(NovaUiKit.vSpace(ctx, 6f))
            val presetSwatches = mapOf(
                GlassPreset.IOS_FROST to 0xFFE2E8F0.toInt(),
                GlassPreset.COLOROS_AURORA to 0xFF60A5FA.toInt(),
                GlassPreset.MIDNIGHT_OBSIDIAN to 0xFF1E293B.toInt(),
                GlassPreset.MINIMAL_OUTLINE to 0xFFCBD5E1.toInt()
            )
            chipPresets = NovaUiKit.chipSelector(
                ctx,
                GlassPreset.entries.map { NovaUiKit.ChipItem(it.displayName, presetSwatches[it]) },
                selectedIndex = GlassPreset.entries.indexOf(glassConfig.preset)
            ) { idx ->
                val targetPreset = GlassPreset.entries[idx]
                glassConfig = glassConfig.withPreset(targetPreset)
                NovaServiceBridge.saveGlassDockConfig(glassConfig)
                syncControlsFromConfig()
                renderPreview()
            }
            addView(chipPresets.group)

            tvPresetSubtitle = TextView(ctx).apply {
                setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, NovaUiKit.dp(ctx, 4f), 0, NovaUiKit.dp(ctx, 6f))
            }
            addView(tvPresetSubtitle)

            slCornerRadius = NovaUiKit.sliderRow(
                ctx,
                title = "Dock 圆角半径",
                valueFrom = GlassStyleCalculator.MIN_CORNER_RADIUS_DP.toFloat(),
                valueTo = GlassStyleCalculator.MAX_CORNER_RADIUS_DP.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.dockCornerRadiusDp.toFloat(),
                formatter = { "${it.toInt()} dp" }
            ) { v -> updateGlass { copy(dockCornerRadiusDp = v.toInt()) } }
            addView(slCornerRadius.root)

            slLightAlpha = NovaUiKit.sliderRow(
                ctx,
                title = "亮色模式玻璃浓度",
                valueFrom = GlassStyleCalculator.MIN_DOCK_ALPHA_PERCENT.toFloat(),
                valueTo = GlassStyleCalculator.MAX_DOCK_ALPHA_PERCENT.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.dockLightAlphaPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v -> updateGlass { copy(dockLightAlphaPercent = v.toInt()) } }
            addView(slLightAlpha.root)

            slDarkAlpha = NovaUiKit.sliderRow(
                ctx,
                title = "暗色模式玻璃浓度",
                valueFrom = GlassStyleCalculator.MIN_DOCK_ALPHA_PERCENT.toFloat(),
                valueTo = GlassStyleCalculator.MAX_DOCK_ALPHA_PERCENT.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.dockDarkAlphaPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v -> updateGlass { copy(dockDarkAlphaPercent = v.toInt()) } }
            addView(slDarkAlpha.root)

            slHorizontalMargin = NovaUiKit.sliderRow(
                ctx,
                title = "左右悬浮缩进边距",
                valueFrom = GlassStyleCalculator.MIN_HORIZONTAL_MARGIN_DP.toFloat(),
                valueTo = GlassStyleCalculator.MAX_HORIZONTAL_MARGIN_DP.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.dockHorizontalMarginDp.toFloat(),
                formatter = { "${it.toInt()} dp" }
            ) { v -> updateGlass { copy(dockHorizontalMarginDp = v.toInt()) } }
            addView(slHorizontalMargin.root)

            slBottomMargin = NovaUiKit.sliderRow(
                ctx,
                title = "底部悬浮抬升边距",
                valueFrom = GlassStyleCalculator.MIN_BOTTOM_MARGIN_DP.toFloat(),
                valueTo = GlassStyleCalculator.MAX_BOTTOM_MARGIN_DP.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.dockBottomMarginDp.toFloat(),
                formatter = { "${it.toInt()} dp" }
            ) { v -> updateGlass { copy(dockBottomMarginDp = v.toInt()) } }
            addView(slBottomMargin.root)

            addView(NovaUiKit.divider(ctx, 4f))

            swRimHighlight = NovaUiKit.switchRow(
                ctx,
                title = "玻璃高光描边与顶缘折射",
                subtitle = "绘制 1dp 晶莹边框与顶部柔光镜面高光带",
                checked = glassConfig.dockRimHighlightEnabled
            ) { v -> updateGlass { copy(dockRimHighlightEnabled = v) } }
            addView(swRimHighlight.root)

            swElevation = NovaUiKit.switchRow(
                ctx,
                title = "悬浮双层柔和阴影",
                subtitle = "增强毛玻璃胶囊与桌面壁纸的层次分离感",
                checked = glassConfig.dockElevationEnabled
            ) { v -> updateGlass { copy(dockElevationEnabled = v) } }
            addView(swElevation.root)
        })

        // 3. Clean Desktop Tweaks Card
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "净桌面视觉微调（Launcher）",
                "仅作用于主屏与 Dock 区域，不影响应用抽屉、搜索与文件夹内容"
            ))

            swHideLabels = NovaUiKit.switchRow(
                ctx,
                title = "隐藏主屏与 Dock 图标名称",
                subtitle = "打造极致留白无字桌面，保留长按与快捷方式功能",
                checked = glassConfig.hideDesktopIconLabels
            ) { v -> updateGlass { copy(hideDesktopIconLabels = v) } }
            addView(swHideLabels.root)
            addView(NovaUiKit.divider(ctx, 4f))

            swHidePageIndicator = NovaUiKit.switchRow(
                ctx,
                title = "隐藏主屏分页指示点",
                subtitle = "移除 Dock 上方的页面小圆点，拉近图标与胶囊间距",
                checked = glassConfig.hidePageIndicator
            ) { v -> updateGlass { copy(hidePageIndicator = v) } }
            addView(swHidePageIndicator.root)
            addView(NovaUiKit.divider(ctx, 4f))

            slIconScale = NovaUiKit.sliderRow(
                ctx,
                title = "桌面图标视觉缩放",
                valueFrom = GlassStyleCalculator.MIN_ICON_SCALE_PERCENT.toFloat(),
                valueTo = GlassStyleCalculator.MAX_ICON_SCALE_PERCENT.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.desktopIconScalePercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v -> updateGlass { copy(desktopIconScalePercent = v.toInt()) } }
            addView(slIconScale.root)
        })

        // 4. SystemUI Notification Glass & Scrim Card
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "通知卡片透玻与遮罩（SystemUI）",
                "柔化下拉通知卡片不透明度与全屏黑遮罩压暗比例"
            ))

            swSystemUiEnabled = NovaUiKit.switchRow(
                ctx,
                title = "启用 SystemUI 透玻增强",
                subtitle = "开启后通知卡片透玻、描边与遮罩柔化即时生效",
                checked = glassConfig.systemUiEnabled
            ) { v -> updateGlass { copy(systemUiEnabled = v) } }
            addView(swSystemUiEnabled.root)
            addView(NovaUiKit.divider(ctx, 4f))

            slNotifAlpha = NovaUiKit.sliderRow(
                ctx,
                title = "通知卡片不透明度",
                valueFrom = GlassStyleCalculator.MIN_NOTIFICATION_ALPHA_PERCENT.toFloat(),
                valueTo = GlassStyleCalculator.MAX_NOTIFICATION_ALPHA_PERCENT.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.notificationCardAlphaPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v -> updateGlass { copy(notificationCardAlphaPercent = v.toInt()) } }
            addView(slNotifAlpha.root)

            swNotifBorder = NovaUiKit.switchRow(
                ctx,
                title = "通知卡片微光玻璃描边",
                subtitle = "为可展开通知卡片添加随预设联动的细腻高光边框",
                checked = glassConfig.notificationGlassBorderEnabled
            ) { v -> updateGlass { copy(notificationGlassBorderEnabled = v) } }
            addView(swNotifBorder.root)
            addView(NovaUiKit.divider(ctx, 4f))

            slScrimDim = NovaUiKit.sliderRow(
                ctx,
                title = "下拉面板背景遮罩暗化比例",
                valueFrom = GlassStyleCalculator.MIN_SCRIM_DIM_PERCENT.toFloat(),
                valueTo = GlassStyleCalculator.MAX_SCRIM_DIM_PERCENT.toFloat(),
                stepSize = 1f,
                initialValue = glassConfig.shadeScrimDimPercent.toFloat(),
                formatter = { "${it.toInt()}%" }
            ) { v -> updateGlass { copy(shadeScrimDimPercent = v.toInt()) } }
            addView(slScrimDim.root)

            addView(NovaUiKit.vSpace(ctx, 8f))

            val btnRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            btnRow.addView(NovaUiKit.outlinedButton(ctx, "恢复默认玻璃参数") {
                glassConfig = GlassConfig.DEFAULT
                NovaServiceBridge.saveGlassDockConfig(glassConfig)
                syncControlsFromConfig()
                renderPreview()
                NovaUiKit.toast(context, "已恢复 GlassDock 默认参数")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(btnRow)
        })

        syncControlsFromConfig()
        renderPreview()
        return root
    }

    override fun onResume() {
        super.onResume()
        if (view != null) {
            glassConfig = NovaServiceBridge.loadGlassDockConfig()
            syncControlsFromConfig()
            renderPreview()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            glassConfig = NovaServiceBridge.loadGlassDockConfig()
            syncControlsFromConfig()
            renderPreview()
        }
    }

    private fun updateGlass(transform: GlassConfig.() -> GlassConfig) {
        glassConfig = glassConfig.transform().clamped()
        NovaServiceBridge.saveGlassDockConfig(glassConfig)
        renderPreview()
    }

    private fun syncControlsFromConfig() {
        swMaster.setCheckedSilent(glassConfig.masterEnabled)
        swDockEnabled.setCheckedSilent(glassConfig.dockEnabled)
        chipPresets.selectSilent(GlassPreset.entries.indexOf(glassConfig.preset))
        slCornerRadius.setValueSilent(glassConfig.dockCornerRadiusDp.toFloat())
        slLightAlpha.setValueSilent(glassConfig.dockLightAlphaPercent.toFloat())
        slDarkAlpha.setValueSilent(glassConfig.dockDarkAlphaPercent.toFloat())
        slHorizontalMargin.setValueSilent(glassConfig.dockHorizontalMarginDp.toFloat())
        slBottomMargin.setValueSilent(glassConfig.dockBottomMarginDp.toFloat())
        swRimHighlight.setCheckedSilent(glassConfig.dockRimHighlightEnabled)
        swElevation.setCheckedSilent(glassConfig.dockElevationEnabled)

        swHideLabels.setCheckedSilent(glassConfig.hideDesktopIconLabels)
        swHidePageIndicator.setCheckedSilent(glassConfig.hidePageIndicator)
        slIconScale.setValueSilent(glassConfig.desktopIconScalePercent.toFloat())

        swSystemUiEnabled.setCheckedSilent(glassConfig.systemUiEnabled)
        slNotifAlpha.setValueSilent(glassConfig.notificationCardAlphaPercent.toFloat())
        swNotifBorder.setCheckedSilent(glassConfig.notificationGlassBorderEnabled)
        slScrimDim.setValueSilent(glassConfig.shadeScrimDimPercent.toFloat())
    }

    private fun renderPreview() {
        val ctx = context ?: return
        tvPresetSubtitle.text = "${glassConfig.preset.displayName} · ${glassConfig.preset.subtitle}"
        glassPreviewView.updatePreview(glassConfig, previewDarkMode)

        // Update compact SystemUI notification card & scrim preview
        val scrimScale = GlassStyleCalculator.resolveScrimScale(glassConfig)
        val baseScrimAlpha = if (previewDarkMode) 0.72f else 0.42f
        val effectiveScrimAlpha = GlassStyleCalculator.applyScrimScale(baseScrimAlpha, scrimScale)
        val scrimBg = GlassStyleCalculator.argb(
            (effectiveScrimAlpha * 255f).toInt().coerceIn(20, 230),
            if (previewDarkMode) 0x0B1020 else 0x1E293B
        )
        notifPreviewShell.background = GradientDrawable().apply {
            setColor(scrimBg)
            cornerRadius = NovaUiKit.dpF(ctx, 16f)
        }

        val notifAlpha = GlassStyleCalculator.resolveNotificationCardAlpha(glassConfig)
        val borderArgb = GlassStyleCalculator.resolveNotificationBorderArgb(glassConfig, previewDarkMode)
        val cardRgb = if (previewDarkMode) 0x1E293B else 0xFFFFFF
        val cardBg = GlassStyleCalculator.argb((notifAlpha * 255f).toInt().coerceIn(80, 255), cardRgb)

        notifPreviewCard.background = GradientDrawable().apply {
            setColor(cardBg)
            cornerRadius = NovaUiKit.dpF(ctx, 13f)
            if (borderArgb != 0) {
                setStroke(NovaUiKit.dp(ctx, 1f).coerceAtLeast(1), borderArgb)
            }
        }
        val titleColor = if (previewDarkMode) 0xFFF8FAFC.toInt() else 0xFF0F172A.toInt()
        val bodyColor = if (previewDarkMode) 0xFFCBD5E1.toInt() else 0xFF475569.toInt()
        tvNotifPreviewTitle.setTextColor(titleColor)
        tvNotifPreviewBody.setTextColor(bodyColor)
        tvNotifPreviewBody.text = if (glassConfig.masterEnabled && glassConfig.systemUiEnabled) {
            "通知不透明度 ${glassConfig.notificationCardAlphaPercent}% · 遮罩比例 ${glassConfig.shadeScrimDimPercent}%" +
                if (glassConfig.notificationGlassBorderEnabled) " · 玻璃高光描边" else ""
        } else {
            "SystemUI 透玻增强当前已关闭（保持系统原生样式）"
        }
    }
}
