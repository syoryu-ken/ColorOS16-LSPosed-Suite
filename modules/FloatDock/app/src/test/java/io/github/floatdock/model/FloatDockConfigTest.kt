package io.github.floatdock.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for [DockAction] 6-slot serialization/deserialization and [FloatDockConfig] clamping.
 */
class FloatDockConfigTest {

    @Test
    fun serializeAndDeserializeSlots_roundTripsCustomSixSlotLayout() {
        val customSlots = listOf(
            DockAction.SCREEN_OFF,
            DockAction.DARK_MODE,
            DockAction.RINGER_TOGGLE,
            DockAction.VOLUME_PANEL,
            DockAction.TORCH,
            DockAction.SCREENSHOT
        )
        val json = DockAction.serializeSlots(customSlots)
        assertEquals(
            """["screen_off","dark_mode","ringer_toggle","volume_panel","torch","screenshot"]""",
            json
        )
        val restored = DockAction.deserializeSlots(json)
        assertEquals(customSlots, restored)
    }

    @Test
    fun deserializeSlots_handlesNullBlankAndMalformedJsonGracefully() {
        assertEquals(DockAction.DEFAULT_SLOTS, DockAction.deserializeSlots(null))
        assertEquals(DockAction.DEFAULT_SLOTS, DockAction.deserializeSlots(""))
        assertEquals(DockAction.DEFAULT_SLOTS, DockAction.deserializeSlots("   "))
        assertEquals(DockAction.DEFAULT_SLOTS, DockAction.deserializeSlots("[not-valid-json"))
    }

    @Test
    fun deserializeSlots_fillsShortUnknownAndTruncatesExcessEntries() {
        val partialAndUnknown = """["dark_mode", "unknown_action", "ringer_toggle"]"""
        val restored = DockAction.deserializeSlots(partialAndUnknown)
        assertEquals(DockAction.SLOT_COUNT, restored.size)
        assertEquals(DockAction.DARK_MODE, restored[0])
        assertEquals(DockAction.DEFAULT_SLOTS[1], restored[1])
        assertEquals(DockAction.RINGER_TOGGLE, restored[2])
        assertEquals(DockAction.DEFAULT_SLOTS[3], restored[3])
        assertEquals(DockAction.DEFAULT_SLOTS[4], restored[4])
        assertEquals(DockAction.DEFAULT_SLOTS[5], restored[5])

        val oversized = """["torch","torch","torch","torch","torch","torch","screen_off","dark_mode"]"""
        val truncated = DockAction.deserializeSlots(oversized)
        assertEquals(DockAction.SLOT_COUNT, truncated.size)
        assertTrue(truncated.all { it == DockAction.TORCH })
    }

    @Test
    fun deserializeSlots_supportsLegacyCsvAndCaseInsensitiveKeys() {
        val csv = " SCREEN_OFF, Torch , notifications, SCREENSHOT, ringer_toggle, dark_mode "
        val restored = DockAction.deserializeSlots(csv)
        assertEquals(
            listOf(
                DockAction.SCREEN_OFF,
                DockAction.TORCH,
                DockAction.NOTIFICATIONS,
                DockAction.SCREENSHOT,
                DockAction.RINGER_TOGGLE,
                DockAction.DARK_MODE
            ),
            restored
        )
    }

    @Test
    fun fromKey_resolvesAllEightDockActionsAndRejectsInvalid() {
        for (action in DockAction.entries) {
            assertEquals(action, DockAction.fromKey(action.key))
            assertEquals(action, DockAction.fromKey("  ${action.key.uppercase()}  "))
        }
        assertNull(DockAction.fromKey(null))
        assertNull(DockAction.fromKey(""))
        assertNull(DockAction.fromKey("nonexistent"))
    }

    @Test
    fun floatDockConfigClamped_enforcesBoundsAndNormalizesSlotCount() {
        val extremeLow = FloatDockConfig(
            handleWidthDp = -5,
            handleHeightDp = 10,
            verticalPosPercent = -10,
            handleAlphaPercent = -1,
            wheelRadiusDp = 50,
            slots = listOf(DockAction.TORCH)
        ).clamped()

        assertEquals(FloatDockConfig.MIN_HANDLE_WIDTH_DP, extremeLow.handleWidthDp)
        assertEquals(FloatDockConfig.MIN_HANDLE_HEIGHT_DP, extremeLow.handleHeightDp)
        assertEquals(FloatDockConfig.MIN_VERTICAL_POS_PERCENT, extremeLow.verticalPosPercent)
        assertEquals(FloatDockConfig.MIN_HANDLE_ALPHA_PERCENT, extremeLow.handleAlphaPercent)
        assertEquals(FloatDockConfig.MIN_WHEEL_RADIUS_DP, extremeLow.wheelRadiusDp)
        assertEquals(DockAction.SLOT_COUNT, extremeLow.slots.size)
        assertEquals(DockAction.TORCH, extremeLow.slots[0])
        assertEquals(DockAction.DEFAULT_SLOTS[5], extremeLow.slots[5])

        val extremeHigh = FloatDockConfig(
            handleWidthDp = 999,
            handleHeightDp = 999,
            verticalPosPercent = 120,
            handleAlphaPercent = 250,
            wheelRadiusDp = 500,
            slots = DockAction.entries // 8 entries -> truncated to first 6
        ).clamped()

        assertEquals(FloatDockConfig.MAX_HANDLE_WIDTH_DP, extremeHigh.handleWidthDp)
        assertEquals(FloatDockConfig.MAX_HANDLE_HEIGHT_DP, extremeHigh.handleHeightDp)
        assertEquals(FloatDockConfig.MAX_VERTICAL_POS_PERCENT, extremeHigh.verticalPosPercent)
        assertEquals(FloatDockConfig.MAX_HANDLE_ALPHA_PERCENT, extremeHigh.handleAlphaPercent)
        assertEquals(FloatDockConfig.MAX_WHEEL_RADIUS_DP, extremeHigh.wheelRadiusDp)
        assertEquals(DockAction.entries.take(6), extremeHigh.slots)
    }

    @Test
    fun triggerSideAndGlassStyle_helpersWorkCorrectly() {
        assertTrue(TriggerSide.LEFT.includesLeft())
        assertFalse(TriggerSide.LEFT.includesRight())
        assertFalse(TriggerSide.RIGHT.includesLeft())
        assertTrue(TriggerSide.RIGHT.includesRight())
        assertTrue(TriggerSide.BOTH.includesLeft())
        assertTrue(TriggerSide.BOTH.includesRight())
        assertEquals(TriggerSide.RIGHT, TriggerSide.fromKey("unknown"))

        assertTrue(GlassStyle.AUTO.resolveDark(systemNightMode = true))
        assertFalse(GlassStyle.AUTO.resolveDark(systemNightMode = false))
        assertTrue(GlassStyle.DARK.resolveDark(systemNightMode = false))
        assertFalse(GlassStyle.LIGHT.resolveDark(systemNightMode = true))
        assertEquals(GlassStyle.AUTO, GlassStyle.fromKey(null))
    }
}
