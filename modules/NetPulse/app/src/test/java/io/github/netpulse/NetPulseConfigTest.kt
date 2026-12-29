package io.github.netpulse

import io.github.netpulse.model.BarPosition
import io.github.netpulse.model.DisplayMode
import io.github.netpulse.model.NetPulseConfig
import io.github.netpulse.model.PreviewSpeedMapper
import io.github.netpulse.model.SpeedFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetPulseConfigTest {

    @Test
    fun sanitized_clampsInvalidValues() {
        val raw = NetPulseConfig(
            refreshIntervalMs = 250,
            hideThresholdBps = 999_999L,
            fontSizeSp = 42.0f,
            horizontalMarginDp = -8
        )
        val clean = raw.sanitized()
        assertEquals(NetPulseConfig.REFRESH_FAST_MS, clean.refreshIntervalMs)
        assertEquals(NetPulseConfig.THRESHOLD_10KB, clean.hideThresholdBps)
        assertEquals(NetPulseConfig.MAX_FONT_SIZE_SP, clean.fontSizeSp, 0.001f)
        assertEquals(NetPulseConfig.MIN_MARGIN_DP, clean.horizontalMarginDp)

        val rawEco = NetPulseConfig(
            refreshIntervalMs = 5000,
            hideThresholdBps = 2048L,
            fontSizeSp = 2.0f,
            horizontalMarginDp = 99
        ).sanitized()
        assertEquals(NetPulseConfig.REFRESH_ECO_MS, rawEco.refreshIntervalMs)
        assertEquals(NetPulseConfig.THRESHOLD_1KB, rawEco.hideThresholdBps)
        assertEquals(NetPulseConfig.MIN_FONT_SIZE_SP, rawEco.fontSizeSp, 0.001f)
        assertEquals(NetPulseConfig.MAX_MARGIN_DP, rawEco.horizontalMarginDp)
    }

    @Test
    fun enumKeyLookups_fallbackGracefully() {
        assertEquals(DisplayMode.DUAL, DisplayMode.fromKey("dual"))
        assertEquals(DisplayMode.SINGLE, DisplayMode.fromKey("single"))
        assertEquals(DisplayMode.DUAL, DisplayMode.fromKey("unknown"))
        assertEquals(DisplayMode.DUAL, DisplayMode.fromKey(null))

        assertEquals(BarPosition.LEFT, BarPosition.fromKey("left"))
        assertEquals(BarPosition.CENTER_RIGHT, BarPosition.fromKey("center_right"))
        assertEquals(BarPosition.RIGHT, BarPosition.fromKey("right"))
        assertEquals(BarPosition.RIGHT, BarPosition.fromKey("invalid"))
    }

    @Test
    fun previewSpeedMapper_endpointsMonotonicityAndPairedUpload() {
        assertEquals(0L, PreviewSpeedMapper.sliderToDownloadBps(0))
        assertEquals(PreviewSpeedMapper.MAX_DOWNLOAD_BPS, PreviewSpeedMapper.sliderToDownloadBps(PreviewSpeedMapper.SLIDER_MAX))
        assertEquals(0, PreviewSpeedMapper.downloadBpsToSlider(0L))
        assertEquals(PreviewSpeedMapper.SLIDER_MAX, PreviewSpeedMapper.downloadBpsToSlider(PreviewSpeedMapper.MAX_DOWNLOAD_BPS))

        var prev = -1L
        for (p in 0..PreviewSpeedMapper.SLIDER_MAX step 25) {
            val bps = PreviewSpeedMapper.sliderToDownloadBps(p)
            assertTrue("Expected monotonic speed at progress=$p ($bps >= $prev)", bps >= prev)
            prev = bps
        }

        // Round-trip sanity around 2 MB/s
        val twoMb = 2L * SpeedFormatter.ONE_MB
        val sliderPos = PreviewSpeedMapper.downloadBpsToSlider(twoMb)
        val reconstructed = PreviewSpeedMapper.sliderToDownloadBps(sliderPos)
        assertTrue(
            "Round-trip 2MB/s within 5%: got $reconstructed",
            kotlin.math.abs(reconstructed - twoMb) < twoMb * 0.05
        )

        assertEquals(0L, PreviewSpeedMapper.pairedUploadBps(0L))
        assertTrue(PreviewSpeedMapper.pairedUploadBps(10L * SpeedFormatter.ONE_MB) > SpeedFormatter.ONE_MB)
    }
}
