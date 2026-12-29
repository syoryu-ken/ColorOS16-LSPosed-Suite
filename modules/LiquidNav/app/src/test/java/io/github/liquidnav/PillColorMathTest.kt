package io.github.liquidnav

import io.github.liquidnav.model.CornerStyle
import io.github.liquidnav.model.LiquidNavConfig
import io.github.liquidnav.model.PillColorMath
import io.github.liquidnav.model.PillStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillColorMathTest {

    @Test
    fun allSixStylesProduceValidPalettes() {
        for (style in PillStyle.entries) {
            val paletteOnDark = PillColorMath.resolveStylePalette(style, darkIntensity = 0f)
            val paletteOnLight = PillColorMath.resolveStylePalette(style, darkIntensity = 1f)

            assertTrue("Style $style must have >= 2 gradient stops", paletteOnDark.colors.size >= 2)
            assertTrue("Style $style must have >= 2 gradient stops", paletteOnLight.colors.size >= 2)
            assertEquals(style.animatedFlow, paletteOnDark.animatedFlow)
            assertEquals(style == PillStyle.STEALTH, paletteOnDark.isStealth)

            if (style == PillStyle.STEALTH) {
                assertEquals(0, PillColorMath.alpha(paletteOnDark.colors[0]))
                assertEquals(0, PillColorMath.alpha(paletteOnDark.glowColor))
            } else {
                assertTrue(
                    "Visible style $style should have opaque/visible alpha",
                    PillColorMath.alpha(paletteOnDark.colors[0]) > 180
                )
                assertTrue(
                    "Visible style $style should have non-zero glow alpha",
                    PillColorMath.alpha(paletteOnDark.glowColor) > 40
                )
            }
        }
    }

    @Test
    fun autoStyleBlendsSmoothlyWithDarkIntensity() {
        val colorOnDarkApp = PillColorMath.computeAutoColor(0f)
        val colorMid = PillColorMath.computeAutoColor(0.5f)
        val colorOnLightApp = PillColorMath.computeAutoColor(1f)

        val lumDarkApp = PillColorMath.relativeLuminance(colorOnDarkApp)
        val lumMid = PillColorMath.relativeLuminance(colorMid)
        val lumLightApp = PillColorMath.relativeLuminance(colorOnLightApp)

        // darkIntensity=0 -> bright pill for dark apps; darkIntensity=1 -> dark pill for white apps
        assertTrue("Expected bright pill on dark app (lum=$lumDarkApp)", lumDarkApp > 0.85f)
        assertTrue("Expected dark pill on light app (lum=$lumLightApp)", lumLightApp < 0.20f)
        assertTrue(
            "Expected strictly decreasing luminance: $lumDarkApp > $lumMid > $lumLightApp",
            lumDarkApp > lumMid && lumMid > lumLightApp
        )

        // Out-of-range darkIntensity clamps cleanly
        assertEquals(colorOnDarkApp, PillColorMath.computeAutoColor(-0.75f))
        assertEquals(colorOnLightApp, PillColorMath.computeAutoColor(2.5f))
    }

    @Test
    fun vividStylesDeepenSlightlyOnLightBackdrops() {
        for (style in listOf(PillStyle.AURORA, PillStyle.GLACIER, PillStyle.CYBER, PillStyle.AMBER)) {
            val onDark = PillColorMath.resolveStylePalette(style, 0f)
            val onLight = PillColorMath.resolveStylePalette(style, 1f)
            val lumDark = PillColorMath.relativeLuminance(onDark.colors[0])
            val lumLight = PillColorMath.relativeLuminance(onLight.colors[0])
            assertTrue(
                "Style $style should slightly deepen on white backdrop ($lumLight < $lumDark)",
                lumLight < lumDark
            )
            assertFalse(onDark.isStealth)
        }
    }

    @Test
    fun effectiveAlphaFractionRespectsStealthAndBounds() {
        val stealthCfg = LiquidNavConfig(style = PillStyle.STEALTH, opacityPercent = 100)
        assertEquals(0f, PillColorMath.effectiveAlphaFraction(stealthCfg), 0.0001f)
        assertTrue(stealthCfg.isEffectivelyInvisible())

        val zeroOpacity = LiquidNavConfig(style = PillStyle.AURORA, opacityPercent = 0)
        assertEquals(0f, PillColorMath.effectiveAlphaFraction(zeroOpacity), 0.0001f)
        assertTrue(zeroOpacity.isEffectivelyInvisible())

        val halfOpacity = LiquidNavConfig(style = PillStyle.GLACIER, opacityPercent = 50)
        assertEquals(0.5f, PillColorMath.effectiveAlphaFraction(halfOpacity), 0.0001f)

        val overMax = LiquidNavConfig(style = PillStyle.CYBER, opacityPercent = 180)
        assertEquals(1f, PillColorMath.effectiveAlphaFraction(overMax), 0.0001f)

        val underMin = LiquidNavConfig(style = PillStyle.AMBER, opacityPercent = -20)
        assertEquals(0f, PillColorMath.effectiveAlphaFraction(underMin), 0.0001f)
    }

    @Test
    fun cornerRadiusCalculationsMatchStyles() {
        assertEquals(6f, PillColorMath.computeCornerRadiusPx(12f, CornerStyle.CAPSULE), 0.001f)
        assertEquals(3.36f, PillColorMath.computeCornerRadiusPx(12f, CornerStyle.ROUNDED), 0.001f)
        assertEquals(0f, PillColorMath.computeCornerRadiusPx(-4f, CornerStyle.CAPSULE), 0.001f)
    }
}
