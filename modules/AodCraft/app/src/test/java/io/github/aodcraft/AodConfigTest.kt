package io.github.aodcraft

import io.github.aodcraft.model.AodConfig
import io.github.aodcraft.model.AodPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AodConfigTest {

    @Test
    fun sanitized_clampsNumericRangesAndNormalizesScheduleMinutes() {
        val rawLow = AodConfig(
            dayBrightnessPercent = -20,
            nightBrightnessPercent = 0,
            nightStartMinute = -30,
            nightEndMinute = -1440,
            widgetVerticalBiasPercent = 2,
            paletteKey = "non_existent_palette"
        ).sanitized()

        assertEquals(AodConfig.MIN_DAY_BRIGHTNESS, rawLow.dayBrightnessPercent)
        assertEquals(AodConfig.MIN_NIGHT_BRIGHTNESS, rawLow.nightBrightnessPercent)
        assertEquals(23 * 60 + 30, rawLow.nightStartMinute)
        assertEquals(0, rawLow.nightEndMinute)
        assertEquals(AodConfig.MIN_VERTICAL_BIAS, rawLow.widgetVerticalBiasPercent)
        assertEquals(AodPalette.AURORA_CYAN.key, rawLow.paletteKey)

        val rawHigh = AodConfig(
            dayBrightnessPercent = 999,
            nightBrightnessPercent = 100,
            nightStartMinute = 1440 + 60,
            nightEndMinute = 2880 + 390,
            widgetVerticalBiasPercent = 150
        ).sanitized()

        assertEquals(AodConfig.MAX_DAY_BRIGHTNESS, rawHigh.dayBrightnessPercent)
        assertEquals(AodConfig.MAX_NIGHT_BRIGHTNESS, rawHigh.nightBrightnessPercent)
        assertEquals(60, rawHigh.nightStartMinute)
        assertEquals(390, rawHigh.nightEndMinute)
        assertEquals(AodConfig.MAX_VERTICAL_BIAS, rawHigh.widgetVerticalBiasPercent)
    }

    @Test
    fun sanitized_trimsFlattensNewlinesAndTruncatesSignature() {
        val multiline = "  Hello\r\nOLED\nWorld  "
        val cleaned = AodConfig(signatureText = multiline).sanitized()
        assertEquals("Hello  OLED World", cleaned.signatureText)

        val longSig = "A".repeat(80)
        val truncated = AodConfig(signatureText = longSig).sanitized()
        assertEquals(AodConfig.MAX_SIGNATURE_LENGTH, truncated.signatureText.length)
        assertEquals("A".repeat(AodConfig.MAX_SIGNATURE_LENGTH), truncated.signatureText)
    }

    @Test
    fun jsonRoundTrip_preservesAllFieldsAndHandlesMalformedJsonGracefully() {
        val original = AodConfig(
            moduleEnabled = false,
            widgetEnabled = true,
            brightnessOverrideEnabled = false,
            dayBrightnessPercent = 72,
            nightBrightnessPercent = 14,
            nightStartMinute = 22 * 60 + 15,
            nightEndMinute = 6 * 60 + 45,
            autoPauseNightAod = true,
            signatureText = "Never Settle · 2026",
            showBatteryTemp = false,
            showWeekday = true,
            showChargingBar = false,
            preserveNotificationTint = false,
            burnInProtectionEnabled = false,
            paletteKey = AodPalette.AMBER_EMBER.key,
            widgetVerticalBiasPercent = 64
        )

        val json = original.toJsonString()
        val parsed = AodConfig.fromJsonString(json)
        assertEquals(original, parsed)
        assertEquals(AodPalette.AMBER_EMBER, parsed.palette)
        assertFalse(parsed.moduleEnabled)
        assertTrue(parsed.autoPauseNightAod)

        // Malformed / null / blank JSON safely returns default config
        assertEquals(AodConfig(), AodConfig.fromJsonString(null))
        assertEquals(AodConfig(), AodConfig.fromJsonString("   "))
        assertEquals(AodConfig(), AodConfig.fromJsonString("{broken json"))
    }

    @Test
    fun paletteResolution_supportsAllFiveCuratedPalettes() {
        assertEquals(5, AodPalette.entries.size)
        val uniqueKeys = AodPalette.entries.map { it.key }.toSet()
        assertEquals(5, uniqueKeys.size)

        for (palette in AodPalette.entries) {
            assertEquals(palette, AodPalette.fromKey(palette.key))
        }
        assertEquals(AodPalette.AURORA_CYAN, AodPalette.fromKey(null))
        assertEquals(AodPalette.AURORA_CYAN, AodPalette.fromKey("unknown"))
    }
}
