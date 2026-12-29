package io.github.aodcraft.model

import java.util.Calendar
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Pure scheduling and brightness mapping engine for AodCraft.
 * Handles midnight wraparound (e.g., 23:30 - 06:30), daytime vs nighttime brightness floors,
 * quiet-hours AOD pausing, and perceptual OLED luminance scaling.
 */
object AodScheduleEngine {

    private const val MIN_OLED_FLOAT = 0.01f
    private const val MAX_OLED_FLOAT = 1.0f

    /**
     * Evaluates whether [currentMinuteOfDay] falls within the half-open schedule window
     * [startMinute, endMinute). Supports both same-day windows (start < end) and
     * midnight-crossing windows (start > end, e.g., 23:30..06:30).
     * When start == end, the window is empty and returns false.
     */
    fun isWithinWindow(currentMinuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean {
        val current = AodConfig.normalizeMinuteOfDay(currentMinuteOfDay)
        val start = AodConfig.normalizeMinuteOfDay(startMinute)
        val end = AodConfig.normalizeMinuteOfDay(endMinute)

        if (start == end) return false
        return if (start < end) {
            current in start until end
        } else {
            current >= start || current < end
        }
    }

    fun isNightPeriod(config: AodConfig, currentMinuteOfDay: Int): Boolean {
        val c = config.sanitized()
        return isWithinWindow(currentMinuteOfDay, c.nightStartMinute, c.nightEndMinute)
    }

    /**
     * Resolves the effective AOD brightness percentage (1..100) for the given time of day.
     */
    fun resolveEffectiveBrightnessPercent(config: AodConfig, currentMinuteOfDay: Int): Int {
        val c = config.sanitized()
        return if (isWithinWindow(currentMinuteOfDay, c.nightStartMinute, c.nightEndMinute)) {
            c.nightBrightnessPercent
        } else {
            c.dayBrightnessPercent
        }
    }

    /**
     * Returns true when AOD should be completely paused during night quiet hours.
     */
    fun shouldPauseAod(config: AodConfig, currentMinuteOfDay: Int): Boolean {
        val c = config.sanitized()
        return c.moduleEnabled &&
            c.autoPauseNightAod &&
            isWithinWindow(currentMinuteOfDay, c.nightStartMinute, c.nightEndMinute)
    }

    /**
     * Maps a 1..100 user percentage to a bounded Android display brightness float [0.01f, 1.0f]
     * using a gentle perceptual curve suited for OLED low-nit Doze floors.
     */
    fun percentToFloatBrightness(percent: Int): Float {
        val clamped = percent.coerceIn(1, 100)
        val normalized = (clamped - 1) / 99.0
        val curved = MIN_OLED_FLOAT + (MAX_OLED_FLOAT - MIN_OLED_FLOAT) * normalized.pow(1.35)
        return curved.toFloat().coerceIn(MIN_OLED_FLOAT, MAX_OLED_FLOAT)
    }

    /**
     * Maps a 1..100 user percentage to an integer brightness value in [1, maxScale]
     * (e.g., maxScale = 255 for standard AOSP Doze or maxScale = 4095 for ColorOS/Oplus high-bit OLED).
     */
    fun percentToScaledIntBrightness(percent: Int, maxScale: Int = 255): Int {
        val safeMax = maxScale.coerceAtLeast(1)
        val floatVal = percentToFloatBrightness(percent)
        return (floatVal * safeMax).roundToInt().coerceIn(1, safeMax)
    }

    /**
     * Maps a 1..100 brightness percentage to a comfortable UI preview opacity/dimming factor
     * so even 1% night AOD remains legible in the app's OLED preview card while clearly dimming.
     */
    fun percentToPreviewDimFactor(percent: Int): Float {
        val clamped = percent.coerceIn(1, 100)
        return (0.28f + 0.72f * (clamped / 100f)).coerceIn(0.28f, 1.0f)
    }

    fun currentMinuteOfDay(nowMs: Long = System.currentTimeMillis()): Int {
        val cal = Calendar.getInstance()
        cal.timeInMillis = nowMs
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    fun formatMinuteOfDay(minuteOfDay: Int): String {
        val normalized = AodConfig.normalizeMinuteOfDay(minuteOfDay)
        val hour = normalized / 60
        val minute = normalized % 60
        return String.format(Locale.US, "%02d:%02d", hour, minute)
    }

    fun parseTimeString(text: String?): Int? {
        if (text.isNullOrBlank()) return null
        val parts = text.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }
}
