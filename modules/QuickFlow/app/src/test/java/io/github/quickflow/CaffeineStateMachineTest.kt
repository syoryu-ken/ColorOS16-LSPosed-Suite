package io.github.quickflow

import io.github.quickflow.model.CaffeineMode
import io.github.quickflow.model.CaffeineStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaffeineStateMachineTest {

    @Test
    fun fullCycle_matchesSpecOrder() {
        var mode = CaffeineMode.OFF
        mode = CaffeineStateMachine.next(mode)
        assertEquals(CaffeineMode.MIN_5, mode)

        mode = CaffeineStateMachine.next(mode)
        assertEquals(CaffeineMode.MIN_15, mode)

        mode = CaffeineStateMachine.next(mode)
        assertEquals(CaffeineMode.MIN_30, mode)

        mode = CaffeineStateMachine.next(mode)
        assertEquals(CaffeineMode.INFINITE, mode)

        mode = CaffeineStateMachine.next(mode)
        assertEquals(CaffeineMode.OFF, mode)
    }

    @Test
    fun timedMode_tracksRemainingAndExpirationAccurately() {
        val start = 10_000L
        val mode = CaffeineMode.MIN_5 // 300_000ms

        val remMid = CaffeineStateMachine.remainingMillis(mode, start, start + 120_000L)
        assertEquals(180_000L, remMid)
        assertFalse(CaffeineStateMachine.isExpired(mode, start, start + 120_000L))
        assertEquals("3:00", CaffeineStateMachine.formatRemaining(mode, remMid))

        val remEnd = CaffeineStateMachine.remainingMillis(mode, start, start + 300_000L)
        assertEquals(0L, remEnd)
        assertTrue(CaffeineStateMachine.isExpired(mode, start, start + 300_000L))
    }

    @Test
    fun infiniteMode_neverExpiresOnTime() {
        val start = 1_000L
        val later = start + 10_000_000L
        assertEquals(-1L, CaffeineStateMachine.remainingMillis(CaffeineMode.INFINITE, start, later))
        assertFalse(CaffeineStateMachine.isExpired(CaffeineMode.INFINITE, start, later))
        assertEquals("永久常亮", CaffeineStateMachine.formatRemaining(CaffeineMode.INFINITE, -1L))
    }
}
