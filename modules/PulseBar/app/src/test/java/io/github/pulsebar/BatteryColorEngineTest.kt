package io.github.pulsebar

import io.github.pulsebar.model.BarAlignment
import io.github.pulsebar.model.BatteryColorEngine
import io.github.pulsebar.model.BatteryPreset
import io.github.pulsebar.model.PulseBarConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryColorEngineTest {

    @Test
    fun lerpColorInterpolatesAndClampsEndpoints() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        assertEquals(black, BatteryColorEngine.lerpColor(black, white, -0.5f))
        assertEquals(white, BatteryColorEngine.lerpColor(black, white, 1.5f))

        val mid = BatteryColorEngine.lerpColor(black, white, 0.5f)
        assertEquals(255, BatteryColorEngine.alpha(mid))
        assertEquals(128, BatteryColorEngine.red(mid))
        assertEquals(128, BatteryColorEngine.green(mid))
        assertEquals(128, BatteryColorEngine.blue(mid))
    }

    @Test
    fun applyOpacityScalesAlphaWithoutAlteringRgb() {
        val cyan = 0xFF00E5FF.toInt()
        val half = BatteryColorEngine.applyOpacity(cyan, 50)
        assertEquals(128, BatteryColorEngine.alpha(half))
        assertEquals(0x00, BatteryColorEngine.red(half))
        assertEquals(0xE5, BatteryColorEngine.green(half))
        assertEquals(0xFF, BatteryColorEngine.blue(half))

        val zero = BatteryColorEngine.applyOpacity(cyan, 0)
        assertEquals(0, BatteryColorEngine.alpha(zero))
    }

    @Test
    fun dynamicColorRampTransitionsRedToAmberToGreen() {
        val low = BatteryColorEngine.dynamicColorForLevel(5)
        assertTrue("Low battery should be red-dominant", BatteryColorEngine.red(low) > 200)
        assertTrue("Low battery green channel should be low", BatteryColorEngine.green(low) < 90)

        val mid = BatteryColorEngine.dynamicColorForLevel(50)
        assertTrue("Mid battery should have high red+green (amber)", BatteryColorEngine.red(mid) > 220)
        assertTrue("Mid battery should have high green (amber)", BatteryColorEngine.green(mid) > 140)
        assertTrue("Mid battery blue should stay low", BatteryColorEngine.blue(mid) < 40)

        val full = BatteryColorEngine.dynamicColorForLevel(100)
        assertTrue("Full battery should be green-dominant", BatteryColorEngine.green(full) > 190)
        assertTrue("Full battery red channel should be low", BatteryColorEngine.red(full) < 80)
    }

    @Test
    fun resolvesGradientColorsForAllPresets() {
        for (preset in BatteryPreset.entries) {
            val colors = BatteryColorEngine.resolveGradientColors(preset, batteryPercent = 65, opacityPercent = 80)
            assertEquals("Preset ${preset.key} should produce 3 stops", 3, colors.size)
            for (c in colors) {
                assertEquals(204, BatteryColorEngine.alpha(c))
            }
        }
    }

    @Test
    fun computesBarBoundsForAllAlignmentsAndClamps() {
        val (l1, r1) = BatteryColorEngine.computeBarBounds(1000f, 40f, BarAlignment.LEFT)
        assertEquals(0f, l1, 0.01f)
        assertEquals(400f, r1, 0.01f)

        val (l2, r2) = BatteryColorEngine.computeBarBounds(1000f, 40f, BarAlignment.CENTER)
        assertEquals(300f, l2, 0.01f)
        assertEquals(700f, r2, 0.01f)

        val (l3, r3) = BatteryColorEngine.computeBarBounds(1000f, 40f, BarAlignment.RIGHT)
        assertEquals(600f, l3, 0.01f)
        assertEquals(1000f, r3, 0.01f)

        val (clampedLowL, clampedLowR) = BatteryColorEngine.computeBarBounds(1000f, -20f, BarAlignment.LEFT)
        assertEquals(0f, clampedLowR - clampedLowL, 0.01f)

        val (clampedHighL, clampedHighR) = BatteryColorEngine.computeBarBounds(1000f, 150f, BarAlignment.CENTER)
        assertEquals(0f, clampedHighL, 0.01f)
        assertEquals(1000f, clampedHighR, 0.01f)
    }

    @Test
    fun evaluatesVisibilityRulesForFullAndFullscreen() {
        val cfg = PulseBarConfig(
            moduleEnabled = true,
            batteryBarEnabled = true,
            batteryBarHideWhenFull = true,
            batteryBarHideInFullscreen = true
        )
        assertTrue(BatteryColorEngine.shouldBeVisible(cfg, batteryPercent = 99, isFullscreen = false))
        assertFalse(BatteryColorEngine.shouldBeVisible(cfg, batteryPercent = 100, isFullscreen = false))
        assertFalse(BatteryColorEngine.shouldBeVisible(cfg, batteryPercent = 50, isFullscreen = true))
        assertTrue(
            BatteryColorEngine.shouldBeVisible(
                cfg.copy(batteryBarHideInFullscreen = false),
                batteryPercent = 50,
                isFullscreen = true
            )
        )
        assertFalse(
            BatteryColorEngine.shouldBeVisible(
                cfg.copy(moduleEnabled = false),
                batteryPercent = 50,
                isFullscreen = false
            )
        )
    }
}
