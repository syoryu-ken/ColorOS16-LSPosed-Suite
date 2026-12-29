package io.github.lockzen

import io.github.lockzen.model.BadgeStyle
import io.github.lockzen.model.CardStyle
import io.github.lockzen.model.ClampRules
import io.github.lockzen.model.ClockGradientPreset
import io.github.lockzen.model.LockZenConfig
import io.github.lockzen.model.QuoteCategory
import io.github.lockzen.model.RotationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZenModelsTest {

    @Test
    fun enumKeysRoundTripAndFallbackSafely() {
        for (cat in QuoteCategory.entries) {
            assertEquals(cat, QuoteCategory.fromKey(cat.key))
        }
        assertEquals(QuoteCategory.POETRY, QuoteCategory.fromKey("unknown"))
        assertEquals(QuoteCategory.POETRY, QuoteCategory.fromKey(null))

        for (pol in RotationPolicy.entries) {
            assertEquals(pol, RotationPolicy.fromKey(pol.key))
        }
        assertEquals(RotationPolicy.SCREEN_ON, RotationPolicy.fromKey("invalid"))

        for (style in CardStyle.entries) {
            assertEquals(style, CardStyle.fromKey(style.key))
        }
        assertEquals(CardStyle.FROSTED_PILL, CardStyle.fromKey(null))

        for (badge in BadgeStyle.entries) {
            assertEquals(badge, BadgeStyle.fromKey(badge.key))
        }
        assertEquals(BadgeStyle.DIVIDER, BadgeStyle.fromKey("bogus"))

        for (preset in ClockGradientPreset.entries) {
            assertEquals(preset, ClockGradientPreset.fromKey(preset.key))
        }
        assertEquals(ClockGradientPreset.MORNING_GOLD, ClockGradientPreset.fromKey(""))
    }

    @Test
    fun gradientPalettesHaveValidOpaqueStopsAndDistinctColors() {
        assertEquals(5, ClockGradientPreset.entries.size)
        for (preset in ClockGradientPreset.entries) {
            val colors = preset.colorsArray()
            assertEquals(3, colors.size)
            for (c in colors) {
                val alpha = (c ushr 24) and 0xFF
                assertEquals("Preset ${preset.key} gradient stop should be fully opaque", 0xFF, alpha)
            }
            val shadowAlpha = (preset.shadowColor ushr 24) and 0xFF
            assertTrue("Preset ${preset.key} should have visible shadow alpha", shadowAlpha > 0)
            assertNotEquals(
                "Preset ${preset.key} start and end colors should differ",
                preset.startColor,
                preset.endColor
            )
        }
        assertTrue(ClockGradientPreset.PURE_WHITE_SHADOW.isPureWhiteShadow)
        assertFalse(ClockGradientPreset.MORNING_GOLD.isPureWhiteShadow)
        assertFalse(ClockGradientPreset.GLACIER_BLUE.isPureWhiteShadow)
        assertFalse(ClockGradientPreset.AURORA_VIOLET.isPureWhiteShadow)
        assertFalse(ClockGradientPreset.JADE_GREEN.isPureWhiteShadow)
    }

    @Test
    fun clampRulesEnforceBoundsAndHandleNaN() {
        assertEquals(11f, ClampRules.clampFontSizeSp(4f), 0.001f)
        assertEquals(20f, ClampRules.clampFontSizeSp(99f), 0.001f)
        assertEquals(15.5f, ClampRules.clampFontSizeSp(15.5f), 0.001f)
        assertEquals(ClampRules.DEFAULT_FONT_SIZE_SP, ClampRules.clampFontSizeSp(Float.NaN), 0.001f)

        assertEquals(0.0f, ClampRules.clampLetterSpacing(-0.5f), 0.001f)
        assertEquals(0.30f, ClampRules.clampLetterSpacing(1.2f), 0.001f)
        assertEquals(ClampRules.DEFAULT_LETTER_SPACING, ClampRules.clampLetterSpacing(Float.NaN), 0.001f)

        assertEquals(30, ClampRules.clampQuoteOpacity(0))
        assertEquals(100, ClampRules.clampQuoteOpacity(200))

        assertEquals(-180, ClampRules.clampYOffsetDp(-999))
        assertEquals(180, ClampRules.clampYOffsetDp(999))
        assertEquals(-45, ClampRules.clampYOffsetDp(-45))

        assertEquals(80, ClampRules.clampClockScalePercent(10))
        assertEquals(125, ClampRules.clampClockScalePercent(300))

        assertEquals(40, ClampRules.clampClockOpacity(-10))
        assertEquals(100, ClampRules.clampClockOpacity(150))

        assertEquals(0, ClampRules.clampShortcutOpacity(-20))
        assertEquals(100, ClampRules.clampShortcutOpacity(150))
    }

    @Test
    fun sanitizedConfigClampsOutOfRangeValues() {
        val extreme = LockZenConfig(
            quoteFontSizeSp = 100f,
            quoteLetterSpacing = -3f,
            quoteOpacity = 5,
            quoteYOffsetDp = 500,
            clockScalePercent = 50,
            clockOpacity = 10,
            shortcutOpacity = -50
        ).sanitized()

        assertEquals(20f, extreme.quoteFontSizeSp, 0.001f)
        assertEquals(0f, extreme.quoteLetterSpacing, 0.001f)
        assertEquals(30, extreme.quoteOpacity)
        assertEquals(180, extreme.quoteYOffsetDp)
        assertEquals(80, extreme.clockScalePercent)
        assertEquals(40, extreme.clockOpacity)
        assertEquals(0, extreme.shortcutOpacity)
    }
}
