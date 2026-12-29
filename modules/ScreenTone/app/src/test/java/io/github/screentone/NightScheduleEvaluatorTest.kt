package io.github.screentone

import io.github.screentone.model.NightScheduleEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NightScheduleEvaluatorTest {

    @Test
    fun midnightCrossingWindowEvaluatesAllBoundariesAccurately() {
        val start = NightScheduleEvaluator.toMinuteOfDay(22, 30) // 1350
        val end = NightScheduleEvaluator.toMinuteOfDay(6, 30)    // 390

        // Just before start -> outside
        assertFalse(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(22, 29))
        )
        // Exact start -> inside
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(22, 30))
        )
        // Late evening before midnight -> inside
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(23, 59))
        )
        // Exact midnight -> inside
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(0, 0))
        )
        // Deep night -> inside
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(3, 15))
        )
        // Just before end -> inside
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(6, 29))
        )
        // Exact end -> outside (half-open interval)
        assertFalse(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(6, 30))
        )
        // Midday -> outside
        assertFalse(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(14, 0))
        )
    }

    @Test
    fun sameDayWindowEvaluatesBoundariesAccurately() {
        val start = NightScheduleEvaluator.toMinuteOfDay(9, 0)
        val end = NightScheduleEvaluator.toMinuteOfDay(17, 30)

        assertFalse(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(8, 59))
        )
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(9, 0))
        )
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(13, 45))
        )
        assertTrue(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(17, 29))
        )
        assertFalse(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(17, 30))
        )
        assertFalse(
            NightScheduleEvaluator.isInNightWindow(true, start, end, NightScheduleEvaluator.toMinuteOfDay(0, 0))
        )
    }

    @Test
    fun disabledOrZeroLengthWindowIsAlwaysInactive() {
        val start = NightScheduleEvaluator.toMinuteOfDay(22, 30)
        val end = NightScheduleEvaluator.toMinuteOfDay(6, 30)

        assertFalse(
            NightScheduleEvaluator.isInNightWindow(false, start, end, NightScheduleEvaluator.toMinuteOfDay(23, 0))
        )
        assertFalse(
            NightScheduleEvaluator.isInNightWindow(true, start, start, start)
        )
    }

    @Test
    fun normalizeAndFormatHandleNegativeAndOverflowMinutes() {
        assertEquals(23 * 60 + 30, NightScheduleEvaluator.normalizeMinute(-30))
        assertEquals(0, NightScheduleEvaluator.normalizeMinute(NightScheduleEvaluator.MINUTES_PER_DAY))
        assertEquals(65, NightScheduleEvaluator.normalizeMinute(NightScheduleEvaluator.MINUTES_PER_DAY + 65))
        assertEquals("23:30", NightScheduleEvaluator.formatMinute(-30))
        assertEquals("00:00", NightScheduleEvaluator.formatMinute(1440))
        assertEquals("06:05", NightScheduleEvaluator.formatMinute(6 * 60 + 5))
    }
}
