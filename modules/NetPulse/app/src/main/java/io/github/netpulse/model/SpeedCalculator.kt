package io.github.netpulse.model

import kotlin.math.roundToLong

data class SpeedSample(
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long
) {
    val totalBytesPerSec: Long
        get() = SpeedFormatter.safeTotalBps(rxBytesPerSec, txBytesPerSec)

    companion object {
        val ZERO = SpeedSample(0L, 0L)
    }
}

/**
 * Computes instantaneous Rx/Tx throughput (bytes/sec) from cumulative kernel byte counters
 * (e.g. [android.net.TrafficStats.getTotalRxBytes] / [android.net.TrafficStats.getTotalTxBytes]).
 *
 * Defends against:
 * - Cold-start baseline (first reading returns ZERO instead of cumulative boot traffic)
 * - Unsupported (-1) or negative counter values
 * - Counter reset / wraparound / overflow (negative delta clamped safely to 0)
 * - Zero or backwards elapsed time deltas
 * - Long multiplication overflow on very large burst deltas
 */
class SpeedCalculator {

    private var hasBaseline: Boolean = false
    private var lastRxBytes: Long = 0L
    private var lastTxBytes: Long = 0L
    private var lastTimestampMs: Long = 0L

    fun reset() {
        hasBaseline = false
        lastRxBytes = 0L
        lastTxBytes = 0L
        lastTimestampMs = 0L
    }

    fun update(totalRxBytes: Long, totalTxBytes: Long, elapsedRealtimeMs: Long): SpeedSample {
        // Guard against TrafficStats.UNSUPPORTED (-1) or negative kernel readings
        if (totalRxBytes < 0L || totalTxBytes < 0L || elapsedRealtimeMs < 0L) {
            reset()
            return SpeedSample.ZERO
        }

        if (!hasBaseline) {
            hasBaseline = true
            lastRxBytes = totalRxBytes
            lastTxBytes = totalTxBytes
            lastTimestampMs = elapsedRealtimeMs
            return SpeedSample.ZERO
        }

        val dtMs = elapsedRealtimeMs - lastTimestampMs
        if (dtMs <= 0L) {
            // Clock stood still or stepped backwards: refresh baseline safely without dividing by zero
            lastRxBytes = totalRxBytes
            lastTxBytes = totalTxBytes
            lastTimestampMs = elapsedRealtimeMs
            return SpeedSample.ZERO
        }

        val deltaRx = safeDelta(totalRxBytes, lastRxBytes)
        val deltaTx = safeDelta(totalTxBytes, lastTxBytes)

        lastRxBytes = totalRxBytes
        lastTxBytes = totalTxBytes
        lastTimestampMs = elapsedRealtimeMs

        return SpeedSample(
            rxBytesPerSec = computeBytesPerSecond(deltaRx, dtMs),
            txBytesPerSec = computeBytesPerSecond(deltaTx, dtMs)
        )
    }

    companion object {
        /**
         * Clamps negative deltas (counter reset, interface flap, or unsigned counter wrap) to 0.
         */
        fun safeDelta(current: Long, previous: Long): Long {
            if (current < 0L || previous < 0L) return 0L
            return if (current >= previous) current - previous else 0L
        }

        /**
         * Overflow-safe calculation of (deltaBytes * 1000 / dtMs).
         */
        fun computeBytesPerSecond(deltaBytes: Long, dtMs: Long): Long {
            if (deltaBytes <= 0L || dtMs <= 0L) return 0L
            // Use exact Long math when safe from overflow, fall back to Double for astronomical deltas
            val safeLimit = Long.MAX_VALUE / 1000L
            return if (deltaBytes <= safeLimit) {
                (deltaBytes * 1000L) / dtMs
            } else {
                val bps = (deltaBytes.toDouble() * 1000.0) / dtMs.toDouble()
                if (!bps.isFinite() || bps >= Long.MAX_VALUE.toDouble()) {
                    Long.MAX_VALUE
                } else {
                    bps.roundToLong().coerceAtLeast(0L)
                }
            }
        }
    }
}
