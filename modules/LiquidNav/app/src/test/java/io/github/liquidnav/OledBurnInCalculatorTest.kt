package io.github.liquidnav

import io.github.liquidnav.model.OledBurnInCalculator
import io.github.liquidnav.model.PixelShift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OledBurnInCalculatorTest {

    @Test
    fun disabledProtectionReturnsZeroShift() {
        val shift = OledBurnInCalculator.computeShift(nowMs = 1_750_000_000_000L, enabled = true)
        val disabled = OledBurnInCalculator.computeShift(nowMs = 1_750_000_000_000L, enabled = false)
        assertEquals(PixelShift.ZERO, disabled)
        assertTrue(abs(shift.dxPx) <= OledBurnInCalculator.MAX_SHIFT_X_PX)
    }

    @Test
    fun shiftRemainsStrictlyWithinOneToTwoPixelBoundsOver25Hours() {
        val interval = OledBurnInCalculator.SHIFT_INTERVAL_MS
        var minDx = Float.MAX_VALUE
        var maxDx = -Float.MAX_VALUE
        var minDy = Float.MAX_VALUE
        var maxDy = -Float.MAX_VALUE
        val distinctPositions = HashSet<String>()

        for (step in 0 until 500) {
            val nowMs = step * interval + 42_000L
            val shift = OledBurnInCalculator.computeShift(nowMs, enabled = true)
            assertTrue(
                "dx=${shift.dxPx} exceeded ±${OledBurnInCalculator.MAX_SHIFT_X_PX}",
                abs(shift.dxPx) <= OledBurnInCalculator.MAX_SHIFT_X_PX + 0.0001f
            )
            assertTrue(
                "dy=${shift.dyPx} exceeded ±${OledBurnInCalculator.MAX_SHIFT_Y_PX}",
                abs(shift.dyPx) <= OledBurnInCalculator.MAX_SHIFT_Y_PX + 0.0001f
            )
            if (shift.dxPx < minDx) minDx = shift.dxPx
            if (shift.dxPx > maxDx) maxDx = shift.dxPx
            if (shift.dyPx < minDy) minDy = shift.dyPx
            if (shift.dyPx > maxDy) maxDy = shift.dyPx
            distinctPositions.add("%.2f,%.2f".format(shift.dxPx, shift.dyPx))
        }

        // Verify pixels actually traverse both negative and positive displacements
        assertTrue("Expected negative dx traversal (minDx=$minDx)", minDx < -1.5f)
        assertTrue("Expected positive dx traversal (maxDx=$maxDx)", maxDx > 1.5f)
        assertTrue("Expected negative dy traversal (minDy=$minDy)", minDy < -1.0f)
        assertTrue("Expected positive dy traversal (maxDy=$maxDy)", maxDy > 1.0f)
        assertTrue("Expected many distinct burn-in positions, got ${distinctPositions.size}", distinctPositions.size >= 30)
    }

    @Test
    fun shiftIsStableWithinSameThreeMinuteWindow() {
        val base = 10L * OledBurnInCalculator.SHIFT_INTERVAL_MS
        val start = OledBurnInCalculator.computeShift(base + 1L, enabled = true)
        val middle = OledBurnInCalculator.computeShift(base + 90_000L, enabled = true)
        val end = OledBurnInCalculator.computeShift(base + OledBurnInCalculator.SHIFT_INTERVAL_MS - 1L, enabled = true)
        val next = OledBurnInCalculator.computeShift(base + OledBurnInCalculator.SHIFT_INTERVAL_MS, enabled = true)

        assertEquals(start, middle)
        assertEquals(start, end)
        assertTrue("Shift must change on the next 3-minute tick", start != next)
    }

    @Test
    fun negativeTimestampHandledSafely() {
        val shift = OledBurnInCalculator.computeShift(-5000L, enabled = true)
        assertTrue(abs(shift.dxPx) <= OledBurnInCalculator.MAX_SHIFT_X_PX)
        assertTrue(abs(shift.dyPx) <= OledBurnInCalculator.MAX_SHIFT_Y_PX)
    }
}
