package io.github.pulsebar.model

import java.util.Calendar
import java.util.Locale

/**
 * Formats the status bar clock string cleanly with optional custom prefix,
 * date, Chinese weekday, and seconds without jitter.
 */
object ClockFormatter {

    private val WEEKDAYS_ZH = arrayOf(
        "周日", // Calendar.SUNDAY = 1
        "周一", // Calendar.MONDAY = 2
        "周二", // Calendar.TUESDAY = 3
        "周三", // Calendar.WEDNESDAY = 4
        "周四", // Calendar.THURSDAY = 5
        "周五", // Calendar.FRIDAY = 6
        "周六"  // Calendar.SATURDAY = 7
    )

    fun chineseWeekday(calendarDayOfWeek: Int): String {
        val idx = calendarDayOfWeek - Calendar.SUNDAY
        return if (idx in WEEKDAYS_ZH.indices) WEEKDAYS_ZH[idx] else ""
    }

    fun format(
        calendar: Calendar,
        config: PulseBarConfig,
        is24Hour: Boolean = true
    ): String {
        val month = calendar.get(Calendar.MONTH) + 1
        val day = calendar.get(Calendar.DAY_OF_MONTH)
        val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)
        val hour24 = calendar.get(Calendar.HOUR_OF_DAY)
        val minute = calendar.get(Calendar.MINUTE)
        val second = calendar.get(Calendar.SECOND)
        return formatParts(
            month = month,
            day = day,
            calendarDayOfWeek = dayOfWeek,
            hour24 = hour24,
            minute = minute,
            second = second,
            config = config,
            is24Hour = is24Hour
        )
    }

    fun formatParts(
        month: Int,
        day: Int,
        calendarDayOfWeek: Int,
        hour24: Int,
        minute: Int,
        second: Int,
        config: PulseBarConfig,
        is24Hour: Boolean = true
    ): String {
        val safeHour24 = hour24.coerceIn(0, 23)
        val safeMin = minute.coerceIn(0, 59)
        val safeSec = second.coerceIn(0, 59)

        val parts = ArrayList<String>(4)

        val prefix = PulseBarConfig.sanitizePrefix(config.clockPrefix)
        if (prefix.isNotEmpty()) {
            parts.add(prefix)
        }

        if (config.clockShowDate) {
            parts.add(String.format(Locale.US, "%d/%d", month.coerceIn(1, 12), day.coerceIn(1, 31)))
        }

        if (config.clockShowWeekday) {
            val wd = chineseWeekday(calendarDayOfWeek)
            if (wd.isNotEmpty()) {
                parts.add(wd)
            }
        }

        val timeText = if (is24Hour) {
            if (config.clockShowSeconds) {
                String.format(Locale.US, "%02d:%02d:%02d", safeHour24, safeMin, safeSec)
            } else {
                String.format(Locale.US, "%02d:%02d", safeHour24, safeMin)
            }
        } else {
            val hour12 = when (val h = safeHour24 % 12) {
                0 -> 12
                else -> h
            }
            if (config.clockShowSeconds) {
                String.format(Locale.US, "%d:%02d:%02d", hour12, safeMin, safeSec)
            } else {
                String.format(Locale.US, "%d:%02d", hour12, safeMin)
            }
        }
        parts.add(timeText)

        return parts.joinToString(" ")
    }

    /**
     * Computes milliseconds until the next exact whole second boundary (clamped to [50, 1000]ms)
     * so seconds flip cleanly with zero accumulated drift.
     */
    fun millisUntilNextSecond(nowMillis: Long): Long {
        val rem = nowMillis % 1000L
        val wait = if (rem < 0L) 1000L else (1000L - rem)
        return wait.coerceIn(50L, 1000L)
    }

    /**
     * Returns whether the 1-second Handler ticker should actively schedule updates.
     */
    fun shouldTickSeconds(
        config: PulseBarConfig,
        hasAttachedClock: Boolean,
        isScreenInteractive: Boolean
    ): Boolean {
        return config.moduleEnabled &&
            config.clockEnabled &&
            config.clockShowSeconds &&
            hasAttachedClock &&
            isScreenInteractive
    }

    /**
     * Computes scaled text size in pixels from an unmodified base size and config scale percentage.
     */
    fun scaledTextSizePx(baseTextSizePx: Float, config: PulseBarConfig): Float {
        if (baseTextSizePx <= 0f) return baseTextSizePx
        if (!config.moduleEnabled || !config.clockEnabled) return baseTextSizePx
        val scale = config.clockFontScalePercent.coerceIn(
            PulseBarConfig.MIN_FONT_SCALE,
            PulseBarConfig.MAX_FONT_SCALE
        ) / 100f
        return baseTextSizePx * scale
    }
}
