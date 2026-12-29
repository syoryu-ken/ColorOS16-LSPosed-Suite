package io.github.aodcraft.model

import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/**
 * Pure telemetry formatter for battery percentage, tenths-of-Celsius battery temperature,
 * Chinese weekday label, and composed AOD status line.
 */
object TelemetryFormatter {

    private const val MIN_VALID_TEMP_TENTHS = -400  // -40.0 °C
    private const val MAX_VALID_TEMP_TENTHS = 1200  // 120.0 °C

    /**
     * Formats Android's BatteryManager.EXTRA_TEMPERATURE (tenths of a degree Celsius).
     * Examples: 342 -> "34.2°C", 0 -> "0.0°C", -5 -> "-0.5°C".
     * Returns empty string for out-of-range/invalid sensor readings.
     */
    fun formatBatteryTemperature(tenthsCelsius: Int): String {
        if (tenthsCelsius < MIN_VALID_TEMP_TENTHS || tenthsCelsius > MAX_VALID_TEMP_TENTHS) {
            return ""
        }
        val sign = if (tenthsCelsius < 0) "-" else ""
        val absVal = abs(tenthsCelsius)
        val whole = absVal / 10
        val decimal = absVal % 10
        return String.format(Locale.US, "%s%d.%d°C", sign, whole, decimal)
    }

    /**
     * Safely computes battery percentage [0, 100] from raw level and scale.
     */
    fun formatBatteryLevel(level: Int, scale: Int): Int {
        if (scale <= 0 || level < 0) return 0
        return ((level * 100L) / scale).toInt().coerceIn(0, 100)
    }

    /**
     * Formats java.util.Calendar.DAY_OF_WEEK (1 = Sunday .. 7 = Saturday) into concise Chinese.
     */
    fun formatWeekdayChinese(calendarDayOfWeek: Int): String {
        return when (calendarDayOfWeek) {
            Calendar.SUNDAY -> "周日"
            Calendar.MONDAY -> "周一"
            Calendar.TUESDAY -> "周二"
            Calendar.WEDNESDAY -> "周三"
            Calendar.THURSDAY -> "周四"
            Calendar.FRIDAY -> "周五"
            Calendar.SATURDAY -> "周六"
            else -> ""
        }
    }

    /**
     * Builds the compact secondary telemetry line rendered inside AodAccentView,
     * e.g. "⚡ 86% · 33.4°C · 周日" or "86% · 33.4°C · 周日".
     */
    fun buildTelemetryLine(
        config: AodConfig,
        batteryPercent: Int,
        tempTenthsCelsius: Int,
        isCharging: Boolean,
        calendarDayOfWeek: Int
    ): String {
        val parts = mutableListOf<String>()
        if (config.showBatteryTemp) {
            val pct = batteryPercent.coerceIn(0, 100)
            val prefix = if (isCharging) "⚡ " else ""
            parts.add("$prefix$pct%")
            val tempStr = formatBatteryTemperature(tempTenthsCelsius)
            if (tempStr.isNotEmpty()) {
                parts.add(tempStr)
            }
        }
        if (config.showWeekday) {
            val wd = formatWeekdayChinese(calendarDayOfWeek)
            if (wd.isNotEmpty()) {
                parts.add(wd)
            }
        }
        return parts.joinToString(" · ")
    }
}
