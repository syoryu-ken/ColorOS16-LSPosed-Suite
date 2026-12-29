package io.github.liquidnav.model

import kotlin.math.cos
import kotlin.math.sin

data class PixelShift(
    val dxPx: Float,
    val dyPx: Float
) {
    companion object {
        val ZERO = PixelShift(0f, 0f)
    }
}

/**
 * Periodic AMOLED burn-in protection shift calculator.
 *
 * Updates once every 3 minutes ([SHIFT_INTERVAL_MS]) along a smooth dual-axis sinusoidal
 * trajectory bounded strictly to ±[MAX_SHIFT_X_PX] horizontally and ±[MAX_SHIFT_Y_PX] vertically.
 * Keeping the offset step-wise per 3-minute bucket avoids continuous redraws while protecting
 * OLED subpixels over long screen-on sessions.
 */
object OledBurnInCalculator {

    const val SHIFT_INTERVAL_MS = 3L * 60L * 1000L // 180,000 ms (3 minutes)
    const val MAX_SHIFT_X_PX = 2.0f
    const val MAX_SHIFT_Y_PX = 1.5f

    private const val OMEGA_X = (2.0 * Math.PI) / 13.0 // 39-min cycle on X (13 distinct samples)
    private const val OMEGA_Y = (2.0 * Math.PI) / 11.0 // 33-min coprime cycle on Y
    private const val PHASE_OFFSET_Y = 0.37

    fun computeShift(nowMs: Long, enabled: Boolean): PixelShift {
        if (!enabled) return PixelShift.ZERO
        val safeNow = nowMs.coerceAtLeast(0L)
        val stepIndex = safeNow / SHIFT_INTERVAL_MS
        val dx = (sin(stepIndex * OMEGA_X) * MAX_SHIFT_X_PX).toFloat()
            .coerceIn(-MAX_SHIFT_X_PX, MAX_SHIFT_X_PX)
        val dy = (cos(stepIndex * OMEGA_Y + PHASE_OFFSET_Y) * MAX_SHIFT_Y_PX).toFloat()
            .coerceIn(-MAX_SHIFT_Y_PX, MAX_SHIFT_Y_PX)
        return PixelShift(dx, dy)
    }
}
