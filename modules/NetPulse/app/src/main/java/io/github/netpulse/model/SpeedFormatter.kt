package io.github.netpulse.model

import java.util.Locale

/**
 * Pure JVM formatting, auto-hide threshold evaluation, and peak-speed highlight tier utilities.
 */
object SpeedFormatter {

    const val ONE_KB: Long = 1024L
    const val ONE_MB: Long = 1024L * 1024L
    const val ONE_GB: Long = 1024L * 1024L * 1024L

    /** Highlight turns cyan/emerald strictly above 1 MB/s. */
    const val PEAK_FAST_THRESHOLD_BPS: Long = ONE_MB

    /** Highlight turns gold strictly above 10 MB/s. */
    const val PEAK_ULTRA_THRESHOLD_BPS: Long = 10L * ONE_MB

    // High-contrast peak highlight palette for light icons on dark status bars
    const val COLOR_FAST_LIGHT_ON_DARK: Int = 0xFF2EE6A8.toInt()
    const val COLOR_ULTRA_LIGHT_ON_DARK: Int = 0xFFFFD147.toInt()

    // High-contrast peak highlight palette for dark icons on light status bars
    const val COLOR_FAST_DARK_ON_LIGHT: Int = 0xFF00896B.toInt()
    const val COLOR_ULTRA_DARK_ON_LIGHT: Int = 0xFFC77700.toInt()

    const val ARROW_UP = "▲"
    const val ARROW_DOWN = "▼"

    /**
     * Formats [bytesPerSecond] into a compact status-bar string using B/s, K/s, M/s, or G/s.
     * Negative inputs are clamped to 0 B/s. Boundary rounding promotes smoothly without emitting "1024 K/s".
     */
    fun formatSpeed(bytesPerSecond: Long): String {
        val safe = if (bytesPerSecond < 0L) 0L else bytesPerSecond
        if (safe < ONE_KB) {
            return "$safe B/s"
        }

        val kb = safe.toDouble() / ONE_KB.toDouble()
        if (kb < 1023.5) {
            return if (kb < 99.95) {
                String.format(Locale.US, "%.1f K/s", kb)
            } else {
                String.format(Locale.US, "%.0f K/s", kb)
            }
        }

        val mb = safe.toDouble() / ONE_MB.toDouble()
        if (mb < 1023.5) {
            return when {
                mb < 9.995 -> String.format(Locale.US, "%.2f M/s", mb)
                mb < 99.95 -> String.format(Locale.US, "%.1f M/s", mb)
                else -> String.format(Locale.US, "%.0f M/s", mb)
            }
        }

        val gb = safe.toDouble() / ONE_GB.toDouble()
        return when {
            gb < 9.995 -> String.format(Locale.US, "%.2f G/s", gb)
            gb < 99.95 -> String.format(Locale.US, "%.1f G/s", gb)
            else -> String.format(Locale.US, "%.0f G/s", gb)
        }
    }

    /**
     * Overflow-safe sum of upload + download speeds.
     */
    fun safeTotalBps(rxBps: Long, txBps: Long): Long {
        val safeRx = rxBps.coerceAtLeast(0L)
        val safeTx = txBps.coerceAtLeast(0L)
        return if (Long.MAX_VALUE - safeRx < safeTx) Long.MAX_VALUE else safeRx + safeTx
    }

    /**
     * Returns true when total network throughput is strictly below [thresholdBps].
     * A threshold <= 0 disables auto-hiding.
     */
    fun shouldHide(rxBps: Long, txBps: Long, thresholdBps: Long): Boolean {
        if (thresholdBps <= 0L) return false
        return safeTotalBps(rxBps, txBps) < thresholdBps
    }

    /**
     * Evaluates the highlight tier for a given speed in bytes/sec:
     * - > 10 MB/s -> [PeakTier.ULTRA] (gold)
     * - > 1 MB/s  -> [PeakTier.FAST] (cyan/emerald)
     * - otherwise -> [PeakTier.NORMAL] (system icon tint)
     */
    fun evaluatePeakTier(bytesPerSecond: Long, peakColorEnabled: Boolean = true): PeakTier {
        if (!peakColorEnabled) return PeakTier.NORMAL
        return when {
            bytesPerSecond > PEAK_ULTRA_THRESHOLD_BPS -> PeakTier.ULTRA
            bytesPerSecond > PEAK_FAST_THRESHOLD_BPS -> PeakTier.FAST
            else -> PeakTier.NORMAL
        }
    }

    /**
     * Determines whether an ARGB status-bar icon tint is light (meant for a dark status bar background).
     */
    fun isLightIconTint(argbColor: Int): Boolean {
        val r = (argbColor ushr 16) and 0xFF
        val g = (argbColor ushr 8) and 0xFF
        val b = argbColor and 0xFF
        val luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
        return luminance >= 0.5
    }

    /**
     * Resolves the final ARGB color for a speed line based on its [PeakTier] and the active status bar [baseIconTint].
     */
    fun resolveColor(tier: PeakTier, baseIconTint: Int): Int {
        val lightIcons = isLightIconTint(baseIconTint)
        return when (tier) {
            PeakTier.NORMAL -> baseIconTint
            PeakTier.FAST -> if (lightIcons) COLOR_FAST_LIGHT_ON_DARK else COLOR_FAST_DARK_ON_LIGHT
            PeakTier.ULTRA -> if (lightIcons) COLOR_ULTRA_LIGHT_ON_DARK else COLOR_ULTRA_DARK_ON_LIGHT
        }
    }

    /**
     * Formats dual-line text pair (topLine, bottomLine) for accessibility, preview diagnostics, and testing.
     */
    fun formatDualLines(
        rxBps: Long,
        txBps: Long,
        showArrows: Boolean = true,
        swapLines: Boolean = false
    ): Pair<String, String> {
        val upPrefix = if (showArrows) "$ARROW_UP " else ""
        val downPrefix = if (showArrows) "$ARROW_DOWN " else ""
        val upText = "$upPrefix${formatSpeed(txBps)}"
        val downText = "$downPrefix${formatSpeed(rxBps)}"
        return if (swapLines) downText to upText else upText to downText
    }

    /**
     * Formats compact single-line total speed.
     */
    fun formatSingleLine(rxBps: Long, txBps: Long): String {
        return formatSpeed(safeTotalBps(rxBps, txBps))
    }
}
