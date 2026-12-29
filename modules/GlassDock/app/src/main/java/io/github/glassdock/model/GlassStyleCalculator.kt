package io.github.glassdock.model

import kotlin.math.roundToInt

/**
 * Pure-Kotlin style calculation and parameter clamping for GlassDock.
 * Shared identically between Xposed hooks (Launcher & SystemUI) and the live UI preview.
 */
object GlassStyleCalculator {

    const val MIN_CORNER_RADIUS_DP = 8
    const val MAX_CORNER_RADIUS_DP = 36

    const val MIN_DOCK_ALPHA_PERCENT = 5
    const val MAX_DOCK_ALPHA_PERCENT = 95

    const val MIN_HORIZONTAL_MARGIN_DP = 0
    const val MAX_HORIZONTAL_MARGIN_DP = 32

    const val MIN_BOTTOM_MARGIN_DP = 0
    const val MAX_BOTTOM_MARGIN_DP = 28

    const val MIN_ICON_SCALE_PERCENT = 85
    const val MAX_ICON_SCALE_PERCENT = 115

    const val MIN_NOTIFICATION_ALPHA_PERCENT = 60
    const val MAX_NOTIFICATION_ALPHA_PERCENT = 100

    const val MIN_SCRIM_DIM_PERCENT = 30
    const val MAX_SCRIM_DIM_PERCENT = 100

    data class ResolvedGlassStyle(
        val isDarkMode: Boolean,
        val fillColorArgb: Int,
        val fillTopColorArgb: Int,
        val fillBottomColorArgb: Int,
        val strokeColorArgb: Int,
        val specularTopColorArgb: Int,
        val shadowColorArgb: Int,
        val fillAlphaByte: Int,
        val strokeAlphaByte: Int,
        val strokeWidthDp: Float,
        val elevationDp: Float,
        val cornerRadiusDp: Int,
        val horizontalMarginDp: Int,
        val bottomMarginDp: Int
    )

    fun clampCornerRadiusDp(dp: Int): Int =
        dp.coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)

    fun clampDockAlphaPercent(percent: Int): Int =
        percent.coerceIn(MIN_DOCK_ALPHA_PERCENT, MAX_DOCK_ALPHA_PERCENT)

    fun clampHorizontalMarginDp(dp: Int): Int =
        dp.coerceIn(MIN_HORIZONTAL_MARGIN_DP, MAX_HORIZONTAL_MARGIN_DP)

    fun clampBottomMarginDp(dp: Int): Int =
        dp.coerceIn(MIN_BOTTOM_MARGIN_DP, MAX_BOTTOM_MARGIN_DP)

    fun clampIconScalePercent(percent: Int): Int =
        percent.coerceIn(MIN_ICON_SCALE_PERCENT, MAX_ICON_SCALE_PERCENT)

    fun clampNotificationAlphaPercent(percent: Int): Int =
        percent.coerceIn(MIN_NOTIFICATION_ALPHA_PERCENT, MAX_NOTIFICATION_ALPHA_PERCENT)

    fun clampScrimDimPercent(percent: Int): Int =
        percent.coerceIn(MIN_SCRIM_DIM_PERCENT, MAX_SCRIM_DIM_PERCENT)

    fun percentToAlphaByte(percent: Int): Int {
        val clamped = percent.coerceIn(0, 100)
        return ((clamped / 100f) * 255f).roundToInt().coerceIn(0, 255)
    }

    fun argb(alphaByte: Int, rgb: Int): Int {
        val a = alphaByte.coerceIn(0, 255)
        return (a shl 24) or (rgb and 0x00FFFFFF)
    }

    fun extractAlpha(argbColor: Int): Int = (argbColor ushr 24) and 0xFF

    fun extractRgb(argbColor: Int): Int = argbColor and 0x00FFFFFF

    /**
     * Resolves the adaptive Light/Dark frosted glass fill, specular sheen, rim stroke,
     * and shadow parameters for the floating Dock pill.
     */
    fun resolveDockGlass(config: GlassConfig, isDarkMode: Boolean): ResolvedGlassStyle {
        val safe = config.clamped()
        val preset = safe.preset

        val fillRgb = if (isDarkMode) preset.darkFillRgb else preset.lightFillRgb
        val fillAlphaPercent = if (isDarkMode) safe.dockDarkAlphaPercent else safe.dockLightAlphaPercent
        val fillAlphaByte = percentToAlphaByte(fillAlphaPercent)
        val fillColorArgb = argb(fillAlphaByte, fillRgb)

        // Subtle vertical gradient makes the capsule read as frosted refractive glass rather than a flat slab.
        val topAlphaPercent = (fillAlphaPercent + if (isDarkMode) 6 else 8).coerceAtMost(96)
        val bottomAlphaPercent = (fillAlphaPercent - if (isDarkMode) 4 else 5).coerceAtLeast(4)
        val topRgb = if (isDarkMode) liftRgb(fillRgb, 14) else liftRgb(fillRgb, 8)
        val fillTopColorArgb = argb(percentToAlphaByte(topAlphaPercent), topRgb)
        val fillBottomColorArgb = argb(percentToAlphaByte(bottomAlphaPercent), fillRgb)

        val strokeAlphaByte = if (safe.dockRimHighlightEnabled) {
            percentToAlphaByte(if (isDarkMode) preset.darkRimAlphaPercent else preset.lightRimAlphaPercent)
        } else {
            0
        }
        val strokeRgb = if (isDarkMode) preset.darkRimRgb else preset.lightRimRgb
        val strokeColorArgb = if (strokeAlphaByte > 0) argb(strokeAlphaByte, strokeRgb) else 0
        val strokeWidthDp = if (safe.dockRimHighlightEnabled) 1.0f else 0f

        val specularTopColorArgb = if (safe.dockRimHighlightEnabled) {
            argb(percentToAlphaByte(if (isDarkMode) 12 else 28), 0xFFFFFF)
        } else {
            0
        }

        val shadowColorArgb = if (safe.dockElevationEnabled) {
            argb(percentToAlphaByte(if (isDarkMode) 36 else 18), 0x000000)
        } else {
            0
        }
        val elevationDp = if (safe.dockElevationEnabled) 6.0f else 0f

        return ResolvedGlassStyle(
            isDarkMode = isDarkMode,
            fillColorArgb = fillColorArgb,
            fillTopColorArgb = fillTopColorArgb,
            fillBottomColorArgb = fillBottomColorArgb,
            strokeColorArgb = strokeColorArgb,
            specularTopColorArgb = specularTopColorArgb,
            shadowColorArgb = shadowColorArgb,
            fillAlphaByte = fillAlphaByte,
            strokeAlphaByte = strokeAlphaByte,
            strokeWidthDp = strokeWidthDp,
            elevationDp = elevationDp,
            cornerRadiusDp = safe.dockCornerRadiusDp,
            horizontalMarginDp = safe.dockHorizontalMarginDp,
            bottomMarginDp = safe.dockBottomMarginDp
        )
    }

    fun resolveIconScaleFactor(config: GlassConfig): Float {
        if (!config.masterEnabled) return 1.0f
        return clampIconScalePercent(config.desktopIconScalePercent) / 100f
    }

    fun resolveNotificationCardAlpha(config: GlassConfig): Float {
        if (!config.masterEnabled || !config.systemUiEnabled) return 1.0f
        return clampNotificationAlphaPercent(config.notificationCardAlphaPercent) / 100f
    }

    fun resolveNotificationBorderArgb(config: GlassConfig, isDarkMode: Boolean): Int {
        if (!config.masterEnabled || !config.systemUiEnabled || !config.notificationGlassBorderEnabled) {
            return 0
        }
        val preset = config.preset
        val rgb = if (isDarkMode) preset.darkRimRgb else preset.lightRimRgb
        val alphaPercent = if (isDarkMode) 22 else 55
        return argb(percentToAlphaByte(alphaPercent), rgb)
    }

    fun resolveScrimScale(config: GlassConfig): Float {
        if (!config.masterEnabled || !config.systemUiEnabled) return 1.0f
        return clampScrimDimPercent(config.shadeScrimDimPercent) / 100f
    }

    /**
     * Scales a SystemUI scrim alpha cleanly while keeping 0f untouched and clamping to [0f, 1f].
     */
    fun applyScrimScale(originalAlpha: Float, scale: Float): Float {
        if (originalAlpha.isNaN() || originalAlpha <= 0f) return 0f
        val clampedScale = scale.coerceIn(MIN_SCRIM_DIM_PERCENT / 100f, 1.0f)
        return (originalAlpha * clampedScale).coerceIn(0f, 1f)
    }

    private fun liftRgb(rgb: Int, delta: Int): Int {
        val r = (((rgb ushr 16) and 0xFF) + delta).coerceIn(0, 255)
        val g = (((rgb ushr 8) and 0xFF) + delta).coerceIn(0, 255)
        val b = ((rgb and 0xFF) + delta).coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }
}
