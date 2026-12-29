package io.github.netpulse

import io.github.netpulse.model.NetPulseConfig
import io.github.netpulse.model.PeakTier
import io.github.netpulse.model.SpeedFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedFormatterTest {

    @Test
    fun formatSpeed_bytesRangeAndNegativeClamp() {
        assertEquals("0 B/s", SpeedFormatter.formatSpeed(-500L))
        assertEquals("0 B/s", SpeedFormatter.formatSpeed(0L))
        assertEquals("1 B/s", SpeedFormatter.formatSpeed(1L))
        assertEquals("512 B/s", SpeedFormatter.formatSpeed(512L))
        assertEquals("1023 B/s", SpeedFormatter.formatSpeed(1023L))
    }

    @Test
    fun formatSpeed_kilobytesRangeAndSmoothPromotion() {
        assertEquals("1.0 K/s", SpeedFormatter.formatSpeed(SpeedFormatter.ONE_KB))
        assertEquals("1.5 K/s", SpeedFormatter.formatSpeed(1536L))
        assertEquals("99.9 K/s", SpeedFormatter.formatSpeed((99.9 * SpeedFormatter.ONE_KB).toLong()))
        assertEquals("100 K/s", SpeedFormatter.formatSpeed(100L * SpeedFormatter.ONE_KB))
        assertEquals("512 K/s", SpeedFormatter.formatSpeed(512L * SpeedFormatter.ONE_KB))
        // 1023.4 KB/s stays in K/s, while 1023.5 KB/s promotes to 1.00 M/s instead of emitting "1024 K/s"
        assertEquals("1023 K/s", SpeedFormatter.formatSpeed((1023.4 * SpeedFormatter.ONE_KB).toLong()))
        assertEquals("1.00 M/s", SpeedFormatter.formatSpeed((1023.6 * SpeedFormatter.ONE_KB).toLong()))
    }

    @Test
    fun formatSpeed_megabytesAndGigabytesRange() {
        assertEquals("1.00 M/s", SpeedFormatter.formatSpeed(SpeedFormatter.ONE_MB))
        assertEquals("2.40 M/s", SpeedFormatter.formatSpeed((2.4 * SpeedFormatter.ONE_MB).toLong()))
        assertEquals("10.0 M/s", SpeedFormatter.formatSpeed(10L * SpeedFormatter.ONE_MB))
        assertEquals("85.0 M/s", SpeedFormatter.formatSpeed(85L * SpeedFormatter.ONE_MB))
        assertEquals("128 M/s", SpeedFormatter.formatSpeed(128L * SpeedFormatter.ONE_MB))
        // Smooth promotion from MB/s to GB/s
        assertEquals("1.00 G/s", SpeedFormatter.formatSpeed((1023.6 * SpeedFormatter.ONE_MB).toLong()))
        assertEquals("1.00 G/s", SpeedFormatter.formatSpeed(SpeedFormatter.ONE_GB))
        assertEquals("12.5 G/s", SpeedFormatter.formatSpeed((12.5 * SpeedFormatter.ONE_GB).toLong()))
        assertEquals("120 G/s", SpeedFormatter.formatSpeed(120L * SpeedFormatter.ONE_GB))
    }

    @Test
    fun safeTotalBps_guardsNegativeAndLongOverflow() {
        assertEquals(0L, SpeedFormatter.safeTotalBps(-100L, -200L))
        assertEquals(500L, SpeedFormatter.safeTotalBps(-100L, 500L))
        assertEquals(1500L, SpeedFormatter.safeTotalBps(1000L, 500L))
        assertEquals(Long.MAX_VALUE, SpeedFormatter.safeTotalBps(Long.MAX_VALUE - 10L, 100L))
        assertEquals(Long.MAX_VALUE, SpeedFormatter.safeTotalBps(Long.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test
    fun shouldHide_respectsThresholdsAndOverflow() {
        // Always show (threshold <= 0)
        assertFalse(SpeedFormatter.shouldHide(0L, 0L, NetPulseConfig.THRESHOLD_ALWAYS_SHOW))
        assertFalse(SpeedFormatter.shouldHide(0L, 0L, -1024L))

        // < 1 KB/s threshold
        assertTrue(SpeedFormatter.shouldHide(0L, 0L, NetPulseConfig.THRESHOLD_1KB))
        assertTrue(SpeedFormatter.shouldHide(500L, 523L, NetPulseConfig.THRESHOLD_1KB))
        assertFalse(SpeedFormatter.shouldHide(512L, 512L, NetPulseConfig.THRESHOLD_1KB))
        assertFalse(SpeedFormatter.shouldHide(1024L, 0L, NetPulseConfig.THRESHOLD_1KB))

        // < 10 KB/s threshold
        assertTrue(SpeedFormatter.shouldHide(5000L, 5000L, NetPulseConfig.THRESHOLD_10KB))
        assertFalse(SpeedFormatter.shouldHide(6000L, 5000L, NetPulseConfig.THRESHOLD_10KB))

        // Overflowing total must never falsely trigger hide
        assertFalse(SpeedFormatter.shouldHide(Long.MAX_VALUE, Long.MAX_VALUE, NetPulseConfig.THRESHOLD_10KB))
    }

    @Test
    fun evaluatePeakTier_andResolveColorAdaptation() {
        // Strict > 1 MB/s and > 10 MB/s boundaries
        assertEquals(PeakTier.NORMAL, SpeedFormatter.evaluatePeakTier(0L, true))
        assertEquals(PeakTier.NORMAL, SpeedFormatter.evaluatePeakTier(SpeedFormatter.PEAK_FAST_THRESHOLD_BPS, true))
        assertEquals(PeakTier.FAST, SpeedFormatter.evaluatePeakTier(SpeedFormatter.PEAK_FAST_THRESHOLD_BPS + 1L, true))
        assertEquals(PeakTier.FAST, SpeedFormatter.evaluatePeakTier(SpeedFormatter.PEAK_ULTRA_THRESHOLD_BPS, true))
        assertEquals(PeakTier.ULTRA, SpeedFormatter.evaluatePeakTier(SpeedFormatter.PEAK_ULTRA_THRESHOLD_BPS + 1L, true))
        assertEquals(PeakTier.ULTRA, SpeedFormatter.evaluatePeakTier(85L * SpeedFormatter.ONE_MB, true))

        // Disabled peak highlighting always yields NORMAL
        assertEquals(PeakTier.NORMAL, SpeedFormatter.evaluatePeakTier(85L * SpeedFormatter.ONE_MB, false))

        // Dark status bar (light icon tint) vs Light status bar (dark icon tint)
        val whiteTint = 0xFFFFFFFF.toInt()
        val darkTint = 0xFF111827.toInt()
        assertTrue(SpeedFormatter.isLightIconTint(whiteTint))
        assertFalse(SpeedFormatter.isLightIconTint(darkTint))

        assertEquals(whiteTint, SpeedFormatter.resolveColor(PeakTier.NORMAL, whiteTint))
        assertEquals(SpeedFormatter.COLOR_FAST_LIGHT_ON_DARK, SpeedFormatter.resolveColor(PeakTier.FAST, whiteTint))
        assertEquals(SpeedFormatter.COLOR_ULTRA_LIGHT_ON_DARK, SpeedFormatter.resolveColor(PeakTier.ULTRA, whiteTint))

        assertEquals(darkTint, SpeedFormatter.resolveColor(PeakTier.NORMAL, darkTint))
        assertEquals(SpeedFormatter.COLOR_FAST_DARK_ON_LIGHT, SpeedFormatter.resolveColor(PeakTier.FAST, darkTint))
        assertEquals(SpeedFormatter.COLOR_ULTRA_DARK_ON_LIGHT, SpeedFormatter.resolveColor(PeakTier.ULTRA, darkTint))
    }

    @Test
    fun formatDualAndSingleLines_respectsSwapAndArrows() {
        val (topDefault, bottomDefault) = SpeedFormatter.formatDualLines(
            rxBps = 2L * SpeedFormatter.ONE_MB,
            txBps = 512L * SpeedFormatter.ONE_KB,
            showArrows = true,
            swapLines = false
        )
        assertEquals("▲ 512 K/s", topDefault)
        assertEquals("▼ 2.00 M/s", bottomDefault)

        val (topSwapped, bottomSwapped) = SpeedFormatter.formatDualLines(
            rxBps = 2L * SpeedFormatter.ONE_MB,
            txBps = 512L * SpeedFormatter.ONE_KB,
            showArrows = false,
            swapLines = true
        )
        assertEquals("2.00 M/s", topSwapped)
        assertEquals("512 K/s", bottomSwapped)

        assertEquals("2.50 M/s", SpeedFormatter.formatSingleLine(2L * SpeedFormatter.ONE_MB, 512L * SpeedFormatter.ONE_KB))
    }
}
