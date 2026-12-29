package io.github.liquidnav

import io.github.liquidnav.model.CornerStyle
import io.github.liquidnav.model.LiquidNavConfig
import io.github.liquidnav.model.MusicWaveMath
import io.github.liquidnav.model.PillGeometry
import io.github.liquidnav.model.PixelShift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidNavGeometryAndConfigTest {

    @Test
    fun configSanitizedClampsAllDimensionsAndPercentages() {
        val tooSmall = LiquidNavConfig(
            widthDp = 10f,
            thicknessDp = 0.2f,
            bottomOffsetDp = -5f,
            opacityPercent = -30,
            musicSensitivity = 0
        ).sanitized()

        assertEquals(LiquidNavConfig.MIN_WIDTH_DP, tooSmall.widthDp, 0.001f)
        assertEquals(LiquidNavConfig.MIN_THICKNESS_DP, tooSmall.thicknessDp, 0.001f)
        assertEquals(LiquidNavConfig.MIN_BOTTOM_OFFSET_DP, tooSmall.bottomOffsetDp, 0.001f)
        assertEquals(LiquidNavConfig.MIN_OPACITY_PERCENT, tooSmall.opacityPercent)
        assertEquals(LiquidNavConfig.MIN_MUSIC_SENSITIVITY, tooSmall.musicSensitivity)

        val tooLarge = LiquidNavConfig(
            widthDp = 500f,
            thicknessDp = 30f,
            bottomOffsetDp = 80f,
            opacityPercent = 250,
            musicSensitivity = 300
        ).sanitized()

        assertEquals(LiquidNavConfig.MAX_WIDTH_DP, tooLarge.widthDp, 0.001f)
        assertEquals(LiquidNavConfig.MAX_THICKNESS_DP, tooLarge.thicknessDp, 0.001f)
        assertEquals(LiquidNavConfig.MAX_BOTTOM_OFFSET_DP, tooLarge.bottomOffsetDp, 0.001f)
        assertEquals(LiquidNavConfig.MAX_OPACITY_PERCENT, tooLarge.opacityPercent)
        assertEquals(LiquidNavConfig.MAX_MUSIC_SENSITIVITY, tooLarge.musicSensitivity)
    }

    @Test
    fun pillGeometryComputesExactPixelsOnStandardSystemUiBar() {
        // OnePlus Ace 5 Pro ~1264px width at density ~3.0, nav bar height 96px (32dp)
        val cfg = LiquidNavConfig(
            widthDp = 140f,
            thicknessDp = 5f,
            bottomOffsetDp = 8f,
            cornerStyle = CornerStyle.CAPSULE
        )
        val rect = PillGeometry.computeBounds(
            viewWidthPx = 1264f,
            viewHeightPx = 96f,
            density = 3f,
            config = cfg,
            shift = PixelShift.ZERO
        )

        assertEquals(420f, rect.width, 0.1f)
        assertEquals(15f, rect.height, 0.1f)
        assertEquals(632f, rect.centerX, 0.1f)
        assertEquals(96f - 24f, rect.bottom, 0.1f)
        assertEquals(7.5f, rect.cornerRadius, 0.1f)
    }

    @Test
    fun pillGeometryNeverClipsOutOfCompactOrNarrowViews() {
        val extremeCfg = LiquidNavConfig(
            widthDp = 220f,
            thicknessDp = 9f,
            bottomOffsetDp = 20f
        )
        // Compact 18dp (54px) NavigationHandle and narrow 160dp (480px) view
        val rect = PillGeometry.computeBounds(
            viewWidthPx = 480f,
            viewHeightPx = 54f,
            density = 3f,
            config = extremeCfg,
            shift = PixelShift(2f, -1.5f)
        )

        assertTrue("left must be >= 0 (was ${rect.left})", rect.left >= 0f)
        assertTrue("right must be <= 480 (was ${rect.right})", rect.right <= 480f)
        assertTrue("top must be >= 0 (was ${rect.top})", rect.top >= 0f)
        assertTrue("bottom must be <= 54 (was ${rect.bottom})", rect.bottom <= 54f)
        assertTrue("height must remain visible (was ${rect.height})", rect.height >= 20f)
    }

    @Test
    fun musicWaveMathProducesBoundedCenterWeightedHeights() {
        val idle = MusicWaveMath.computeSegmentHeights(
            segmentCount = 17,
            phaseRad = 1.2f,
            sensitivity = 80,
            morphProgress = 0f
        )
        assertEquals(17, idle.size)
        assertTrue(idle.all { it == 0f })

        val lowSens = MusicWaveMath.computeSegmentHeights(17, phaseRad = 2.5f, sensitivity = 20, morphProgress = 1f)
        val highSens = MusicWaveMath.computeSegmentHeights(17, phaseRad = 2.5f, sensitivity = 100, morphProgress = 1f)

        assertTrue(highSens.all { it in 0f..1f })
        assertTrue("High sensitivity should exceed low sensitivity at center", highSens[8] > lowSens[8])
        assertTrue("Wave should taper gracefully at endpoints", highSens[0] < highSens[8] && highSens[16] < highSens[8])
    }
}
