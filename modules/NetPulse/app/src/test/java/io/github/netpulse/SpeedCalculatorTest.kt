package io.github.netpulse

import io.github.netpulse.model.SpeedCalculator
import io.github.netpulse.model.SpeedSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedCalculatorTest {

    @Test
    fun firstReading_establishesBaselineAndReturnsZero() {
        val calc = SpeedCalculator()
        val first = calc.update(totalRxBytes = 900_000_000L, totalTxBytes = 120_000_000L, elapsedRealtimeMs = 10_000L)
        assertEquals(SpeedSample.ZERO, first)
    }

    @Test
    fun normalIntervals_computeAccurateBytesPerSecond() {
        val calc = SpeedCalculator()
        calc.update(10_000L, 5_000L, 1_000L)

        // 1 second later: +2048 rx, +1024 tx
        val sample1s = calc.update(12_048L, 6_024L, 2_000L)
        assertEquals(2048L, sample1s.rxBytesPerSec)
        assertEquals(1024L, sample1s.txBytesPerSec)
        assertEquals(3072L, sample1s.totalBytesPerSec)

        // 500 ms later: +500_000 rx -> 1_000_000 B/s, +100_000 tx -> 200_000 B/s
        val sample500ms = calc.update(512_048L, 106_024L, 2_500L)
        assertEquals(1_000_000L, sample500ms.rxBytesPerSec)
        assertEquals(200_000L, sample500ms.txBytesPerSec)

        // 2000 ms later: +4000 rx -> 2000 B/s, +2000 tx -> 1000 B/s
        val sample2s = calc.update(516_048L, 108_024L, 4_500L)
        assertEquals(2000L, sample2s.rxBytesPerSec)
        assertEquals(1000L, sample2s.txBytesPerSec)
    }

    @Test
    fun counterResetOrNegativeDelta_clampedSafelyToZero() {
        val calc = SpeedCalculator()
        calc.update(50_000L, 30_000L, 1_000L)

        // Counter drops (interface reset / wraparound)
        val dropped = calc.update(10_000L, 5_000L, 2_000L)
        assertEquals(0L, dropped.rxBytesPerSec)
        assertEquals(0L, dropped.txBytesPerSec)

        // Next tick resumes cleanly from new baseline
        val recovered = calc.update(15_000L, 7_000L, 3_000L)
        assertEquals(5_000L, recovered.rxBytesPerSec)
        assertEquals(2_000L, recovered.txBytesPerSec)
    }

    @Test
    fun unsupportedNegativeTrafficStats_resetsBaselineAndReturnsZero() {
        val calc = SpeedCalculator()
        calc.update(10_000L, 10_000L, 1_000L)

        val unsupported = calc.update(-1L, 12_000L, 2_000L)
        assertEquals(SpeedSample.ZERO, unsupported)

        // Next valid sample acts as fresh baseline
        val freshBase = calc.update(20_000L, 20_000L, 3_000L)
        assertEquals(SpeedSample.ZERO, freshBase)

        val next = calc.update(24_000L, 21_000L, 4_000L)
        assertEquals(4_000L, next.rxBytesPerSec)
        assertEquals(1_000L, next.txBytesPerSec)
    }

    @Test
    fun zeroOrBackwardsTimeDelta_doesNotDivideByZero() {
        val calc = SpeedCalculator()
        calc.update(10_000L, 10_000L, 5_000L)

        assertEquals(SpeedSample.ZERO, calc.update(12_000L, 12_000L, 5_000L))
        assertEquals(SpeedSample.ZERO, calc.update(14_000L, 14_000L, 4_000L))

        val normal = calc.update(16_000L, 15_000L, 5_000L)
        assertEquals(2_000L, normal.rxBytesPerSec)
        assertEquals(1_000L, normal.txBytesPerSec)
    }

    @Test
    fun hugeDeltaBurst_doesNotOverflowLongMultiplication() {
        val safeBoundary = Long.MAX_VALUE / 1000L
        assertEquals(safeBoundary, SpeedCalculator.computeBytesPerSecond(safeBoundary, 1_000L))

        val hugeDelta = safeBoundary + 5_000_000L
        val rate1s = SpeedCalculator.computeBytesPerSecond(hugeDelta, 1_000L)
        assertTrue("Expected non-negative overflow-safe rate, got $rate1s", rate1s > 0L)
        assertTrue(
            "Expected rate within IEEE-754 rounding tolerance of $hugeDelta, got $rate1s",
            kotlin.math.abs(rate1s - hugeDelta) <= 4L
        )

        val saturated = SpeedCalculator.computeBytesPerSecond(Long.MAX_VALUE, 1L)
        assertEquals(Long.MAX_VALUE, saturated)

        assertEquals(0L, SpeedCalculator.safeDelta(100L, 500L))
        assertEquals(0L, SpeedCalculator.safeDelta(-1L, 500L))
        assertEquals(400L, SpeedCalculator.safeDelta(500L, 100L))
    }

    @Test
    fun explicitReset_clearsBaseline() {
        val calc = SpeedCalculator()
        calc.update(1_000L, 1_000L, 1_000L)
        calc.reset()
        assertEquals(SpeedSample.ZERO, calc.update(9_000L, 9_000L, 2_000L))
    }
}
