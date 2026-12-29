package io.github.colorosnova.model.liquidnav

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

class MutablePillRect(
    var left: Float = 0f,
    var top: Float = 0f,
    var right: Float = 0f,
    var bottom: Float = 0f,
    var cornerRadius: Float = 0f
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

object PillGeometry {

    fun computeBounds(
        viewWidthPx: Float,
        viewHeightPx: Float,
        density: Float,
        config: LiquidNavConfig,
        shift: PixelShift = PixelShift.ZERO,
        horizontalMarginDp: Float = 8f
    ): PillRect {
        val out = MutablePillRect()
        computeBoundsInto(
            viewWidthPx = viewWidthPx,
            viewHeightPx = viewHeightPx,
            density = density,
            config = config.sanitized(),
            shiftDxPx = shift.dxPx,
            shiftDyPx = shift.dyPx,
            horizontalMarginDp = horizontalMarginDp,
            out = out
        )
        return PillRect(
            left = out.left,
            top = out.top,
            right = out.right,
            bottom = out.bottom,
            cornerRadius = out.cornerRadius
        )
    }

    /**
     * Zero-allocation hot-path geometry solver. Expects an already-sanitized [config].
     */
    fun computeBoundsInto(
        viewWidthPx: Float,
        viewHeightPx: Float,
        density: Float,
        config: LiquidNavConfig,
        shiftDxPx: Float,
        shiftDyPx: Float,
        horizontalMarginDp: Float = 8f,
        out: MutablePillRect
    ) {
        val safeDensity = density.coerceAtLeast(0.5f)
        val safeW = viewWidthPx.coerceAtLeast(1f)
        val safeH = viewHeightPx.coerceAtLeast(1f)

        val widthDp = config.widthDp.coerceIn(LiquidNavConfig.MIN_WIDTH_DP, LiquidNavConfig.MAX_WIDTH_DP)
        val thicknessDp = config.thicknessDp.coerceIn(LiquidNavConfig.MIN_THICKNESS_DP, LiquidNavConfig.MAX_THICKNESS_DP)
        val bottomOffsetDp = config.bottomOffsetDp.coerceIn(
            LiquidNavConfig.MIN_BOTTOM_OFFSET_DP,
            LiquidNavConfig.MAX_BOTTOM_OFFSET_DP
        )

        val marginPx = horizontalMarginDp * safeDensity
        val maxAllowedWidth = max(4f, safeW - marginPx * 2f)
        val desiredWidth = widthDp * safeDensity
        val pillWidth = min(desiredWidth, maxAllowedWidth)

        val maxAllowedThickness = max(2f, safeH - 2f)
        val desiredThickness = thicknessDp * safeDensity
        val pillThickness = min(desiredThickness, maxAllowedThickness)

        val desiredBottomOffset = bottomOffsetDp * safeDensity
        val maxBottom = max(1f, safeH - 1f)
        val minBottom = min(maxBottom, pillThickness + 1f)
        val rawBottom = (safeH - desiredBottomOffset) + shiftDyPx
        val clampedBottom = rawBottom.coerceIn(minBottom, maxBottom)
        val top = (clampedBottom - pillThickness).coerceAtLeast(0f)

        val centerX = (safeW * 0.5f + shiftDxPx)
            .coerceIn(pillWidth * 0.5f, max(pillWidth * 0.5f, safeW - pillWidth * 0.5f))
        val left = (centerX - pillWidth * 0.5f).coerceAtLeast(0f)
        val right = (left + pillWidth).coerceAtMost(safeW)

        out.left = left
        out.top = top
        out.right = right
        out.bottom = clampedBottom
        out.cornerRadius = PillColorMath.computeCornerRadiusPx(pillThickness, config.cornerStyle)
    }
}
