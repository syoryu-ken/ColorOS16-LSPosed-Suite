package io.github.aodcraft

import io.github.aodcraft.model.OledBurnInShift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OledBurnInShiftTest {

    @Test
    fun offsetsAlwaysStayWithinDefaultAndCustomBounds() {
        val baseTs = 1_767_000_000_000L
        for (step in 0L until 500L) {
            val ts = baseTs + step * OledBurnInShift.SHIFT_INTERVAL_MS
            val offset = OledBurnInShift.computeOffset(ts, enabled = true)
            assertTrue(
                "dx=${offset.dxPx} out of bounds at step $step",
                offset.dxPx in -OledBurnInShift.DEFAULT_MAX_DX_PX..OledBurnInShift.DEFAULT_MAX_DX_PX
            )
            assertTrue(
                "dy=${offset.dyPx} out of bounds at step $step",
                offset.dyPx in -OledBurnInShift.DEFAULT_MAX_DY_PX..OledBurnInShift.DEFAULT_MAX_DY_PX
            )
        }

        // Custom narrow and asymmetric bounds
        for (step in 0L until 120L) {
            val ts = baseTs + step * OledBurnInShift.SHIFT_INTERVAL_MS
            val tiny = OledBurnInShift.computeOffset(ts, enabled = true, maxDxPx = 2, maxDyPx = 1)
            assertTrue(tiny.dxPx in -2..2)
            assertTrue(tiny.dyPx in -1..1)

            val xOnly = OledBurnInShift.computeOffset(ts, enabled = true, maxDxPx = 8, maxDyPx = 0)
            assertTrue(xOnly.dxPx in -8..8)
            assertEquals(0, xOnly.dyPx)

            val yOnly = OledBurnInShift.computeOffset(ts, enabled = true, maxDxPx = 0, maxDyPx = 6)
            assertEquals(0, yOnly.dxPx)
            assertTrue(yOnly.dyPx in -6..6)
        }
    }

    @Test
    fun disabledOrZeroOrNegativeBounds_returnZeroOffset() {
        val ts = 1_767_000_123_456L
        val expectedBucket = OledBurnInShift.bucketForTimestamp(ts)

        val disabled = OledBurnInShift.computeOffset(ts, enabled = false)
        assertEquals(0, disabled.dxPx)
        assertEquals(0, disabled.dyPx)
        assertEquals(expectedBucket, disabled.bucketIndex)

        val zeroBounds = OledBurnInShift.computeOffset(ts, enabled = true, maxDxPx = 0, maxDyPx = 0)
        assertEquals(0, zeroBounds.dxPx)
        assertEquals(0, zeroBounds.dyPx)

        val negativeBounds = OledBurnInShift.computeOffset(ts, enabled = true, maxDxPx = -10, maxDyPx = -5)
        assertEquals(0, negativeBounds.dxPx)
        assertEquals(0, negativeBounds.dyPx)
    }

    @Test
    fun timestampsWithinSameFiveMinuteBucket_areDeterministic() {
        val bucketStart = 10_000L * OledBurnInShift.SHIFT_INTERVAL_MS
        val first = OledBurnInShift.computeOffset(bucketStart)
        val middle = OledBurnInShift.computeOffset(bucketStart + 123_456L)
        val end = OledBurnInShift.computeOffset(bucketStart + OledBurnInShift.SHIFT_INTERVAL_MS - 1L)

        assertEquals(first, middle)
        assertEquals(first, end)
    }

    @Test
    fun consecutiveBuckets_neverRemainPinnedToIdenticalPixels() {
        val baseTs = 1_767_000_000_000L

        // Verify with default bounds
        var prev = OledBurnInShift.computeOffset(baseTs, enabled = true)
        for (step in 1L..300L) {
            val curr = OledBurnInShift.computeOffset(
                baseTs + step * OledBurnInShift.SHIFT_INTERVAL_MS,
                enabled = true
            )
            assertNotEquals(
                "Consecutive buckets $step had identical shift (${curr.dxPx}, ${curr.dyPx})",
                prev.dxPx to prev.dyPx,
                curr.dxPx to curr.dyPx
            )
            prev = curr
        }

        // Verify even under extreme 1x1 quantization where raw rounding could collide
        var prevTiny = OledBurnInShift.computeOffset(baseTs, enabled = true, maxDxPx = 1, maxDyPx = 1)
        for (step in 1L..100L) {
            val currTiny = OledBurnInShift.computeOffset(
                baseTs + step * OledBurnInShift.SHIFT_INTERVAL_MS,
                enabled = true,
                maxDxPx = 1,
                maxDyPx = 1
            )
            assertTrue(currTiny.dxPx in -1..1 && currTiny.dyPx in -1..1)
            assertNotEquals(prevTiny.dxPx to prevTiny.dyPx, currTiny.dxPx to currTiny.dyPx)
            prevTiny = currTiny
        }
    }

    @Test
    fun multiHourSweep_coversAllFourQuadrantsForEvenWearLeveling() {
        val baseTs = 1_767_000_000_000L
        var q1 = false
        var q2 = false
        var q3 = false
        var q4 = false

        for (step in 0L until 48L) {
            val o = OledBurnInShift.computeOffset(baseTs + step * OledBurnInShift.SHIFT_INTERVAL_MS)
            if (o.dxPx > 0 && o.dyPx > 0) q1 = true
            if (o.dxPx < 0 && o.dyPx > 0) q2 = true
            if (o.dxPx < 0 && o.dyPx < 0) q3 = true
            if (o.dxPx > 0 && o.dyPx < 0) q4 = true
        }

        assertTrue("Expected all four shift quadrants to be visited over 4 hours", q1 && q2 && q3 && q4)
    }

    @Test
    fun nextShiftRemainingMsAndLabelFormatting_behaveCorrectly() {
        val boundary = 500L * OledBurnInShift.SHIFT_INTERVAL_MS
        assertEquals(OledBurnInShift.SHIFT_INTERVAL_MS, OledBurnInShift.nextShiftRemainingMs(boundary))
        assertEquals(1L, OledBurnInShift.nextShiftRemainingMs(boundary + OledBurnInShift.SHIFT_INTERVAL_MS - 1L))
        assertEquals(
            OledBurnInShift.SHIFT_INTERVAL_MS - 60_000L,
            OledBurnInShift.nextShiftRemainingMs(boundary + 60_000L)
        )

        assertEquals("(+6 px, -4 px)", OledBurnInShift.formatOffsetLabel(OledBurnInShift.PixelOffset(6, -4, 1L)))
        assertEquals("(+0 px, +0 px)", OledBurnInShift.formatOffsetLabel(OledBurnInShift.PixelOffset(0, 0, 1L)))
    }
}
