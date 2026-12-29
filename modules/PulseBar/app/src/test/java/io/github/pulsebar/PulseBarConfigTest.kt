package io.github.pulsebar

import io.github.pulsebar.model.BarAlignment
import io.github.pulsebar.model.BatteryPreset
import io.github.pulsebar.model.PrefKeys
import io.github.pulsebar.model.PulseBarConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class PulseBarConfigTest {

    @Test
    fun roundTripsFullConfigThroughJsonAndMap() {
        val original = PulseBarConfig(
            moduleEnabled = true,
            batteryBarEnabled = true,
            batteryBarPreset = BatteryPreset.CYBER,
            batteryBarHeightDp = 4.0f,
            batteryBarOpacity = 84,
            batteryBarAlignment = BarAlignment.CENTER,
            batteryBarRoundedCap = false,
            batteryBarChargingShimmer = true,
            batteryBarHideWhenFull = true,
            batteryBarHideInFullscreen = false,
            clockEnabled = true,
            clockShowSeconds = true,
            clockShowWeekday = true,
            clockShowDate = true,
            clockPrefix = "✦",
            clockFontScalePercent = 115,
            clockBold = true,
            clockTabularNums = true,
            hideAlarm = true,
            hideVpn = true,
            hideNfc = false,
            hideBluetooth = true,
            hideVolte = true,
            hideHotspot = false,
            hideZen = true
        )

        val json = original.toJsonString()
        val fromJson = PulseBarConfig.fromJsonString(json)
        assertEquals(original, fromJson)

        val fromMap = PulseBarConfig.fromMap(original.toMap())
        assertEquals(original, fromMap)
    }

    @Test
    fun normalizesOutOfBoundsAndMalformedInputsSafely() {
        val extreme = PulseBarConfig(
            batteryBarHeightDp = 99.9f,
            batteryBarOpacity = 5,
            clockPrefix = "  Hello\nWorld 123456789  ",
            clockFontScalePercent = 250
        ).normalized()

        assertEquals(5.0f, extreme.batteryBarHeightDp, 0.001f)
        assertEquals(20, extreme.batteryBarOpacity)
        assertEquals("Hello World", extreme.clockPrefix)
        assertEquals(130, extreme.clockFontScalePercent)

        assertEquals(2.5f, PulseBarConfig.clampHeightDp(Float.NaN), 0.001f)
        assertEquals(1.0f, PulseBarConfig.clampHeightDp(-3f), 0.001f)
        assertEquals(3.5f, PulseBarConfig.clampHeightDp(3.6f), 0.001f)

        val fromInvalidMap = PulseBarConfig.fromMap(
            mapOf(
                PrefKeys.BATTERY_BAR_PRESET to "nonexistent_preset",
                PrefKeys.BATTERY_BAR_ALIGNMENT to "diagonal"
            )
        )
        assertEquals(BatteryPreset.AURORA, fromInvalidMap.batteryBarPreset)
        assertEquals(BarAlignment.LEFT, fromInvalidMap.batteryBarAlignment)

        assertEquals(PulseBarConfig.DEFAULT, PulseBarConfig.fromJsonString("{not valid json"))
        assertEquals(PulseBarConfig.DEFAULT, PulseBarConfig.fromJsonString(null))
    }
}
