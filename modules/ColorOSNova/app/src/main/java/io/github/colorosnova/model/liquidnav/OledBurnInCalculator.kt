package io.github.colorosnova.model.liquidnav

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

object OledBurnInCalculator {

    const val SHIFT_INTERVAL_MS = 3L * 60L * 1000L
    const val MAX_SHIFT_X_PX = 6.0f
    const val MAX_SHIFT_Y_PX = 3.0f

    private const val OMEGA_X = (2.0 * Math.PI) / 13.0
    private const val OMEGA_Y = (2.0 * Math.PI) / 11.0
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

    /** Allocation-free variant for Canvas.draw() hot path. Writes [dxPx, dyPx] into [outXy]. */
    fun computeShiftInto(nowMs: Long, enabled: Boolean, outXy: FloatArray) {
        if (!enabled) {
            outXy[0] = 0f
            outXy[1] = 0f
            return
        }
        val safeNow = nowMs.coerceAtLeast(0L)
        val stepIndex = safeNow / SHIFT_INTERVAL_MS
        outXy[0] = (sin(stepIndex * OMEGA_X) * MAX_SHIFT_X_PX).toFloat()
            .coerceIn(-MAX_SHIFT_X_PX, MAX_SHIFT_X_PX)
        outXy[1] = (cos(stepIndex * OMEGA_Y + PHASE_OFFSET_Y) * MAX_SHIFT_Y_PX).toFloat()
            .coerceIn(-MAX_SHIFT_Y_PX, MAX_SHIFT_Y_PX)
    }
}
