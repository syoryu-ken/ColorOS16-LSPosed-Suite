package io.github.aodcraft

import io.github.aodcraft.model.AodConfig
import io.github.aodcraft.model.TelemetryFormatter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class TelemetryFormatterTest {

    @Test
    fun formatBatteryTemperature_formatsTenthsCelsiusAndRejectsInvalidSensors() {
        assertEquals("34.2°C", TelemetryFormatter.formatBatteryTemperature(342))
        assertEquals("25.0°C", TelemetryFormatter.formatBatteryTemperature(250))
        assertEquals("0.0°C", TelemetryFormatter.formatBatteryTemperature(0))
        assertEquals("-0.5°C", TelemetryFormatter.formatBatteryTemperature(-5))
        assertEquals("-12.3°C", TelemetryFormatter.formatBatteryTemperature(-123))
        assertEquals("-40.0°C", TelemetryFormatter.formatBatteryTemperature(-400))
        assertEquals("120.0°C", TelemetryFormatter.formatBatteryTemperature(1200))

        // Out-of-range sentinel readings return empty string
        assertEquals("", TelemetryFormatter.formatBatteryTemperature(-401))
        assertEquals("", TelemetryFormatter.formatBatteryTemperature(1201))
        assertEquals("", TelemetryFormatter.formatBatteryTemperature(Int.MIN_VALUE))
        assertEquals("", TelemetryFormatter.formatBatteryTemperature(Int.MAX_VALUE))
    }

    @Test
    fun formatBatteryLevel_handlesBoundsAndInvalidScales() {
        assertEquals(86, TelemetryFormatter.formatBatteryLevel(86, 100))
        assertEquals(50, TelemetryFormatter.formatBatteryLevel(1, 2))
        assertEquals(100, TelemetryFormatter.formatBatteryLevel(150, 100))
        assertEquals(0, TelemetryFormatter.formatBatteryLevel(0, 100))
        assertEquals(0, TelemetryFormatter.formatBatteryLevel(-5, 100))
        assertEquals(0, TelemetryFormatter.formatBatteryLevel(50, 0))
        assertEquals(0, TelemetryFormatter.formatBatteryLevel(50, -10))
    }

    @Test
    fun formatWeekdayChinese_mapsAllCalendarDays() {
        assertEquals("周日", TelemetryFormatter.formatWeekdayChinese(Calendar.SUNDAY))
        assertEquals("周一", TelemetryFormatter.formatWeekdayChinese(Calendar.MONDAY))
        assertEquals("周二", TelemetryFormatter.formatWeekdayChinese(Calendar.TUESDAY))
        assertEquals("周三", TelemetryFormatter.formatWeekdayChinese(Calendar.WEDNESDAY))
        assertEquals("周四", TelemetryFormatter.formatWeekdayChinese(Calendar.THURSDAY))
        assertEquals("周五", TelemetryFormatter.formatWeekdayChinese(Calendar.FRIDAY))
        assertEquals("周六", TelemetryFormatter.formatWeekdayChinese(Calendar.SATURDAY))
        assertEquals("", TelemetryFormatter.formatWeekdayChinese(0))
        assertEquals("", TelemetryFormatter.formatWeekdayChinese(99))
    }

    @Test
    fun buildTelemetryLine_composesTogglesAndChargingPrefix() {
        val fullCfg = AodConfig(showBatteryTemp = true, showWeekday = true)
        assertEquals(
            "⚡ 86% · 33.4°C · 周日",
            TelemetryFormatter.buildTelemetryLine(fullCfg, 86, 334, isCharging = true, Calendar.SUNDAY)
        )
        assertEquals(
            "86% · 33.4°C · 周二",
            TelemetryFormatter.buildTelemetryLine(fullCfg, 86, 334, isCharging = false, Calendar.TUESDAY)
        )
        // Invalid sensor reading omits temperature cleanly
        assertEquals(
            "100% · 周五",
            TelemetryFormatter.buildTelemetryLine(fullCfg, 140, 9999, isCharging = false, Calendar.FRIDAY)
        )

        val weekdayOnly = AodConfig(showBatteryTemp = false, showWeekday = true)
        assertEquals(
            "周三",
            TelemetryFormatter.buildTelemetryLine(weekdayOnly, 72, 310, isCharging = true, Calendar.WEDNESDAY)
        )

        val batteryOnly = AodConfig(showBatteryTemp = true, showWeekday = false)
        assertEquals(
            "⚡ 45% · 36.8°C",
            TelemetryFormatter.buildTelemetryLine(batteryOnly, 45, 368, isCharging = true, Calendar.MONDAY)
        )

        val none = AodConfig(showBatteryTemp = false, showWeekday = false)
        assertEquals(
            "",
            TelemetryFormatter.buildTelemetryLine(none, 45, 368, isCharging = true, Calendar.MONDAY)
        )
    }
}
