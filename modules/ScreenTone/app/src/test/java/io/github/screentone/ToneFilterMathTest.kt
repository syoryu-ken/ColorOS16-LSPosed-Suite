package io.github.screentone

import io.github.screentone.model.ScreenToneConfig
import io.github.screentone.model.ToneFilterMath
import io.github.screentone.model.TonePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ToneFilterMathTest {

    @Test
    fun zeroDimAndZeroWarmthProducesFullyTransparentOverlay() {
        for (preset in TonePreset.entries) {
            val stats = ToneFilterMath.computeOverlayStats(preset, dimPercent = 0, warmthPercent = 0)
            assertEquals(0, stats.argb)
            assertEquals(0, stats.clampedDimPercent)
            assertEquals(0, stats.clampedWarmthPercent)
            assertEquals(0f, stats.effectiveAlpha, 1e-6f)
            assertEquals(0, stats.effectiveAlphaPercent)
            assertFalse(stats.safetyCapTriggered)
            assertEquals(6500, stats.estimatedKelvin)
        }
    }

    @Test
    fun pureExtraDimComposesNeutralBlackAlpha() {
        val stats = ToneFilterMath.computeOverlayStats(TonePreset.EXTRA_DIM, dimPercent = 40, warmthPercent = 0)
        val alpha = (stats.argb ushr 24) and 0xFF
        val red = (stats.argb ushr 16) and 0xFF
        val green = (stats.argb ushr 8) and 0xFF
        val blue = stats.argb and 0xFF

        assertEquals((0.40f * 255f).roundToInt(), alpha)
        assertEquals(0, red)
        assertEquals(0, green)
        assertEquals(0, blue)
        assertFalse(stats.safetyCapTriggered)
        assertEquals(6500, stats.estimatedKelvin)
    }

    @Test
    fun pureWarmthComposesPresetTintChromaticity() {
        val preset = TonePreset.PAPER_WARM
        val stats = ToneFilterMath.computeOverlayStats(preset, dimPercent = 0, warmthPercent = 100)
        val alpha = (stats.argb ushr 24) and 0xFF
        val red = (stats.argb ushr 16) and 0xFF
        val green = (stats.argb ushr 8) and 0xFF
        val blue = stats.argb and 0xFF

        assertEquals((preset.maxTintAlpha * 255f).roundToInt(), alpha)
        assertEquals(preset.tintR, red)
        assertEquals(preset.tintG, green)
        assertEquals(preset.tintB, blue)
        assertEquals(preset.targetKelvinAtFull, stats.estimatedKelvin)
        assertFalse(stats.safetyCapTriggered)
    }

    @Test
    fun combinedDimAndWarmthFollowsPorterDuffSrcOver() {
        val preset = TonePreset.AMBER_NIGHT
        val dim = 30
        val warmth = 78
        val stats = ToneFilterMath.computeOverlayStats(preset, dim, warmth)

        val expectedDimAlpha = 0.30f
        val expectedTintAlpha = preset.maxTintAlpha * 0.78f
        val expectedRawAlpha = expectedDimAlpha + expectedTintAlpha * (1f - expectedDimAlpha)
        assertEquals(expectedRawAlpha, stats.rawCombinedAlpha, 1e-4f)
        assertFalse(stats.safetyCapTriggered)

        val alpha = (stats.argb ushr 24) and 0xFF
        val red = (stats.argb ushr 16) and 0xFF
        val green = (stats.argb ushr 8) and 0xFF
        val blue = stats.argb and 0xFF

        assertEquals((expectedRawAlpha * 255f).roundToInt(), alpha)
        // Warm amber must preserve R > G > B ordering
        assertTrue("Expected R ($red) > G ($green) > B ($blue)", red > green && green > blue)
        assertEquals(stats.argb, ToneFilterMath.composeOverlayArgb(preset, dim, warmth))
    }

    @Test
    fun userDimIsHardCappedAt70Percent() {
        assertEquals(0, ToneFilterMath.sanitizeDimPercent(-25))
        assertEquals(0, ToneFilterMath.sanitizeDimPercent(0))
        assertEquals(70, ToneFilterMath.sanitizeDimPercent(70))
        assertEquals(70, ToneFilterMath.sanitizeDimPercent(71))
        assertEquals(70, ToneFilterMath.sanitizeDimPercent(100))
        assertEquals(70, ToneFilterMath.sanitizeDimPercent(999))
    }

    @Test
    fun antiBlackoutCapTriggersWhenDimPlusTintExceeds75Percent() {
        // dim=70% + AMBER_NIGHT tint(0.44 * 100%) => raw = 0.70 + 0.44 * 0.30 = 0.832 > 0.75
        val stats = ToneFilterMath.computeOverlayStats(TonePreset.AMBER_NIGHT, dimPercent = 100, warmthPercent = 100)
        val alphaByte = (stats.argb ushr 24) and 0xFF

        assertEquals(ToneFilterMath.MAX_USER_DIM_PERCENT, stats.clampedDimPercent)
        assertEquals(100, stats.clampedWarmthPercent)
        assertTrue(stats.rawCombinedAlpha > ToneFilterMath.MAX_OVERLAY_ALPHA)
        assertTrue(stats.safetyCapTriggered)
        assertEquals(ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE, alphaByte)
        assertTrue(stats.effectiveAlpha <= ToneFilterMath.MAX_OVERLAY_ALPHA)
    }

    @Test
    fun exhaustiveSweepNeverExceedsAntiBlackoutSafetyLimits() {
        val dimCandidates = listOf(-100, -1, 0, 20, 50, 70, 75, 90, 100, 500)
        val warmthCandidates = listOf(-50, 0, 35, 70, 100, 250)

        for (preset in TonePreset.entries) {
            for (d in dimCandidates) {
                for (w in warmthCandidates) {
                    val stats = ToneFilterMath.computeOverlayStats(preset, d, w)
                    val alphaByte = (stats.argb ushr 24) and 0xFF
                    assertTrue(
                        "clampedDimPercent=${stats.clampedDimPercent} exceeded 70 for $preset($d,$w)",
                        stats.clampedDimPercent in 0..ToneFilterMath.MAX_USER_DIM_PERCENT
                    )
                    assertTrue(
                        "alphaByte=$alphaByte exceeded ${ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE} for $preset($d,$w)",
                        alphaByte in 0..ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE
                    )
                    assertTrue(
                        "effectiveAlpha=${stats.effectiveAlpha} exceeded 0.75 for $preset($d,$w)",
                        stats.effectiveAlpha <= ToneFilterMath.MAX_OVERLAY_ALPHA + 1e-6f
                    )
                }
            }
        }
    }

    @Test
    fun defenseInDepthClampAndLerpEnforce75PercentAlphaCeiling() {
        val opaqueBlack = 0xFF000000.toInt()
        val clampedBlack = ToneFilterMath.clampOverlayArgbSafety(opaqueBlack)
        assertEquals(ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE, (clampedBlack ushr 24) and 0xFF)
        assertEquals(0x000000, clampedBlack and 0x00FFFFFF)

        val safeAmber = 0x80FF9638.toInt()
        assertEquals(safeAmber, ToneFilterMath.clampOverlayArgbSafety(safeAmber))

        val lerped = ToneFilterMath.lerpArgb(0xFF102030.toInt(), 0xFF405060.toInt(), 0.5f)
        assertTrue(((lerped ushr 24) and 0xFF) <= ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE)

        val outOfRangeLerp = ToneFilterMath.lerpArgb(0x00000000, 0xFFFFFFFF.toInt(), 2.0f)
        assertEquals(ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE, (outOfRangeLerp ushr 24) and 0xFF)
    }

    @Test
    fun configSanitizedClampsTamperedValues() {
        val raw = ScreenToneConfig(
            dimIntensity = 98,
            warmthIntensity = 180,
            nightStartMinute = -60,
            nightEndMinute = 1500,
            nightDimIntensity = 95,
            nightWarmthIntensity = -10,
            boostBrightnessFloor = 10
        )
        val safe = raw.sanitized()
        assertEquals(70, safe.dimIntensity)
        assertEquals(100, safe.warmthIntensity)
        assertEquals(23 * 60, safe.nightStartMinute)
        assertEquals(60, safe.nightEndMinute)
        assertEquals(70, safe.nightDimIntensity)
        assertEquals(0, safe.nightWarmthIntensity)
        assertEquals(ToneFilterMath.MIN_BOOST_BRIGHTNESS, safe.boostBrightnessFloor)
    }
}
