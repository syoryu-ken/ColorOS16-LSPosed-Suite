package io.github.volumepro.model

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure math & clamping helpers for fine-step media volume scaling, percentage conversion,
 * smooth ramping, and volume dialog timeout sanitization.
 */
object VolumeMath {

    val SUPPORTED_MEDIA_STEPS: List<Int> = listOf(15, 30, 45, 60)
    const val DEFAULT_MEDIA_STEPS: Int = 30

    const val MIN_DIALOG_TIMEOUT_MS: Int = 1000
    const val MAX_DIALOG_TIMEOUT_MS: Int = 6000
    const val DEFAULT_DIALOG_TIMEOUT_MS: Int = 1800

    /**
     * Snaps any requested step count to the nearest supported preset (15 / 30 / 45 / 60).
     * Non-positive values fall back to [DEFAULT_MEDIA_STEPS].
     */
    fun sanitizeSteps(steps: Int): Int {
        if (steps <= 0) return DEFAULT_MEDIA_STEPS
        if (steps in SUPPORTED_MEDIA_STEPS) return steps
        return SUPPORTED_MEDIA_STEPS.minBy { abs(it - steps) }
    }

    /**
     * Clamps the volume dialog auto-dismiss timeout to [1000ms, 6000ms].
     */
    fun clampDialogTimeoutMs(timeoutMs: Int): Int =
        timeoutMs.coerceIn(MIN_DIALOG_TIMEOUT_MS, MAX_DIALOG_TIMEOUT_MS)

    /**
     * Clamps a volume percentage to [0, 100].
     */
    fun clampPercent(percent: Int): Int = percent.coerceIn(0, 100)

    /**
     * Converts a percentage [0..100] into a discrete step index [0..maxSteps].
     */
    fun percentToIndex(percent: Int, maxSteps: Int): Int {
        val safeMax = maxSteps.coerceAtLeast(1)
        val clamped = clampPercent(percent)
        if (clamped == 0) return 0
        if (clamped == 100) return safeMax
        return ((clamped / 100.0) * safeMax).roundToInt().coerceIn(0, safeMax)
    }

    /**
     * Converts a discrete step index [0..maxSteps] into a percentage [0..100].
     */
    fun indexToPercent(index: Int, maxSteps: Int): Int {
        val safeMax = maxSteps.coerceAtLeast(1)
        val clamped = index.coerceIn(0, safeMax)
        if (clamped == 0) return 0
        if (clamped == safeMax) return 100
        return ((clamped.toDouble() / safeMax) * 100.0).roundToInt().coerceIn(0, 100)
    }

    /**
     * Proportionally scales a volume step index from [fromMax] to [toMax].
     */
    fun scaleIndex(index: Int, fromMax: Int, toMax: Int): Int {
        val safeFrom = fromMax.coerceAtLeast(1)
        val safeTo = toMax.coerceAtLeast(1)
        val clamped = index.coerceIn(0, safeFrom)
        if (clamped == 0) return 0
        if (clamped == safeFrom) return safeTo
        if (safeFrom == safeTo) return clamped
        return ((clamped.toDouble() / safeFrom) * safeTo).roundToInt().coerceIn(0, safeTo)
    }

    /**
     * Scales AOSP VolumeStreamState internal x10 fixed-point indices (mIndexMap values).
     * Preserves 0 and max bounds and rounds to clean multiples of 10 where appropriate.
     */
    fun scaleIndexX10(indexX10: Int, fromMaxX10: Int, toMaxX10: Int): Int {
        val safeFrom = fromMaxX10.coerceAtLeast(10)
        val safeTo = toMaxX10.coerceAtLeast(10)
        val clamped = indexX10.coerceIn(0, safeFrom)
        if (clamped == 0) return 0
        if (clamped == safeFrom) return safeTo
        if (safeFrom == safeTo) return clamped
        val scaled = ((clamped.toDouble() / safeFrom) * safeTo).roundToInt()
        val roundedToTen = ((scaled + 5) / 10) * 10
        return roundedToTen.coerceIn(0, safeTo)
    }

    /**
     * Returns the percentage increment represented by a single volume step.
     */
    fun stepGranularityPercent(maxSteps: Int): Double {
        val safeMax = maxSteps.coerceAtLeast(1)
        return 100.0 / safeMax.toDouble()
    }

    /**
     * Generates a monotonically progressing ramp of intermediate step indices from [fromIndex]
     * to [toIndex], capped at [maxSegments] discrete hops so smooth transitions feel crisp.
     * Returns an empty list if [fromIndex] == [toIndex].
     */
    fun computeSmoothRamp(
        fromIndex: Int,
        toIndex: Int,
        maxSegments: Int = 6
    ): List<Int> {
        if (fromIndex == toIndex) return emptyList()
        val delta = toIndex - fromIndex
        val distance = abs(delta)
        val segments = distance.coerceAtMost(maxSegments.coerceAtLeast(1))
        val result = ArrayList<Int>(segments)
        var last = fromIndex
        for (i in 1..segments) {
            val next = if (i == segments) {
                toIndex
            } else {
                fromIndex + ((delta.toDouble() * i) / segments).roundToInt()
            }
            if (next != last) {
                result.add(next)
                last = next
            }
        }
        if (result.isEmpty() || result.last() != toIndex) {
            result.add(toIndex)
        }
        return result
    }

    /**
     * Human-friendly acoustic tier label for the interactive slider UI.
     */
    fun acousticLevelLabel(percent: Int): String {
        val p = clampPercent(percent)
        return when {
            p == 0 -> "完全静音"
            p <= 20 -> "深夜微音"
            p <= 45 -> "柔和聆听"
            p <= 75 -> "舒适均衡"
            else -> "澎湃高音"
        }
    }
}
