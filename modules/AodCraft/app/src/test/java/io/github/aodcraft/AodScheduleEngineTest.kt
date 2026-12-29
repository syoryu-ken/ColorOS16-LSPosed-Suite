package io.github.aodcraft

import io.github.aodcraft.model.AodConfig
import io.github.aodcraft.model.AodScheduleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AodScheduleEngineTest {

    @Test
    fun midnightWraparoundWindow_evaluatesBoundariesAccurately() {
        val start = 23 * 60 + 30 // 23:30
        val end = 6 * 60 + 30    // 06:30

        assertFalse("23:29 is just before night start", AodScheduleEngine.isWithinWindow(23 * 60 + 29, start, end))
        assertTrue("23:30 is inclusive night start", AodScheduleEngine.isWithinWindow(23 * 60 + 30, start, end))
        assertTrue("23:59 is inside night window", AodScheduleEngine.isWithinWindow(23 * 60 + 59, start, end))
        assertTrue("00:00 midnight is inside night window", AodScheduleEngine.isWithinWindow(0, start, end))
        assertTrue("03:15 is inside night window", AodScheduleEngine.isWithinWindow(3 * 60 + 15, start, end))
        assertTrue("06:29 is just before night end", AodScheduleEngine.isWithinWindow(6 * 60 + 29, start, end))
        assertFalse("06:30 is exclusive night end", AodScheduleEngine.isWithinWindow(6 * 60 + 30, start, end))
        assertFalse("12:00 noon is daytime", AodScheduleEngine.isWithinWindow(12 * 60, start, end))
    }

    @Test
    fun sameDayWindow_evaluatesHalfOpenRange() {
        val start = 1 * 60       // 01:00
        val end = 5 * 60 + 30    // 05:30

        assertFalse(AodScheduleEngine.isWithinWindow(0 * 60 + 59, start, end))
        assertTrue(AodScheduleEngine.isWithinWindow(1 * 60, start, end))
        assertTrue(AodScheduleEngine.isWithinWindow(3 * 60, start, end))
        assertTrue(AodScheduleEngine.isWithinWindow(5 * 60 + 29, start, end))
        assertFalse(AodScheduleEngine.isWithinWindow(5 * 60 + 30, start, end))
        assertFalse(AodScheduleEngine.isWithinWindow(23 * 60, start, end))
    }

    @Test
    fun emptyWindow_whenStartEqualsEnd_alwaysReturnsFalse() {
        for (minute in listOf(0, 60, 720, 1320, 1439)) {
            assertFalse(AodScheduleEngine.isWithinWindow(minute, 22 * 60, 22 * 60))
        }
    }

    @Test
    fun negativeAndOverflowMinutes_normalizeCorrectlyAcrossMidnight() {
        val start = 23 * 60 + 30
        val end = 6 * 60 + 30

        // -30 mod 1440 == 1410 == 23:30 (night)
        assertTrue(AodScheduleEngine.isWithinWindow(-30, start, end))
        // -31 mod 1440 == 1409 == 23:29 (day)
        assertFalse(AodScheduleEngine.isWithinWindow(-31, start, end))
        // 1440 == 00:00 (night)
        assertTrue(AodScheduleEngine.isWithinWindow(1440, start, end))
        // 1440 + 720 == 12:00 (day)
        assertFalse(AodScheduleEngine.isWithinWindow(1440 + 720, start, end))
    }

    @Test
    fun resolveEffectiveBrightnessPercent_switchesBetweenDayAndNight() {
        val cfg = AodConfig(
            dayBrightnessPercent = 42,
            nightBrightnessPercent = 8,
            nightStartMinute = 23 * 60,
            nightEndMinute = 7 * 60
        )

        assertEquals(42, AodScheduleEngine.resolveEffectiveBrightnessPercent(cfg, 14 * 60))
        assertEquals(42, AodScheduleEngine.resolveEffectiveBrightnessPercent(cfg, 22 * 60 + 59))
        assertEquals(8, AodScheduleEngine.resolveEffectiveBrightnessPercent(cfg, 23 * 60))
        assertEquals(8, AodScheduleEngine.resolveEffectiveBrightnessPercent(cfg, 2 * 60 + 30))
        assertEquals(42, AodScheduleEngine.resolveEffectiveBrightnessPercent(cfg, 7 * 60))
    }

    @Test
    fun shouldPauseAod_respectsModuleEnabledAutoPauseAndNightWindow() {
        val activePauseCfg = AodConfig(
            moduleEnabled = true,
            autoPauseNightAod = true,
            nightStartMinute = 23 * 60 + 30,
            nightEndMinute = 6 * 60 + 30
        )
        assertTrue(AodScheduleEngine.shouldPauseAod(activePauseCfg, 0))
        assertTrue(AodScheduleEngine.shouldPauseAod(activePauseCfg, 23 * 60 + 45))
        assertFalse(AodScheduleEngine.shouldPauseAod(activePauseCfg, 9 * 60))

        val moduleDisabledCfg = activePauseCfg.copy(moduleEnabled = false)
        assertFalse(AodScheduleEngine.shouldPauseAod(moduleDisabledCfg, 0))

        val pauseOffCfg = activePauseCfg.copy(autoPauseNightAod = false)
        assertFalse(AodScheduleEngine.shouldPauseAod(pauseOffCfg, 0))
    }

    @Test
    fun brightnessConversions_areBoundedAndMonotonic() {
        assertEquals(0.01f, AodScheduleEngine.percentToFloatBrightness(-10), 1e-6f)
        assertEquals(0.01f, AodScheduleEngine.percentToFloatBrightness(1), 1e-6f)
        assertEquals(1.0f, AodScheduleEngine.percentToFloatBrightness(100), 1e-6f)
        assertEquals(1.0f, AodScheduleEngine.percentToFloatBrightness(250), 1e-6f)

        var prevFloat = 0f
        for (pct in 1..100) {
            val f = AodScheduleEngine.percentToFloatBrightness(pct)
            assertTrue("Expected $f >= $prevFloat at $pct%", f >= prevFloat)
            assertTrue(f in 0.01f..1.0f)
            prevFloat = f
        }

        // Standard 255 and ColorOS 4095 / 8191 scales
        assertEquals(3, AodScheduleEngine.percentToScaledIntBrightness(1, 255))
        assertEquals(255, AodScheduleEngine.percentToScaledIntBrightness(100, 255))
        assertEquals(41, AodScheduleEngine.percentToScaledIntBrightness(1, 4095))
        assertEquals(4095, AodScheduleEngine.percentToScaledIntBrightness(100, 4095))
        assertEquals(8191, AodScheduleEngine.percentToScaledIntBrightness(100, 8191))
        assertEquals(1, AodScheduleEngine.percentToScaledIntBrightness(50, 0))

        // Preview dim factor
        assertTrue(AodScheduleEngine.percentToPreviewDimFactor(1) in 0.28f..0.30f)
        assertEquals(1.0f, AodScheduleEngine.percentToPreviewDimFactor(100), 1e-6f)
    }

    @Test
    fun formatAndParseTimeString_handlesValidAndInvalidInputs() {
        assertEquals("00:00", AodScheduleEngine.formatMinuteOfDay(0))
        assertEquals("23:30", AodScheduleEngine.formatMinuteOfDay(23 * 60 + 30))
        assertEquals("06:30", AodScheduleEngine.formatMinuteOfDay(1440 + 6 * 60 + 30))

        assertEquals(0, AodScheduleEngine.parseTimeString("00:00"))
        assertEquals(23 * 60 + 30, AodScheduleEngine.parseTimeString("23:30"))
        assertNull(AodScheduleEngine.parseTimeString("24:00"))
        assertNull(AodScheduleEngine.parseTimeString("12:60"))
        assertNull(AodScheduleEngine.parseTimeString("not-a-time"))
        assertNull(AodScheduleEngine.parseTimeString(null))
    }
}
