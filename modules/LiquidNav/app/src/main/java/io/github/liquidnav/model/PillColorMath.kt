package io.github.liquidnav.model

import kotlin.math.roundToInt

/**
 * Resolved gradient palette and luminous accent for a gesture pill style.
 */
data class StylePalette(
    val colors: IntArray,
    val glowColor: Int,
    val highlightColor: Int,
    val animatedFlow: Boolean,
    val isStealth: Boolean
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StylePalette) return false
        return colors.contentEquals(other.colors) &&
            glowColor == other.glowColor &&
            highlightColor == other.highlightColor &&
            animatedFlow == other.animatedFlow &&
            isStealth == other.isStealth
    }

    override fun hashCode(): Int {
        var result = colors.contentHashCode()
        result = 31 * result + glowColor
        result = 31 * result + highlightColor
        result = 31 * result + animatedFlow.hashCode()
        result = 31 * result + isStealth.hashCode()
        return result
    }
}

/**
 * Pure JVM color blending and style palette resolution (no android.graphics.Color dependency).
 *
 * Note on Android SystemUI darkIntensity convention:
 * - darkIntensity = 0.0f -> DARK backdrop (e.g. Dark Mode app / Launcher dark wallpaper) -> LIGHT pill
 * - darkIntensity = 1.0f -> LIGHT backdrop (e.g. White app screen) -> DARK pill
 */
object PillColorMath {

    private const val AUTO_LIGHT_PRIMARY = 0xF5F8FBFF.toInt()
    private const val AUTO_LIGHT_SECONDARY = 0xE2DDE8FA.toInt()
    private const val AUTO_DARK_PRIMARY = 0xD61A202C.toInt()
    private const val AUTO_DARK_SECONDARY = 0xCC2C3446.toInt()

    private const val AUTO_GLOW_ON_DARK = 0x88E2F0FF.toInt()
    private const val AUTO_GLOW_ON_LIGHT = 0x55222C3C.toInt()

    fun argb(a: Int, r: Int, g: Int, b: Int): Int {
        val ca = a.coerceIn(0, 255)
        val cr = r.coerceIn(0, 255)
        val cg = g.coerceIn(0, 255)
        val cb = b.coerceIn(0, 255)
        return (ca shl 24) or (cr shl 16) or (cg shl 8) or cb
    }

    fun alpha(color: Int): Int = (color ushr 24) and 0xFF
    fun red(color: Int): Int = (color ushr 16) and 0xFF
    fun green(color: Int): Int = (color ushr 8) and 0xFF
    fun blue(color: Int): Int = color and 0xFF

    fun withAlpha(color: Int, alpha: Int): Int =
        (alpha.coerceIn(0, 255) shl 24) or (color and 0x00FFFFFF)

    fun scaleAlpha(color: Int, factor: Float): Int {
        val f = factor.coerceIn(0f, 1f)
        val newAlpha = (alpha(color) * f).roundToInt().coerceIn(0, 255)
        return withAlpha(color, newAlpha)
    }

    fun lerpColor(startColor: Int, endColor: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a = (alpha(startColor) + (alpha(endColor) - alpha(startColor)) * t).roundToInt()
        val r = (red(startColor) + (red(endColor) - red(startColor)) * t).roundToInt()
        val g = (green(startColor) + (green(endColor) - green(startColor)) * t).roundToInt()
        val b = (blue(startColor) + (blue(endColor) - blue(startColor)) * t).roundToInt()
        return argb(a, r, g, b)
    }

    fun relativeLuminance(color: Int): Float {
        val r = red(color) / 255f
        val g = green(color) / 255f
        val b = blue(color) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    /**
     * Deepens vivid gradient stops slightly when rendered on bright white app surfaces
     * so luminous styles remain crisp and readable without washing out.
     */
    fun adaptForBackdrop(color: Int, darkIntensity: Float, deepenAmount: Float = 0.16f): Int {
        val d = darkIntensity.coerceIn(0f, 1f) * deepenAmount.coerceIn(0f, 0.5f)
        if (d <= 0.001f) return color
        val factor = 1f - d
        return argb(
            alpha(color),
            (red(color) * factor).roundToInt(),
            (green(color) * factor).roundToInt(),
            (blue(color) * factor).roundToInt()
        )
    }

    fun computeAutoColor(darkIntensity: Float): Int {
        val t = darkIntensity.coerceIn(0f, 1f)
        return lerpColor(AUTO_LIGHT_PRIMARY, AUTO_DARK_PRIMARY, t)
    }

    fun resolveStylePalette(style: PillStyle, darkIntensity: Float): StylePalette {
        val intensity = darkIntensity.coerceIn(0f, 1f)
        return when (style) {
            PillStyle.AUTO -> {
                val primary = lerpColor(AUTO_LIGHT_PRIMARY, AUTO_DARK_PRIMARY, intensity)
                val secondary = lerpColor(AUTO_LIGHT_SECONDARY, AUTO_DARK_SECONDARY, intensity)
                val glow = lerpColor(AUTO_GLOW_ON_DARK, AUTO_GLOW_ON_LIGHT, intensity)
                val highlight = lerpColor(0x66FFFFFF, 0x22FFFFFF, intensity)
                StylePalette(
                    colors = intArrayOf(secondary, primary, secondary),
                    glowColor = glow,
                    highlightColor = highlight,
                    animatedFlow = false,
                    isStealth = false
                )
            }

            PillStyle.AURORA -> {
                val base = intArrayOf(
                    0xFF38BDF8.toInt(), // Sky cyan
                    0xFF818CF8.toInt(), // Soft indigo
                    0xFFC084FC.toInt(), // Orchid violet
                    0xFF2DD4BF.toInt(), // Aurora teal
                    0xFF38BDF8.toInt()  // Seamless loop
                )
                val adapted = IntArray(base.size) { i -> adaptForBackdrop(base[i], intensity, 0.14f) }
                StylePalette(
                    colors = adapted,
                    glowColor = adaptForBackdrop(0x997C8CFF.toInt(), intensity, 0.10f),
                    highlightColor = 0x70FFFFFF,
                    animatedFlow = true,
                    isStealth = false
                )
            }

            PillStyle.GLACIER -> {
                val base = intArrayOf(
                    0xFF67E8F9.toInt(), // Ice cyan
                    0xFF38BDF8.toInt(), // Glacier sky
                    0xFF2563EB.toInt(), // Deep azure
                    0xFF38BDF8.toInt(),
                    0xFF67E8F9.toInt()
                )
                val adapted = IntArray(base.size) { i -> adaptForBackdrop(base[i], intensity, 0.16f) }
                StylePalette(
                    colors = adapted,
                    glowColor = adaptForBackdrop(0x8838BDF8.toInt(), intensity, 0.12f),
                    highlightColor = 0x78FFFFFF,
                    animatedFlow = false,
                    isStealth = false
                )
            }

            PillStyle.CYBER -> {
                val base = intArrayOf(
                    0xFFFF2E93.toInt(), // Neon magenta
                    0xFFA855F7.toInt(), // Electric purple
                    0xFF00F0FF.toInt(), // Cyber cyan
                    0xFF38BDF8.toInt(), // Electric blue
                    0xFFFF2E93.toInt()  // Seamless loop
                )
                val adapted = IntArray(base.size) { i -> adaptForBackdrop(base[i], intensity, 0.12f) }
                StylePalette(
                    colors = adapted,
                    glowColor = adaptForBackdrop(0x99F43F9E.toInt(), intensity, 0.08f),
                    highlightColor = 0x6CFFFFFF,
                    animatedFlow = true,
                    isStealth = false
                )
            }

            PillStyle.AMBER -> {
                val base = intArrayOf(
                    0xFFFDE68A.toInt(), // Champagne gold
                    0xFFF59E0B.toInt(), // Liquid amber
                    0xFFEA580C.toInt(), // Warm sunset copper
                    0xFFFBBF24.toInt(), // Honey gold
                    0xFFFDE68A.toInt()  // Seamless loop
                )
                val adapted = IntArray(base.size) { i -> adaptForBackdrop(base[i], intensity, 0.15f) }
                StylePalette(
                    colors = adapted,
                    glowColor = adaptForBackdrop(0x99F59E0B.toInt(), intensity, 0.10f),
                    highlightColor = 0x75FFFBEB,
                    animatedFlow = true,
                    isStealth = false
                )
            }

            PillStyle.STEALTH -> {
                StylePalette(
                    colors = intArrayOf(0x00000000, 0x00000000),
                    glowColor = 0x00000000,
                    highlightColor = 0x00000000,
                    animatedFlow = false,
                    isStealth = true
                )
            }
        }
    }

    fun effectiveAlphaFraction(config: LiquidNavConfig): Float {
        if (config.style == PillStyle.STEALTH) return 0f
        return config.opacityPercent.coerceIn(
            LiquidNavConfig.MIN_OPACITY_PERCENT,
            LiquidNavConfig.MAX_OPACITY_PERCENT
        ) / 100f
    }

    fun computeCornerRadiusPx(thicknessPx: Float, cornerStyle: CornerStyle): Float {
        val safeThickness = thicknessPx.coerceAtLeast(0f)
        return when (cornerStyle) {
            CornerStyle.CAPSULE -> safeThickness * 0.5f
            CornerStyle.ROUNDED -> safeThickness * 0.28f
        }
    }
}
