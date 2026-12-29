package io.github.netpulse.model

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong

object PrefKeys {
    const val PREF_GROUP = "netpulse_config"

    const val ENABLED = "enabled"
    const val DISPLAY_MODE = "display_mode"
    const val POSITION = "position"
    const val REFRESH_INTERVAL_MS = "refresh_interval_ms"
    const val HIDE_THRESHOLD_BPS = "hide_threshold_bps"
    const val FONT_SIZE_SP = "font_size_sp"
    const val HORIZONTAL_MARGIN_DP = "horizontal_margin_dp"
    const val PEAK_COLOR_ENABLED = "peak_color_enabled"
    const val BOLD_TEXT = "bold_text"
    const val SHOW_ARROWS = "show_arrows"
    const val SWAP_LINES = "swap_lines"
    const val HIDE_SYSTEM_SPEED = "hide_system_speed"
}

enum class DisplayMode(val key: String) {
    DUAL("dual"),
    SINGLE("single");

    companion object {
        fun fromKey(key: String?): DisplayMode =
            entries.firstOrNull { it.key == key } ?: DUAL
    }
}

enum class BarPosition(val key: String) {
    LEFT("left"),
    CENTER_RIGHT("center_right"),
    RIGHT("right");

    companion object {
        fun fromKey(key: String?): BarPosition =
            entries.firstOrNull { it.key == key } ?: RIGHT
    }
}

enum class PeakTier {
    NORMAL,
    FAST,
    ULTRA
}

data class NetPulseConfig(
    val enabled: Boolean = true,
    val displayMode: DisplayMode = DisplayMode.DUAL,
    val position: BarPosition = BarPosition.RIGHT,
    val refreshIntervalMs: Int = DEFAULT_REFRESH_MS,
    val hideThresholdBps: Long = THRESHOLD_ALWAYS_SHOW,
    val fontSizeSp: Float = DEFAULT_FONT_SIZE_SP,
    val horizontalMarginDp: Int = DEFAULT_MARGIN_DP,
    val peakColorEnabled: Boolean = true,
    val boldText: Boolean = true,
    val showArrows: Boolean = true,
    val swapLines: Boolean = false,
    val hideSystemSpeed: Boolean = false
) {
    companion object {
        const val REFRESH_FAST_MS = 500
        const val REFRESH_NORMAL_MS = 1000
        const val REFRESH_ECO_MS = 2000
        const val DEFAULT_REFRESH_MS = REFRESH_NORMAL_MS

        const val THRESHOLD_ALWAYS_SHOW = 0L
        const val THRESHOLD_1KB = 1024L
        const val THRESHOLD_10KB = 10L * 1024L

        const val MIN_FONT_SIZE_SP = 7.0f
        const val MAX_FONT_SIZE_SP = 12.0f
        const val DEFAULT_FONT_SIZE_SP = 8.5f

        const val MIN_MARGIN_DP = 0
        const val MAX_MARGIN_DP = 16
        const val DEFAULT_MARGIN_DP = 4

        val VALID_REFRESH_INTERVALS = intArrayOf(REFRESH_FAST_MS, REFRESH_NORMAL_MS, REFRESH_ECO_MS)
        val VALID_HIDE_THRESHOLDS = longArrayOf(THRESHOLD_ALWAYS_SHOW, THRESHOLD_1KB, THRESHOLD_10KB)

        val DEFAULT = NetPulseConfig()
    }

    fun sanitized(): NetPulseConfig {
        val safeRefresh = when {
            refreshIntervalMs <= 750 -> REFRESH_FAST_MS
            refreshIntervalMs <= 1500 -> REFRESH_NORMAL_MS
            else -> REFRESH_ECO_MS
        }
        val safeThreshold = when {
            hideThresholdBps <= 0L -> THRESHOLD_ALWAYS_SHOW
            hideThresholdBps <= 5L * 1024L -> THRESHOLD_1KB
            else -> THRESHOLD_10KB
        }
        val safeFont = fontSizeSp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)
        val safeMargin = horizontalMarginDp.coerceIn(MIN_MARGIN_DP, MAX_MARGIN_DP)
        return copy(
            refreshIntervalMs = safeRefresh,
            hideThresholdBps = safeThreshold,
            fontSizeSp = safeFont,
            horizontalMarginDp = safeMargin
        )
    }
}

/**
 * Logarithmic mapping between the UI preview slider [0..1000] and simulated download speeds [0 B/s .. 85 MB/s].
 * Provides smooth precision across low idle speeds (0, 1 KB/s, 10 KB/s), mid-range (1 MB/s), and peak (10-85 MB/s).
 */
object PreviewSpeedMapper {
    const val SLIDER_MAX = 1000
    const val MAX_DOWNLOAD_BPS: Long = 85L * 1024L * 1024L // 85 MB/s
    private const val MIN_NONZERO_BPS = 256.0

    fun sliderToDownloadBps(progress: Int): Long {
        val clamped = progress.coerceIn(0, SLIDER_MAX)
        if (clamped == 0) return 0L
        if (clamped == SLIDER_MAX) return MAX_DOWNLOAD_BPS
        val t = clamped.toDouble() / SLIDER_MAX.toDouble()
        val bps = MIN_NONZERO_BPS * exp(t * ln(MAX_DOWNLOAD_BPS.toDouble() / MIN_NONZERO_BPS))
        return bps.roundToLong().coerceIn(0L, MAX_DOWNLOAD_BPS)
    }

    fun downloadBpsToSlider(bps: Long): Int {
        if (bps <= 0L) return 0
        if (bps >= MAX_DOWNLOAD_BPS) return SLIDER_MAX
        if (bps <= MIN_NONZERO_BPS.toLong()) return 1
        val ratio = ln(bps.toDouble() / MIN_NONZERO_BPS) / ln(MAX_DOWNLOAD_BPS.toDouble() / MIN_NONZERO_BPS)
        return (ratio * SLIDER_MAX).roundToLong().toInt().coerceIn(1, SLIDER_MAX - 1)
    }

    /**
     * Synthesizes a realistic companion upload rate (~18% of download) for interactive dual-line preview.
     */
    fun pairedUploadBps(downloadBps: Long): Long {
        if (downloadBps <= 0L) return 0L
        return (downloadBps * 0.18).roundToLong().coerceAtLeast(1L)
    }
}
