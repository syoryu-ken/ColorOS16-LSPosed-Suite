package io.github.liquidnav.model

import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure JVM wave synthesizer for the Music Rhythm Mode (音乐律动光带).
 *
 * Generates smooth, organic multi-segment bar heights with a graceful Hann/sine edge envelope
 * so the pill center pulses fluidly while the ends taper seamlessly.
 */
object MusicWaveMath {

    const val DEFAULT_SEGMENTS = 17

    fun computeSegmentHeights(
        segmentCount: Int = DEFAULT_SEGMENTS,
        phaseRad: Float,
        sensitivity: Int,
        morphProgress: Float
    ): FloatArray {
        val count = segmentCount.coerceIn(5, 31)
        val result = FloatArray(count)
        val morph = morphProgress.coerceIn(0f, 1f)
        if (morph <= 0.001f) return result

        val sensNorm = sensitivity.coerceIn(
            LiquidNavConfig.MIN_MUSIC_SENSITIVITY,
            LiquidNavConfig.MAX_MUSIC_SENSITIVITY
        ) / 100f
        val gain = 0.42f + 0.58f * sensNorm

        for (i in 0 until count) {
            val u = if (count == 1) 0.5f else i.toFloat() / (count - 1).toFloat()
            // Raised sine taper envelope: soft near edges, fullest near center.
            val envelope = sin(PI * u).toFloat().coerceAtLeast(0f).pow(0.75f)

            // Multi-harmonic travelling waves for lively non-repetitive music motion
            val w1 = 0.5f + 0.5f * sin(u * 10.5f - phaseRad * 2.4f)
            val w2 = 0.5f + 0.5f * sin(u * 18.0f + phaseRad * 3.7f + 1.1f)
            val w3 = 0.5f + 0.5f * sin((u - 0.5f) * 14.0f - phaseRad * 5.1f)

            val combined = (0.48f * w1 + 0.32f * w2 + 0.20f * w3).coerceIn(0f, 1f)
            val baseline = 0.18f + 0.82f * combined
            result[i] = (envelope * baseline * gain * morph).coerceIn(0f, 1f)
        }
        return result
    }
}
