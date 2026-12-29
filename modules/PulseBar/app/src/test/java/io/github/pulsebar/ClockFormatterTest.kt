package io.github.pulsebar

import io.github.pulsebar.model.ClockFormatter
import io.github.pulsebar.model.PulseBarConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ClockFormatterTest {

    @Test
    fun formats24HourWithSecondsAndWithoutSeconds() {
        val withSec = PulseBarConfig(clockShowSeconds = true)
        assertEquals(
            "09:20:45",
            ClockFormatter.formatParts(12, 27, Calendar.SUNDAY, 9, 20, 45, withSec, is24Hour = true)
        )
        assertEquals(
            "00:00:00",
            ClockFormatter.formatParts(1, 1, Calendar.THURSDAY, 0, 0, 0, withSec, is24Hour = true)
        )

        val noSec = PulseBarConfig(clockShowSeconds = false)
        assertEquals(
            "23:59",
            ClockFormatter.formatParts(12, 31, Calendar.WEDNESDAY, 23, 59, 58, noSec, is24Hour = true)
        )
    }

    @Test
    fun formats12HourEdgeCases() {
        val cfg = PulseBarConfig(clockShowSeconds = true)
        assertEquals(
            "12:05:09",
            ClockFormatter.formatParts(12, 27, Calendar.SUNDAY, 0, 5, 9, cfg, is24Hour = false)
        )
        assertEquals(
            "12:30:00",
            ClockFormatter.formatParts(12, 27, Calendar.SUNDAY, 12, 30, 0, cfg, is24Hour = false)
        )
        assertEquals(
            "1:05:00",
            ClockFormatter.formatParts(12, 27, Calendar.SUNDAY, 13, 5, 0, cfg, is24Hour = false)
        )
    }

    @Test
    fun formatsChineseWeekdaysAllSevenDays() {
        val expected = listOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
        val days = listOf(
            Calendar.SUNDAY,
            Calendar.MONDAY,
            Calendar.TUESDAY,
            Calendar.WEDNESDAY,
            Calendar.THURSDAY,
            Calendar.FRIDAY,
            Calendar.SATURDAY
        )
        for (i in days.indices) {
            assertEquals(expected[i], ClockFormatter.chineseWeekday(days[i]))
        }
        assertEquals("", ClockFormatter.chineseWeekday(99))
    }

    @Test
    fun combinesPrefixDateWeekdayAndSecondsCleanly() {
        val cfg = PulseBarConfig(
            clockPrefix = " ⚡ ",
            clockShowDate = true,
            clockShowWeekday = true,
            clockShowSeconds = true
        )
        assertEquals(
            "⚡ 12/27 周日 09:20:45",
            ClockFormatter.formatParts(12, 27, Calendar.SUNDAY, 9, 20, 45, cfg, is24Hour = true)
        )
    }

    @Test
    fun sanitizesBlankAndOverlongPrefixes() {
        val blankCfg = PulseBarConfig(clockPrefix = "   \n\r  ", clockShowSeconds = false)
        assertEquals(
            "08:05",
            ClockFormatter.formatParts(5, 1, Calendar.FRIDAY, 8, 5, 3, blankCfg, is24Hour = true)
        )

        val longCfg = PulseBarConfig(clockPrefix = "1234567890ABCDEF", clockShowSeconds = false)
        assertEquals(
            "1234567890AB 08:05",
            ClockFormatter.formatParts(5, 1, Calendar.FRIDAY, 8, 5, 3, longCfg, is24Hour = true)
        )
    }

    @Test
    fun computesNextSecondDelayAndTickerEligibility() {
        assertEquals(1000L, ClockFormatter.millisUntilNextSecond(5000L))
        assertEquals(250L, ClockFormatter.millisUntilNextSecond(5750L))
        assertEquals(50L, ClockFormatter.millisUntilNextSecond(5995L))

        val activeCfg = PulseBarConfig(moduleEnabled = true, clockEnabled = true, clockShowSeconds = true)
        assertTrue(ClockFormatter.shouldTickSeconds(activeCfg, hasAttachedClock = true, isScreenInteractive = true))
        assertFalse(ClockFormatter.shouldTickSeconds(activeCfg, hasAttachedClock = false, isScreenInteractive = true))
        assertFalse(ClockFormatter.shouldTickSeconds(activeCfg, hasAttachedClock = true, isScreenInteractive = false))
        assertFalse(
            ClockFormatter.shouldTickSeconds(
                activeCfg.copy(clockShowSeconds = false),
                hasAttachedClock = true,
                isScreenInteractive = true
            )
        )
        assertFalse(
            ClockFormatter.shouldTickSeconds(
                activeCfg.copy(moduleEnabled = false),
                hasAttachedClock = true,
                isScreenInteractive = true
            )
        )
    }

    @Test
    fun scalesFontSizeWithinBoundsAndRestoresWhenDisabled() {
        assertEquals(48f, ClockFormatter.scaledTextSizePx(40f, PulseBarConfig(clockFontScalePercent = 120)), 0.01f)
        assertEquals(32f, ClockFormatter.scaledTextSizePx(40f, PulseBarConfig(clockFontScalePercent = 50)), 0.01f)
        assertEquals(52f, ClockFormatter.scaledTextSizePx(40f, PulseBarConfig(clockFontScalePercent = 200)), 0.01f)
        assertEquals(
            40f,
            ClockFormatter.scaledTextSizePx(40f, PulseBarConfig(clockEnabled = false, clockFontScalePercent = 130)),
            0.01f
        )
    }
}
