package io.github.aodcraft.model

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Deterministic 5-minute OLED anti-burn-in pixel shift generator.
 *
 * Uses a 2D low-discrepancy plastic-constant (R2) quasirandom sequence per 5-minute time bucket
 * so the AOD widget visits the entire safe shift rectangle evenly over hours while strictly
 * remaining inside [-maxDxPx, +maxDxPx] x [-maxDyPx, +maxDyPx] and guaranteeing that consecutive
 * 5-minute buckets never remain pinned to identical subpixels.
 */
object OledBurnInShift {

    const val SHIFT_INTERVAL_MS: Long = 5L * 60L * 1000L
    const val DEFAULT_MAX_DX_PX: Int = 18
    const val DEFAULT_MAX_DY_PX: Int = 14

    // Plastic constant (unique real root of x^3 = x + 1) R2 low-discrepancy alpha constants
    private const val ALPHA_X = 0.7548776662466927
    private const val ALPHA_Y = 0.5698402909980532

    data class PixelOffset(
        val dxPx: Int,
        val dyPx: Int,
        val bucketIndex: Long
    )

    fun bucketForTimestamp(timestampMs: Long): Long {
        return Math.floorDiv(timestampMs, SHIFT_INTERVAL_MS)
    }

    fun computeOffset(
        timestampMs: Long,
        enabled: Boolean = true,
        maxDxPx: Int = DEFAULT_MAX_DX_PX,
        maxDyPx: Int = DEFAULT_MAX_DY_PX
    ): PixelOffset {
        val bucket = bucketForTimestamp(timestampMs)
        val safeMaxX = maxDxPx.coerceAtLeast(0)
        val safeMaxY = maxDyPx.coerceAtLeast(0)

        if (!enabled || (safeMaxX == 0 && safeMaxY == 0)) {
            return PixelOffset(0, 0, bucket)
        }

        val raw = rawOffsetForBucket(bucket, safeMaxX, safeMaxY)
        val prev = rawOffsetForBucket(bucket - 1L, safeMaxX, safeMaxY)

        if (raw.first != prev.first || raw.second != prev.second) {
            return PixelOffset(raw.first, raw.second, bucket)
        }

        // Deterministic anti-repeat nudge when rounding causes identical consecutive coordinates
        val nudgedX = if (safeMaxX > 0) {
            if (raw.first < safeMaxX) raw.first + 1 else raw.first - 1
        } else {
            0
        }
        val nudgedY = if (nudgedX == raw.first && safeMaxY > 0) {
            if (raw.second < safeMaxY) raw.second + 1 else raw.second - 1
        } else {
            raw.second
        }

        return PixelOffset(
            dxPx = nudgedX.coerceIn(-safeMaxX, safeMaxX),
            dyPx = nudgedY.coerceIn(-safeMaxY, safeMaxY),
            bucketIndex = bucket
        )
    }

    private fun rawOffsetForBucket(bucket: Long, maxDx: Int, maxDy: Int): Pair<Int, Int> {
        // Keep multiplier in a clean positive modular range to avoid double precision drift on huge timestamps
        val step = Math.floorMod(bucket, 100_000L).toDouble() + 1.0
        val ux = frac(0.5 + step * ALPHA_X)
        val uy = frac(0.5 + step * ALPHA_Y)

        val dx = if (maxDx == 0) 0 else ((ux * 2.0 - 1.0) * maxDx).roundToInt().coerceIn(-maxDx, maxDx)
        val dy = if (maxDy == 0) 0 else ((uy * 2.0 - 1.0) * maxDy).roundToInt().coerceIn(-maxDy, maxDy)
        return dx to dy
    }

    private fun frac(value: Double): Double {
        val f = value - floor(value)
        return if (f < 0.0) f + 1.0 else f
    }

    fun nextShiftRemainingMs(timestampMs: Long): Long {
        val elapsedInBucket = Math.floorMod(timestampMs, SHIFT_INTERVAL_MS)
        val remaining = SHIFT_INTERVAL_MS - elapsedInBucket
        return if (remaining <= 0L) SHIFT_INTERVAL_MS else remaining
    }

    fun formatOffsetLabel(offset: PixelOffset): String {
        val sx = if (offset.dxPx >= 0) "+${offset.dxPx}" else "${offset.dxPx}"
        val sy = if (offset.dyPx >= 0) "+${offset.dyPx}" else "${offset.dyPx}"
        return "($sx px, $sy px)"
    }
}
