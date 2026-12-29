package io.github.colorosnova

import io.github.colorosnova.model.liquidnav.CornerStyle
import io.github.colorosnova.model.liquidnav.LiquidNavConfig
import io.github.colorosnova.model.liquidnav.MusicWaveMath
import io.github.colorosnova.model.liquidnav.MutablePillRect
import io.github.colorosnova.model.liquidnav.OledBurnInCalculator
import io.github.colorosnova.model.liquidnav.PillColorMath
import io.github.colorosnova.model.liquidnav.PillGeometry
import io.github.colorosnova.model.liquidnav.PillStyle
import io.github.colorosnova.model.liquidnav.PixelShift
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class LiquidNavUnitTest {

    @Test
    fun pillColorMath_auto_palette_interpolates_contrast_for_backdrop() {
        // darkIntensity = 0 (dark screen) -> bright pill; darkIntensity = 1 (light screen) -> dark pill
        val onDarkScreen = PillColorMath.computeAutoColor(0f)
        val onLightScreen = PillColorMath.computeAutoColor(1f)
        assertTrue(PillColorMath.relativeLuminance(onDarkScreen) > 0.8f)
        assertTrue(PillColorMath.relativeLuminance(onLightScreen) < 0.25f)

        val aurora = PillColorMath.resolveStylePalette(PillStyle.AURORA, 0.5f)
        assertTrue(aurora.animatedFlow)
        assertFalse(aurora.isStealth)
        assertEquals(5, aurora.colors.size)
        assertEquals(aurora.colors.first(), aurora.colors.last())
    }

    @Test
    fun pillColorMath_stealth_mode_and_corner_radius_calculation() {
        val stealth = PillColorMath.resolveStylePalette(PillStyle.STEALTH, 0.2f)
        assertTrue(stealth.isStealth)
        assertEquals(0, stealth.glowColor)
        assertEquals(0f, PillColorMath.effectiveAlphaFraction(LiquidNavConfig(style = PillStyle.STEALTH)), 0.001f)
        assertEquals(0.80f, PillColorMath.effectiveAlphaFraction(LiquidNavConfig(style = PillStyle.AURORA, opacityPercent = 80)), 0.001f)

        assertEquals(5.0f, PillColorMath.computeCornerRadiusPx(10f, CornerStyle.CAPSULE), 0.001f)
        assertEquals(2.8f, PillColorMath.computeCornerRadiusPx(10f, CornerStyle.ROUNDED), 0.001f)
    }

    @Test
    fun oledBurnInCalculator_stays_within_max_shift_and_zero_when_disabled() {
        assertEquals(PixelShift.ZERO, OledBurnInCalculator.computeShift(9_000_000L, enabled = false))

        var sawNonZero = false
        for (step in 0..25) {
            val shift = OledBurnInCalculator.computeShift(step * OledBurnInCalculator.SHIFT_INTERVAL_MS, enabled = true)
            assertTrue(abs(shift.dxPx) <= OledBurnInCalculator.MAX_SHIFT_X_PX + 0.0001f)
            assertTrue(abs(shift.dyPx) <= OledBurnInCalculator.MAX_SHIFT_Y_PX + 0.0001f)
            if (abs(shift.dxPx) > 0.1f || abs(shift.dyPx) > 0.1f) {
                sawNonZero = true
            }
        }
        assertTrue(sawNonZero)
    }

    @Test
    fun pillGeometry_centers_clamps_and_applies_oled_shift_within_view_bounds() {
        val cfg = LiquidNavConfig(
            widthDp = 120f,
            thicknessDp = 5f,
            bottomOffsetDp = 8f,
            cornerStyle = CornerStyle.CAPSULE
        )
        val rect = PillGeometry.computeBounds(
            viewWidthPx = 1080f,
            viewHeightPx = 120f,
            density = 3f,
            config = cfg,
            shift = PixelShift(2f, -1.5f)
        )
        assertEquals(360f, rect.width, 0.01f)
        assertEquals(15f, rect.height, 0.01f)
        assertEquals(542f, rect.centerX, 0.01f)
        assertEquals(7.5f, rect.cornerRadius, 0.01f)
        assertTrue(rect.left >= 0f && rect.right <= 1080f)
        assertTrue(rect.top >= 0f && rect.bottom <= 120f)

        // Narrow view clamps pill width within horizontal margins
        val narrow = PillGeometry.computeBounds(
            viewWidthPx = 100f,
            viewHeightPx = 40f,
            density = 2f,
            config = cfg
        )
        assertTrue(narrow.width <= 100f - 32f + 0.01f)
    }

    @Test
    fun musicWaveMath_returns_zeros_at_zero_morph_and_bounded_envelope_when_active() {
        val idle = MusicWaveMath.computeSegmentHeights(
            segmentCount = 17,
            phaseRad = 1.2f,
            sensitivity = 80,
            morphProgress = 0f
        )
        assertEquals(17, idle.size)
        assertTrue(idle.all { it == 0f })

        val active = MusicWaveMath.computeSegmentHeights(
            segmentCount = 17,
            phaseRad = 2.4f,
            sensitivity = 90,
            morphProgress = 1f
        )
        assertEquals(17, active.size)
        assertTrue(active.all { it in 0f..1f })
        // Hanning-like sine envelope tapers ends to 0 and peaks inside
        assertEquals(0f, active.first(), 0.001f)
        assertEquals(0f, active.last(), 0.001f)
        assertTrue(active[8] > 0.1f)
    }

    @Test
    fun liquidNavConfig_sanitizes_bounds_and_detects_effectively_invisible() {
        val dirty = LiquidNavConfig(
            widthDp = 5f,
            thicknessDp = 99f,
            bottomOffsetDp = -3f,
            opacityPercent = 150,
            musicSensitivity = 0
        ).sanitized()

        assertEquals(LiquidNavConfig.MIN_WIDTH_DP, dirty.widthDp, 0.001f)
        assertEquals(LiquidNavConfig.MAX_THICKNESS_DP, dirty.thicknessDp, 0.001f)
        assertEquals(LiquidNavConfig.MIN_BOTTOM_OFFSET_DP, dirty.bottomOffsetDp, 0.001f)
        assertEquals(LiquidNavConfig.MAX_OPACITY_PERCENT, dirty.opacityPercent)
        assertEquals(LiquidNavConfig.MIN_MUSIC_SENSITIVITY, dirty.musicSensitivity)

        assertTrue(LiquidNavConfig(style = PillStyle.STEALTH, opacityPercent = 90).isEffectivelyInvisible())
        assertTrue(LiquidNavConfig(style = PillStyle.AURORA, opacityPercent = 0).isEffectivelyInvisible())
        assertFalse(LiquidNavConfig(style = PillStyle.AURORA, opacityPercent = 50).isEffectivelyInvisible())
    }

    @Test
    fun liquidNav_defaults_to_zero_idle_animation_auto_and_zero_alloc_math_matches() {
        // Default style MUST be AUTO (no idle 120Hz LTPO drain, LN-01)
        assertEquals(PillStyle.AUTO, LiquidNavConfig.DEFAULT.style)
        assertEquals(PillStyle.AUTO, PillStyle.fromKey("unknown_style"))
        assertFalse(PillColorMath.resolveStylePalette(LiquidNavConfig.DEFAULT.style, 0.5f).animatedFlow)

        // Widened OLED burn-in shift bounds (LN-03) and zero-alloc parity
        assertEquals(6.0f, OledBurnInCalculator.MAX_SHIFT_X_PX, 0.001f)
        assertEquals(3.0f, OledBurnInCalculator.MAX_SHIFT_Y_PX, 0.001f)
        val outXy = FloatArray(2)
        val ts = 5L * OledBurnInCalculator.SHIFT_INTERVAL_MS
        val shiftObj = OledBurnInCalculator.computeShift(ts, enabled = true)
        OledBurnInCalculator.computeShiftInto(ts, enabled = true, outXy = outXy)
        assertEquals(shiftObj.dxPx, outXy[0], 0.0001f)
        assertEquals(shiftObj.dyPx, outXy[1], 0.0001f)

        // Zero-alloc PillGeometry.computeBoundsInto matches computeBounds
        val cfg = LiquidNavConfig.DEFAULT.sanitized()
        val rectObj = PillGeometry.computeBounds(1080f, 120f, 3f, cfg, shiftObj)
        val mutableRect = MutablePillRect()
        PillGeometry.computeBoundsInto(1080f, 120f, 3f, cfg, shiftObj.dxPx, shiftObj.dyPx, out = mutableRect)
        assertEquals(rectObj.left, mutableRect.left, 0.001f)
        assertEquals(rectObj.top, mutableRect.top, 0.001f)
        assertEquals(rectObj.right, mutableRect.right, 0.001f)
        assertEquals(rectObj.bottom, mutableRect.bottom, 0.001f)
        assertEquals(rectObj.cornerRadius, mutableRect.cornerRadius, 0.001f)

        // Zero-alloc MusicWaveMath.computeSegmentHeightsInto matches computeSegmentHeights
        val waveAlloc = MusicWaveMath.computeSegmentHeights(17, 1.8f, 75, 0.8f)
        val waveBuf = FloatArray(17)
        MusicWaveMath.computeSegmentHeightsInto(waveBuf, 1.8f, 75, 0.8f)
        assertArrayEquals(waveAlloc, waveBuf, 0.0001f)
    }
}
