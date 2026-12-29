package io.github.colorosnova.model.pulsebar

import java.util.Calendar
import java.util.Locale

object ClockFormatter {

    private val WEEKDAYS_ZH = arrayOf(
        "周日",
        "周一",
        "周二",
        "周三",
        "周四",
        "周五",
        "周六"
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

    fun millisUntilNextSecond(nowMillis: Long): Long {
        val rem = nowMillis % 1000L
        val wait = if (rem < 0L) 1000L else (1000L - rem)
        return wait.coerceIn(50L, 1000L)
    }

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

    fun scaledTextSizePx(baseTextSizePx: Float, config: PulseBarConfig): Float {
        if (baseTextSizePx <= 0f) return baseTextSizePx
        if (!config.moduleEnabled || !config.clockEnabled) return baseTextSizePx
        val scale = config.clockFontScalePercent.coerceIn(
            PulseBarConfig.MIN_FONT_SCALE,
            PulseBarConfig.MAX_FONT_SCALE
        ) / 100f
        return baseTextSizePx * scale
    }

    /**
     * Ensures LSPosed API 102 return-type contract compliance for getSmallTime():
     * if an OEM Clock subclass declares a narrower return type (e.g. SpannableStringBuilder),
     * wraps the formatted text or falls back to [original] instead of risking ClassCastException.
     */
    fun adaptReturnValue(
        returnType: Class<*>,
        formatted: CharSequence?,
        original: Any?,
        spannableBuilderFactory: ((CharSequence) -> Any?)? = null,
        spannableStringFactory: ((CharSequence) -> Any?)? = null
    ): Any? {
        if (formatted == null) return original
        if (returnType.isInstance(formatted)) return formatted

        val typeName = returnType.name
        if (typeName == "android.text.SpannableStringBuilder" && spannableBuilderFactory != null) {
            val wrapped = runCatching { spannableBuilderFactory(formatted) }.getOrNull()
            if (wrapped != null && returnType.isInstance(wrapped)) return wrapped
        }
        if (typeName == "android.text.SpannableString" && spannableStringFactory != null) {
            val wrapped = runCatching { spannableStringFactory(formatted) }.getOrNull()
            if (wrapped != null && returnType.isInstance(wrapped)) return wrapped
        }
        return original
    }
}
