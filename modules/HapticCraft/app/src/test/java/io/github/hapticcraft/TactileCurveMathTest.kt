package io.github.hapticcraft

import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticProfile
import io.github.hapticcraft.model.PrefKeys
import io.github.hapticcraft.model.TactileCurveMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TactileCurveMathTest {

    private val noonMinute = 12 * 60

    @Test
    fun silentAmplitudeAlwaysRemainsZero() {
        for (profile in HapticProfile.entries) {
            val highCfg = HapticConfig(
                masterEnabled = true,
                profile = profile,
                amplitudeScalePct = PrefKeys.MAX_AMPLITUDE_PCT,
                quietHoursEnabled = true,
                quietStartMinute = 0,
                quietEndMinute = 23 * 60
            )
            assertEquals(0, TactileCurveMath.scaleAmplitude(0, highCfg, noonMinute))
        }
    }

    @Test
    fun activeAmplitudeAlwaysClampedWithin1To255() {
        val extremeHigh = HapticConfig(
            masterEnabled = true,
            profile = HapticProfile.FIRM_TACTICAL,
            amplitudeScalePct = 500, // intentionally out of range; must sanitize
            quietHoursEnabled = false
        )
        val extremeLow = HapticConfig(
            masterEnabled = true,
            profile = HapticProfile.FEATHER_LIGHT,
            amplitudeScalePct = 1, // intentionally out of range; must sanitize
            quietHoursEnabled = true,
            quietStartMinute = 22 * 60,
            quietEndMinute = 8 * 60,
            quietSoftenPct = 5 // intentionally out of range; must sanitize to 20%
        )

        val testInputs = intArrayOf(-999, -1, 1, 2, 10, 64, 128, 192, 254, 255, 1000)
        for (raw in testInputs) {
            val hi = TactileCurveMath.scaleAmplitude(raw, extremeHigh, noonMinute)
            val lo = TactileCurveMath.scaleAmplitude(raw, extremeLow, 2 * 60)
            assertTrue("Expected high scaled $hi in 1..255 for raw=$raw", hi in 1..255)
            assertTrue("Expected low scaled $lo in 1..255 for raw=$raw", lo in 1..255)
        }
    }

    @Test
    fun defaultAmplitudeTokenHandledWhenEnabledAndDisabled() {
        val enabled = HapticConfig(masterEnabled = true, profile = HapticProfile.CRISP_MECHANICAL)
        val disabled = enabled.copy(masterEnabled = false)

        val scaledDefault = TactileCurveMath.scaleAmplitude(
            TactileCurveMath.DEFAULT_AMPLITUDE_TOKEN,
            enabled,
            noonMinute
        )
        assertTrue(scaledDefault in 1..255)
        assertEquals(
            TactileCurveMath.scaleAmplitude(TactileCurveMath.NOMINAL_DEFAULT_AMPLITUDE, enabled, noonMinute),
            scaledDefault
        )
        assertEquals(
            TactileCurveMath.DEFAULT_AMPLITUDE_TOKEN,
            TactileCurveMath.scaleAmplitude(TactileCurveMath.DEFAULT_AMPLITUDE_TOKEN, disabled, noonMinute)
        )
    }

    @Test
    fun profilesProduceOrderedTactileIntensityAtMidAmplitude() {
        val raw = 128
        val firm = TactileCurveMath.scaleAmplitude(raw, HapticConfig(profile = HapticProfile.FIRM_TACTICAL), noonMinute)
        val crisp = TactileCurveMath.scaleAmplitude(raw, HapticConfig(profile = HapticProfile.CRISP_MECHANICAL), noonMinute)
        val silk = TactileCurveMath.scaleAmplitude(raw, HapticConfig(profile = HapticProfile.SILK_GENTLE), noonMinute)
        val feather = TactileCurveMath.scaleAmplitude(raw, HapticConfig(profile = HapticProfile.FEATHER_LIGHT), noonMinute)

        assertTrue("Expected firm($firm) > crisp($crisp)", firm > crisp)
        assertTrue("Expected crisp($crisp) > silk($silk)", crisp > silk)
        assertTrue("Expected silk($silk) > feather($feather)", silk > feather)
    }

    @Test
    fun transientFloorProtectsMicroPulsesFromCollapsing() {
        val cfg = HapticConfig(
            masterEnabled = true,
            profile = HapticProfile.FIRM_TACTICAL,
            amplitudeScalePct = 100
        )
        val micro = TactileCurveMath.scaleAmplitude(1, cfg, noonMinute)
        assertTrue("Expected micro pulse ($micro) >= floor (${HapticProfile.FIRM_TACTICAL.transientFloor})",
            micro >= HapticProfile.FIRM_TACTICAL.transientFloor)
    }

    @Test
    fun floatAmplitudeScalingRespectsBoundsAndSpecialValues() {
        val cfg = HapticConfig(profile = HapticProfile.FIRM_TACTICAL, amplitudeScalePct = 150)
        assertEquals(1.0f, TactileCurveMath.scaleFloatAmplitude(Float.NaN, cfg, noonMinute), 1e-6f)
        assertEquals(1.0f, TactileCurveMath.scaleFloatAmplitude(Float.POSITIVE_INFINITY, cfg, noonMinute), 1e-6f)
        assertEquals(0f, TactileCurveMath.scaleFloatAmplitude(0f, cfg, noonMinute), 1e-6f)
        assertEquals(0f, TactileCurveMath.scaleFloatAmplitude(-0.5f, cfg, noonMinute), 1e-6f)

        val maxed = TactileCurveMath.scaleFloatAmplitude(1.4f, cfg, noonMinute)
        assertEquals(TactileCurveMath.MAX_FLOAT_SCALE, maxed, 1e-6f)

        val quietCfg = HapticConfig(
            profile = HapticProfile.FEATHER_LIGHT,
            amplitudeScalePct = 30,
            quietHoursEnabled = true,
            quietStartMinute = 23 * 60,
            quietEndMinute = 7 * 60,
            quietSoftenPct = 20
        )
        val floored = TactileCurveMath.scaleFloatAmplitude(0.1f, quietCfg, 1 * 60)
        assertEquals(TactileCurveMath.MIN_FLOAT_SCALE, floored, 1e-6f)
    }

    @Test
    fun durationScalingShapesShortPulsesBlendsMediumAndPreservesLongHolds() {
        val crispCfg = HapticConfig(
            masterEnabled = true,
            profile = HapticProfile.CRISP_MECHANICAL, // 0.78x
            durationScalePct = 100
        )
        // Off segments are never scaled
        assertEquals(50L, TactileCurveMath.scaleDurationMs(50L, isOffSegment = true, config = crispCfg))
        assertEquals(0L, TactileCurveMath.scaleDurationMs(0L, isOffSegment = false, config = crispCfg))

        // Short tactile pulse (<= 120ms): full 0.78x multiplier -> 100 * 0.78 = 78ms
        assertEquals(78L, TactileCurveMath.scaleDurationMs(100L, isOffSegment = false, config = crispCfg))

        // Midpoint between 120ms and 400ms is 260ms: multiplier blends halfway between 0.78 and 1.0 -> 0.89 -> 231ms
        val midScaled = TactileCurveMath.scaleDurationMs(260L, isOffSegment = false, config = crispCfg)
        assertEquals(231L, midScaled)

        // Long continuous hold (>= 400ms): preserved unchanged
        assertEquals(400L, TactileCurveMath.scaleDurationMs(400L, isOffSegment = false, config = crispCfg))
        assertEquals(1200L, TactileCurveMath.scaleDurationMs(1200L, isOffSegment = false, config = crispCfg))

        // Tiny pulse clamped to MIN_PULSE_DURATION_MS (4ms)
        val ultraCrisp = HapticConfig(profile = HapticProfile.FEATHER_LIGHT, durationScalePct = 50)
        assertEquals(
            TactileCurveMath.MIN_PULSE_DURATION_MS,
            TactileCurveMath.scaleDurationMs(2L, isOffSegment = false, config = ultraCrisp)
        )
        // Huge duration clamped to MAX_PULSE_DURATION_MS (10_000ms)
        assertEquals(
            TactileCurveMath.MAX_PULSE_DURATION_MS,
            TactileCurveMath.scaleDurationMs(99_999L, isOffSegment = false, config = crispCfg)
        )
    }

    @Test
    fun scaleWaveformPreservesSilenceGapsAndClampsActiveAmplitudes() {
        val cfg = HapticConfig(
            masterEnabled = true,
            profile = HapticProfile.CRISP_MECHANICAL,
            amplitudeScalePct = 120,
            durationScalePct = 80
        )
        val timings = longArrayOf(0L, 20L, 45L, 30L)
        val amplitudes = intArrayOf(0, 180, 0, 255)

        val scaled = TactileCurveMath.scaleWaveform(timings, amplitudes, cfg, noonMinute)

        assertEquals(4, scaled.timings.size)
        assertEquals(4, scaled.amplitudes.size)
        assertEquals(0L, scaled.timings[0])
        assertEquals(0, scaled.amplitudes[0])
        assertEquals(45L, scaled.timings[2]) // silence gap duration preserved
        assertEquals(0, scaled.amplitudes[2])
        assertTrue(scaled.amplitudes[1] in 1..255)
        assertEquals(255, scaled.amplitudes[3]) // clamped at hardware max 255
        assertEquals(scaled.timings.sum(), scaled.totalDurationMs)
        assertEquals(255, scaled.peakAmplitude)
        assertFalse(scaled.quietHoursApplied)
    }

    @Test
    fun scaleWaveformHandlesEmptyAndMismatchedArraysSafely() {
        val cfg = HapticConfig.DEFAULT
        val empty = TactileCurveMath.scaleWaveform(LongArray(0), IntArray(0), cfg, noonMinute)
        assertEquals(0, empty.timings.size)
        assertEquals(0L, empty.totalDurationMs)
        assertEquals(0, empty.peakAmplitude)

        val mismatched = TactileCurveMath.scaleWaveform(
            longArrayOf(0L, 15L, 40L, 20L),
            intArrayOf(0, 160),
            cfg,
            noonMinute
        )
        assertEquals(2, mismatched.timings.size)
        assertEquals(2, mismatched.amplitudes.size)
    }

    @Test
    fun formatMinuteOfDayNormalizesBounds() {
        assertEquals("00:00", TactileCurveMath.formatMinuteOfDay(0))
        assertEquals("23:00", TactileCurveMath.formatMinuteOfDay(23 * 60))
        assertEquals("07:05", TactileCurveMath.formatMinuteOfDay(7 * 60 + 5))
        assertEquals("23:00", TactileCurveMath.formatMinuteOfDay(-60))
        assertEquals("01:00", TactileCurveMath.formatMinuteOfDay(25 * 60))
    }
}
