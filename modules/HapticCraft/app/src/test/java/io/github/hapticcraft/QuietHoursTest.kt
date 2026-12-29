package io.github.hapticcraft

import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticProfile
import io.github.hapticcraft.model.PrefKeys
import io.github.hapticcraft.model.TactileCurveMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietHoursTest {

    @Test
    fun midnightWraparoundWindowEvaluatesAllBoundariesCorrectly() {
        val start = 23 * 60 // 23:00 (1380)
        val end = 7 * 60    // 07:00 (420)

        assertFalse("22:59 must be outside", TactileCurveMath.isWithinQuietHours(22 * 60 + 59, start, end))
        assertTrue("23:00 inclusive start must be inside", TactileCurveMath.isWithinQuietHours(23 * 60, start, end))
        assertTrue("23:59 must be inside", TactileCurveMath.isWithinQuietHours(23 * 60 + 59, start, end))
        assertTrue("00:00 midnight must be inside", TactileCurveMath.isWithinQuietHours(0, start, end))
        assertTrue("03:30 must be inside", TactileCurveMath.isWithinQuietHours(3 * 60 + 30, start, end))
        assertTrue("06:59 must be inside", TactileCurveMath.isWithinQuietHours(6 * 60 + 59, start, end))
        assertFalse("07:00 exclusive end must be outside", TactileCurveMath.isWithinQuietHours(7 * 60, start, end))
        assertFalse("14:00 afternoon must be outside", TactileCurveMath.isWithinQuietHours(14 * 60, start, end))
    }

    @Test
    fun sameDayWindowEvaluatesBoundariesCorrectly() {
        val start = 13 * 60 // 13:00
        val end = 15 * 60 + 30 // 15:30

        assertFalse(TactileCurveMath.isWithinQuietHours(12 * 60 + 59, start, end))
        assertTrue(TactileCurveMath.isWithinQuietHours(13 * 60, start, end))
        assertTrue(TactileCurveMath.isWithinQuietHours(14 * 60 + 15, start, end))
        assertTrue(TactileCurveMath.isWithinQuietHours(15 * 60 + 29, start, end))
        assertFalse(TactileCurveMath.isWithinQuietHours(15 * 60 + 30, start, end))
        assertFalse(TactileCurveMath.isWithinQuietHours(0, start, end))
    }

    @Test
    fun equalStartAndEndWindowIsAlwaysEmpty() {
        for (m in listOf(0, 60, 720, 1320, 1439)) {
            assertFalse(TactileCurveMath.isWithinQuietHours(m, 22 * 60, 22 * 60))
        }
    }

    @Test
    fun outOfRangeMinutesWrapModuloMinutesPerDay() {
        val start = 23 * 60
        val end = 7 * 60
        assertTrue(TactileCurveMath.isWithinQuietHours(-30, start, end)) // 23:30
        assertTrue(TactileCurveMath.isWithinQuietHours(24 * 60 + 60, start, end)) // 01:00
        assertFalse(TactileCurveMath.isWithinQuietHours(24 * 60 + 12 * 60, start, end)) // 12:00
    }

    @Test
    fun quietHoursSoftensAmplitudeAndRespectsMasterToggle() {
        val baseCfg = HapticConfig(
            masterEnabled = true,
            profile = HapticProfile.CRISP_MECHANICAL,
            amplitudeScalePct = 100,
            quietHoursEnabled = true,
            quietStartMinute = 23 * 60,
            quietEndMinute = 7 * 60,
            quietSoftenPct = 50
        )

        assertTrue(TactileCurveMath.isQuietHoursActive(baseCfg, 1 * 60))
        assertFalse(TactileCurveMath.isQuietHoursActive(baseCfg, 12 * 60))
        assertFalse(TactileCurveMath.isQuietHoursActive(baseCfg.copy(quietHoursEnabled = false), 1 * 60))
        assertFalse(TactileCurveMath.isQuietHoursActive(baseCfg.copy(masterEnabled = false), 1 * 60))

        val dayAmp = TactileCurveMath.scaleAmplitude(200, baseCfg, 12 * 60)
        val nightAmp = TactileCurveMath.scaleAmplitude(200, baseCfg, 1 * 60)
        assertTrue("Expected nightAmp($nightAmp) significantly lower than dayAmp($dayAmp)", nightAmp < dayAmp)
        assertTrue("Expected nightAmp($nightAmp) near half of dayAmp($dayAmp)",
            nightAmp in (dayAmp * 0.40).toInt()..(dayAmp * 0.60).toInt())

        val wfNight = TactileCurveMath.scaleWaveform(
            longArrayOf(0L, 20L),
            intArrayOf(0, 200),
            baseCfg,
            1 * 60
        )
        assertTrue(wfNight.quietHoursApplied)
        assertEquals(nightAmp, wfNight.peakAmplitude)
    }

    @Test
    fun configSanitizedClampsSlidersAndWrapsMinutes() {
        val dirty = HapticConfig(
            amplitudeScalePct = 999,
            durationScalePct = 10,
            quietStartMinute = -60,
            quietEndMinute = 26 * 60,
            quietSoftenPct = 5
        ).sanitized()

        assertEquals(PrefKeys.MAX_AMPLITUDE_PCT, dirty.amplitudeScalePct)
        assertEquals(PrefKeys.MIN_DURATION_PCT, dirty.durationScalePct)
        assertEquals(23 * 60, dirty.quietStartMinute)
        assertEquals(2 * 60, dirty.quietEndMinute)
        assertEquals(PrefKeys.MIN_QUIET_SOFTEN_PCT, dirty.quietSoftenPct)
    }
}
