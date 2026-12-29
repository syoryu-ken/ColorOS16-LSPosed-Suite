package io.github.liquidnav.model

import kotlin.math.max
import kotlin.math.min

data class PillRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val cornerRadius: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

/**
 * Pure JVM pill layout geometry with safe clamping for arbitrary SystemUI NavigationHandle heights
 * and narrow preview containers.
 */
object PillGeometry {

    fun computeBounds(
        viewWidthPx: Float,
        viewHeightPx: Float,
        density: Float,
        config: LiquidNavConfig,
        shift: PixelShift = PixelShift.ZERO,
        horizontalMarginDp: Float = 8f
    ): PillRect {
        val safeDensity = density.coerceAtLeast(0.5f)
        val safeW = viewWidthPx.coerceAtLeast(1f)
        val safeH = viewHeightPx.coerceAtLeast(1f)
        val clean = config.sanitized()

        val marginPx = horizontalMarginDp * safeDensity
        val maxAllowedWidth = max(4f, safeW - marginPx * 2f)
        val desiredWidth = clean.widthDp * safeDensity
        val pillWidth = min(desiredWidth, maxAllowedWidth)

        val maxAllowedThickness = max(2f, safeH - 2f)
        val desiredThickness = clean.thicknessDp * safeDensity
        val pillThickness = min(desiredThickness, maxAllowedThickness)

        val desiredBottomOffset = clean.bottomOffsetDp * safeDensity
        // Keep the pill fully inside [1px, viewHeight - 1px] even on compact NavigationHandle views.
        val maxBottom = max(1f, safeH - 1f)
        val minBottom = min(maxBottom, pillThickness + 1f)
        val rawBottom = (safeH - desiredBottomOffset) + shift.dyPx
        val clampedBottom = rawBottom.coerceIn(minBottom, maxBottom)
        val top = (clampedBottom - pillThickness).coerceAtLeast(0f)

        val centerX = (safeW * 0.5f + shift.dxPx)
            .coerceIn(pillWidth * 0.5f, max(pillWidth * 0.5f, safeW - pillWidth * 0.5f))
        val left = (centerX - pillWidth * 0.5f).coerceAtLeast(0f)
        val right = (left + pillWidth).coerceAtMost(safeW)

        val radius = PillColorMath.computeCornerRadiusPx(pillThickness, clean.cornerStyle)
        return PillRect(
            left = left,
            top = top,
            right = right,
            bottom = clampedBottom,
            cornerRadius = radius
        )
    }
}
