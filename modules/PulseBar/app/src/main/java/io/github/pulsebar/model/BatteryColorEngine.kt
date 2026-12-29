package io.github.pulsebar.model

import kotlin.math.roundToInt

/**
 * Pure-Kotlin color interpolation and layout math for BatteryBarView.
 * Avoids android.graphics.Color so all calculations are 100% JVM unit-testable.
 */
object BatteryColorEngine {

    private const val COLOR_CRITICAL_RED = 0xFFDC2626.toInt()
    private const val COLOR_LOW_RED = 0xFFEF4444.toInt()
    private const val COLOR_MID_AMBER = 0xFFF59E0B.toInt()
    private const val COLOR_HIGH_EMERALD = 0xFF10B981.toInt()
    private const val COLOR_FULL_MINT = 0xFF34D399.toInt()

    fun alpha(color: Int): Int = (color ushr 24) and 0xFF
    fun red(color: Int): Int = (color ushr 16) and 0xFF
    fun green(color: Int): Int = (color ushr 8) and 0xFF
    fun blue(color: Int): Int = color and 0xFF

    fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or
            ((r and 0xFF) shl 16) or
            ((g and 0xFF) shl 8) or
            (b and 0xFF)

    /**
     * Linearly interpolates between two ARGB colors. [fraction] is clamped to [0f, 1f].
     */
    fun lerpColor(startColor: Int, endColor: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a = (alpha(startColor) + (alpha(endColor) - alpha(startColor)) * t).roundToInt()
        val r = (red(startColor) + (red(endColor) - red(startColor)) * t).roundToInt()
        val g = (green(startColor) + (green(endColor) - green(startColor)) * t).roundToInt()
        val b = (blue(startColor) + (blue(endColor) - blue(startColor)) * t).roundToInt()
        return argb(a, r, g, b)
    }

    /**
     * Scales a color's alpha channel by [opacityPercent] (0..100).
     */
    fun applyOpacity(color: Int, opacityPercent: Int): Int {
        val clamped = opacityPercent.coerceIn(0, 100)
        val baseAlpha = alpha(color)
        val outAlpha = ((baseAlpha * clamped) / 100f).roundToInt().coerceIn(0, 255)
        return argb(outAlpha, red(color), green(color), blue(color))
    }

    /**
     * Evaluates the smooth dynamic 3-color battery ramp (red -> amber -> green)
     * for any battery percentage in [0, 100].
     */
    fun dynamicColorForLevel(batteryPercent: Int): Int {
        val pct = batteryPercent.coerceIn(0, 100)
        return when {
            pct <= 15 -> lerpColor(COLOR_CRITICAL_RED, COLOR_LOW_RED, pct / 15f)
            pct <= 50 -> lerpColor(COLOR_LOW_RED, COLOR_MID_AMBER, (pct - 15f) / 35f)
            pct <= 85 -> lerpColor(COLOR_MID_AMBER, COLOR_HIGH_EMERALD, (pct - 50f) / 35f)
            else -> lerpColor(COLOR_HIGH_EMERALD, COLOR_FULL_MINT, (pct - 85f) / 15f)
        }
    }

    /**
     * Resolves the 3-stop gradient array for a given [BatteryPreset], [batteryPercent], and [opacityPercent].
     */
    fun resolveGradientColors(
        preset: BatteryPreset,
        batteryPercent: Int,
        opacityPercent: Int
    ): IntArray {
        val rawStops = if (preset == BatteryPreset.DYNAMIC) {
            val pct = batteryPercent.coerceIn(0, 100)
            val tailPct = (pct - 24).coerceAtLeast(0)
            val midPct = (pct - 8).coerceAtLeast(0)
            val leadColor = dynamicColorForLevel(pct)
            val tailColor = dynamicColorForLevel(tailPct)
            val midColor = dynamicColorForLevel(midPct)
            intArrayOf(tailColor, midColor, leadColor)
        } else {
            preset.previewColors
        }
        return IntArray(rawStops.size) { idx ->
            applyOpacity(rawStops[idx], opacityPercent)
        }
    }

    /**
     * Computes the horizontal [left, right] pixel bounds of the battery bar within [totalWidth].
     */
    fun computeBarBounds(
        totalWidth: Float,
        batteryPercent: Float,
        alignment: BarAlignment
    ): Pair<Float, Float> {
        if (totalWidth <= 0f) return 0f to 0f
        val fraction = (batteryPercent.coerceIn(0f, 100f)) / 100f
        val barWidth = totalWidth * fraction
        return when (alignment) {
            BarAlignment.LEFT -> 0f to barWidth
            BarAlignment.CENTER -> {
                val left = (totalWidth - barWidth) * 0.5f
                left to (left + barWidth)
            }
            BarAlignment.RIGHT -> (totalWidth - barWidth) to totalWidth
        }
    }

    /**
     * Determines whether the battery bar should be visible for the given config and live state.
     */
    fun shouldBeVisible(
        config: PulseBarConfig,
        batteryPercent: Int,
        isFullscreen: Boolean
    ): Boolean {
        if (!config.moduleEnabled || !config.batteryBarEnabled) return false
        if (config.batteryBarHideInFullscreen && isFullscreen) return false
        if (config.batteryBarHideWhenFull && batteryPercent >= 100) return false
        return true
    }
}
