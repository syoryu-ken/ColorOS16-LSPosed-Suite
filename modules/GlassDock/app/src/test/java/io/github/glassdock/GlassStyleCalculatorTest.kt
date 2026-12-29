package io.github.glassdock

import io.github.glassdock.model.GlassConfig
import io.github.glassdock.model.GlassPreset
import io.github.glassdock.model.GlassStyleCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassStyleCalculatorTest {

    @Test
    fun resolveDockGlass_adaptsLightVsDarkAcrossAllPresets() {
        for (preset in GlassPreset.entries) {
            val cfg = GlassConfig.DEFAULT.withPreset(preset)
            val light = GlassStyleCalculator.resolveDockGlass(cfg, isDarkMode = false)
            val dark = GlassStyleCalculator.resolveDockGlass(cfg, isDarkMode = true)

            assertEquals("Light RGB mismatch for ${preset.key}", preset.lightFillRgb, GlassStyleCalculator.extractRgb(light.fillColorArgb))
            assertEquals("Dark RGB mismatch for ${preset.key}", preset.darkFillRgb, GlassStyleCalculator.extractRgb(dark.fillColorArgb))
            assertNotEquals("Light and dark fill RGB should differ for ${preset.key}", light.fillColorArgb, dark.fillColorArgb)

            assertEquals(
                GlassStyleCalculator.percentToAlphaByte(preset.defaultLightAlphaPercent),
                light.fillAlphaByte
            )
            assertEquals(
                GlassStyleCalculator.percentToAlphaByte(preset.defaultDarkAlphaPercent),
                dark.fillAlphaByte
            )

            assertEquals(preset.lightRimRgb, GlassStyleCalculator.extractRgb(light.strokeColorArgb))
            assertEquals(preset.darkRimRgb, GlassStyleCalculator.extractRgb(dark.strokeColorArgb))
            assertTrue("Light rim alpha should be > 0 for ${preset.key}", light.strokeAlphaByte > 0)
            assertTrue("Dark rim alpha should be > 0 for ${preset.key}", dark.strokeAlphaByte > 0)
            assertEquals(preset.defaultCornerRadiusDp, light.cornerRadiusDp)
            assertEquals(preset.defaultHorizontalMarginDp, light.horizontalMarginDp)
        }
    }

    @Test
    fun resolveDockGlass_respectsRimAndElevationToggles() {
        val disabledExtras = GlassConfig.DEFAULT.copy(
            dockRimHighlightEnabled = false,
            dockElevationEnabled = false
        )
        val style = GlassStyleCalculator.resolveDockGlass(disabledExtras, isDarkMode = false)
        assertEquals(0, style.strokeAlphaByte)
        assertEquals(0, style.strokeColorArgb)
        assertEquals(0f, style.strokeWidthDp, 0.001f)
        assertEquals(0, style.specularTopColorArgb)
        assertEquals(0f, style.elevationDp, 0.001f)
        assertEquals(0, GlassStyleCalculator.extractAlpha(style.shadowColorArgb))

        val enabledExtras = GlassConfig.DEFAULT.copy(
            dockRimHighlightEnabled = true,
            dockElevationEnabled = true
        )
        val styleOn = GlassStyleCalculator.resolveDockGlass(enabledExtras, isDarkMode = true)
        assertTrue(styleOn.strokeAlphaByte > 0)
        assertEquals(1.0f, styleOn.strokeWidthDp, 0.001f)
        assertTrue(GlassStyleCalculator.extractAlpha(styleOn.specularTopColorArgb) > 0)
        assertEquals(6.0f, styleOn.elevationDp, 0.001f)
        assertTrue(GlassStyleCalculator.extractAlpha(styleOn.shadowColorArgb) > 0)
    }

    @Test
    fun clamping_enforcesAllParameterBounds() {
        val tooLow = GlassConfig(
            dockCornerRadiusDp = -10,
            dockLightAlphaPercent = 0,
            dockDarkAlphaPercent = -5,
            dockHorizontalMarginDp = -20,
            dockBottomMarginDp = -3,
            desktopIconScalePercent = 40,
            notificationCardAlphaPercent = 10,
            shadeScrimDimPercent = 5
        ).clamped()

        assertEquals(GlassStyleCalculator.MIN_CORNER_RADIUS_DP, tooLow.dockCornerRadiusDp)
        assertEquals(GlassStyleCalculator.MIN_DOCK_ALPHA_PERCENT, tooLow.dockLightAlphaPercent)
        assertEquals(GlassStyleCalculator.MIN_DOCK_ALPHA_PERCENT, tooLow.dockDarkAlphaPercent)
        assertEquals(GlassStyleCalculator.MIN_HORIZONTAL_MARGIN_DP, tooLow.dockHorizontalMarginDp)
        assertEquals(GlassStyleCalculator.MIN_BOTTOM_MARGIN_DP, tooLow.dockBottomMarginDp)
        assertEquals(GlassStyleCalculator.MIN_ICON_SCALE_PERCENT, tooLow.desktopIconScalePercent)
        assertEquals(GlassStyleCalculator.MIN_NOTIFICATION_ALPHA_PERCENT, tooLow.notificationCardAlphaPercent)
        assertEquals(GlassStyleCalculator.MIN_SCRIM_DIM_PERCENT, tooLow.shadeScrimDimPercent)

        val tooHigh = GlassConfig(
            dockCornerRadiusDp = 999,
            dockLightAlphaPercent = 150,
            dockDarkAlphaPercent = 200,
            dockHorizontalMarginDp = 100,
            dockBottomMarginDp = 80,
            desktopIconScalePercent = 250,
            notificationCardAlphaPercent = 140,
            shadeScrimDimPercent = 180
        ).clamped()

        assertEquals(GlassStyleCalculator.MAX_CORNER_RADIUS_DP, tooHigh.dockCornerRadiusDp)
        assertEquals(GlassStyleCalculator.MAX_DOCK_ALPHA_PERCENT, tooHigh.dockLightAlphaPercent)
        assertEquals(GlassStyleCalculator.MAX_DOCK_ALPHA_PERCENT, tooHigh.dockDarkAlphaPercent)
        assertEquals(GlassStyleCalculator.MAX_HORIZONTAL_MARGIN_DP, tooHigh.dockHorizontalMarginDp)
        assertEquals(GlassStyleCalculator.MAX_BOTTOM_MARGIN_DP, tooHigh.dockBottomMarginDp)
        assertEquals(GlassStyleCalculator.MAX_ICON_SCALE_PERCENT, tooHigh.desktopIconScalePercent)
        assertEquals(GlassStyleCalculator.MAX_NOTIFICATION_ALPHA_PERCENT, tooHigh.notificationCardAlphaPercent)
        assertEquals(GlassStyleCalculator.MAX_SCRIM_DIM_PERCENT, tooHigh.shadeScrimDimPercent)
    }

    @Test
    fun masterAndSystemUiDisable_returnNeutralDefaults() {
        val disabledMaster = GlassConfig.DEFAULT.copy(
            masterEnabled = false,
            desktopIconScalePercent = 90,
            notificationCardAlphaPercent = 70,
            shadeScrimDimPercent = 45
        )
        assertEquals(1.0f, GlassStyleCalculator.resolveIconScaleFactor(disabledMaster), 0.0001f)
        assertEquals(1.0f, GlassStyleCalculator.resolveNotificationCardAlpha(disabledMaster), 0.0001f)
        assertEquals(1.0f, GlassStyleCalculator.resolveScrimScale(disabledMaster), 0.0001f)
        assertEquals(0, GlassStyleCalculator.resolveNotificationBorderArgb(disabledMaster, false))

        val disabledSysUi = GlassConfig.DEFAULT.copy(
            masterEnabled = true,
            systemUiEnabled = false,
            desktopIconScalePercent = 112,
            notificationCardAlphaPercent = 65,
            shadeScrimDimPercent = 50
        )
        assertEquals(1.12f, GlassStyleCalculator.resolveIconScaleFactor(disabledSysUi), 0.0001f)
        assertEquals(1.0f, GlassStyleCalculator.resolveNotificationCardAlpha(disabledSysUi), 0.0001f)
        assertEquals(1.0f, GlassStyleCalculator.resolveScrimScale(disabledSysUi), 0.0001f)
        assertEquals(0, GlassStyleCalculator.resolveNotificationBorderArgb(disabledSysUi, true))
    }

    @Test
    fun applyScrimScale_preservesZeroAndScalesProportionally() {
        assertEquals(0f, GlassStyleCalculator.applyScrimScale(0f, 0.5f), 0.0001f)
        assertEquals(0f, GlassStyleCalculator.applyScrimScale(-0.2f, 0.5f), 0.0001f)
        assertEquals(0f, GlassStyleCalculator.applyScrimScale(Float.NaN, 0.5f), 0.0001f)
        assertEquals(0.40f, GlassStyleCalculator.applyScrimScale(0.80f, 0.50f), 0.0001f)
        // Scale below 0.30 clamps up to MIN_SCRIM_DIM_PERCENT (0.30)
        assertEquals(0.24f, GlassStyleCalculator.applyScrimScale(0.80f, 0.10f), 0.0001f)
        // Result never exceeds 1.0f
        assertEquals(1.0f, GlassStyleCalculator.applyScrimScale(1.2f, 1.5f), 0.0001f)
    }

    @Test
    fun presetFromKey_fallsBackToIosFrost() {
        assertEquals(GlassPreset.COLOROS_AURORA, GlassPreset.fromKey("coloros_aurora"))
        assertEquals(GlassPreset.MIDNIGHT_OBSIDIAN, GlassPreset.fromKey("midnight_obsidian"))
        assertEquals(GlassPreset.MINIMAL_OUTLINE, GlassPreset.fromKey("minimal_outline"))
        assertEquals(GlassPreset.IOS_FROST, GlassPreset.fromKey("unknown_preset"))
        assertEquals(GlassPreset.IOS_FROST, GlassPreset.fromKey(null))
    }
}
