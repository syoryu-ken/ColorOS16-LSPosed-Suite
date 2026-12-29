package io.github.hapticcraft.model

import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class ScaledWaveform(
    val timings: LongArray,
    val amplitudes: IntArray,
    val totalDurationMs: Long,
    val peakAmplitude: Int,
    val quietHoursApplied: Boolean
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ScaledWaveform) return false
        return timings.contentEquals(other.timings) &&
            amplitudes.contentEquals(other.amplitudes) &&
            totalDurationMs == other.totalDurationMs &&
            peakAmplitude == other.peakAmplitude &&
            quietHoursApplied == other.quietHoursApplied
    }

    override fun hashCode(): Int {
        var result = timings.contentHashCode()
        result = 31 * result + amplitudes.contentHashCode()
        result = 31 * result + totalDurationMs.hashCode()
        result = 31 * result + peakAmplitude
        result = 31 * result + quietHoursApplied.hashCode()
        return result
    }
}

/**
 * Pure tactile curve math engine shared by system_server hooks, SystemUI event haptics,
 * the live UI waveform test bench, and JVM unit tests.
 *
 * Guarantees hardware safety:
 * - Silent segments (amplitude == 0) remain strictly 0.
 * - Non-zero motor amplitudes are always clamped strictly to [1..255].
 * - Active pulse durations are safely clamped to [4ms..10_000ms].
 * - Quiet-hours window properly supports midnight wraparound (e.g. 23:00–07:00).
 */
object TactileCurveMath {

    const val ZERO_AMPLITUDE = 0
    const val MIN_HW_AMPLITUDE = 1
    const val MAX_HW_AMPLITUDE = 255
    const val DEFAULT_AMPLITUDE_TOKEN = -1
    const val NOMINAL_DEFAULT_AMPLITUDE = 192

    const val MIN_PULSE_DURATION_MS = 4L
    const val MAX_PULSE_DURATION_MS = 10_000L

    private const val SHORT_TACTILE_THRESHOLD_MS = 120L
    private const val LONG_CONTINUOUS_THRESHOLD_MS = 400L

    const val MIN_FLOAT_SCALE = 0.10f
    const val MAX_FLOAT_SCALE = 1.50f

    const val MIN_DURATION_MULTIPLIER = 0.35f
    const val MAX_DURATION_MULTIPLIER = 2.20f

    /**
     * Returns true if [nowMinuteOfDay] (0..1439) falls inside [startMinute, endMinute),
     * properly supporting both same-day windows (e.g. 13:00–15:00) and midnight wraparound
     * windows (e.g. 23:00–07:00). Equal start and end means an empty window (false).
     */
    fun isWithinQuietHours(nowMinuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean {
        val now = Math.floorMod(nowMinuteOfDay, HapticConfig.MINUTES_PER_DAY)
        val start = Math.floorMod(startMinute, HapticConfig.MINUTES_PER_DAY)
        val end = Math.floorMod(endMinute, HapticConfig.MINUTES_PER_DAY)
        if (start == end) return false
        return if (start < end) {
            now in start until end
        } else {
            now >= start || now < end
        }
    }

    fun isQuietHoursActive(config: HapticConfig, nowMinuteOfDay: Int): Boolean {
        val safe = config.sanitized()
        if (!safe.masterEnabled || !safe.quietHoursEnabled) return false
        return isWithinQuietHours(nowMinuteOfDay, safe.quietStartMinute, safe.quietEndMinute)
    }

    /**
     * Computes effective amplitude multiplier combining profile gain, global slider (30%–150%),
     * and quiet-hours auto-soften (default 50% halving).
     */
    fun effectiveAmplitudeMultiplier(config: HapticConfig, nowMinuteOfDay: Int): Float {
        val safe = config.sanitized()
        if (!safe.masterEnabled) return 1.0f
        var mult = safe.profile.amplitudeMultiplier * safe.amplitudeSliderFactor
        if (isQuietHoursActive(safe, nowMinuteOfDay)) {
            mult *= safe.quietSoftenFactor
        }
        return mult.coerceIn(0.05f, 2.5f)
    }

    /**
     * Computes effective pulse duration multiplier combining profile crispness and user slider (0.5x–1.5x).
     */
    fun effectiveDurationMultiplier(config: HapticConfig): Float {
        val safe = config.sanitized()
        if (!safe.masterEnabled) return 1.0f
        return (safe.profile.durationMultiplier * safe.durationSliderFactor)
            .coerceIn(MIN_DURATION_MULTIPLIER, MAX_DURATION_MULTIPLIER)
    }

    /**
     * Maps a raw hardware amplitude (0, -1 for DEFAULT_AMPLITUDE, or 1..255) through the active
     * tactile curve and clamps any active pulse strictly into [1..255].
     */
    fun scaleAmplitude(rawAmplitude: Int, config: HapticConfig, nowMinuteOfDay: Int): Int {
        if (rawAmplitude == ZERO_AMPLITUDE) return ZERO_AMPLITUDE
        val safe = config.sanitized()
        val inputAmp = if (rawAmplitude == DEFAULT_AMPLITUDE_TOKEN) {
            NOMINAL_DEFAULT_AMPLITUDE
        } else {
            rawAmplitude.coerceIn(MIN_HW_AMPLITUDE, MAX_HW_AMPLITUDE)
        }

        if (!safe.masterEnabled) {
            return if (rawAmplitude == DEFAULT_AMPLITUDE_TOKEN) {
                DEFAULT_AMPLITUDE_TOKEN
            } else {
                inputAmp.coerceIn(MIN_HW_AMPLITUDE, MAX_HW_AMPLITUDE)
            }
        }

        val normalized = inputAmp.toDouble() / MAX_HW_AMPLITUDE.toDouble()
        val curved = normalized.pow(safe.profile.curveGamma.toDouble())
        val quietActive = isQuietHoursActive(safe, nowMinuteOfDay)
        val mult = effectiveAmplitudeMultiplier(safe, nowMinuteOfDay).toDouble()
        var scaled = (curved * mult * MAX_HW_AMPLITUDE.toDouble()).roundToInt()

        val floor = if (quietActive) {
            (safe.profile.transientFloor * safe.quietSoftenFactor).roundToInt().coerceAtLeast(MIN_HW_AMPLITUDE)
        } else {
            (safe.profile.transientFloor * safe.amplitudeSliderFactor).roundToInt().coerceAtLeast(MIN_HW_AMPLITUDE)
        }
        if (scaled < floor) {
            scaled = floor
        }
        return scaled.coerceIn(MIN_HW_AMPLITUDE, MAX_HW_AMPLITUDE)
    }

    /**
     * Scales a normalized float amplitude or VibrationScaler scale factor (0.0..1.5),
     * strictly clamped to hardware-safe float bounds.
     */
    fun scaleFloatAmplitude(rawScale: Float, config: HapticConfig, nowMinuteOfDay: Int): Float {
        if (!rawScale.isFinite()) return 1.0f
        if (rawScale <= 0f) return 0f
        val safe = config.sanitized()
        if (!safe.masterEnabled) return rawScale.coerceIn(MIN_FLOAT_SCALE, MAX_FLOAT_SCALE)
        val mult = effectiveAmplitudeMultiplier(safe, nowMinuteOfDay)
        return (rawScale * mult).coerceIn(MIN_FLOAT_SCALE, MAX_FLOAT_SCALE)
    }

    /**
     * Scales pulse duration according to crispness multiplier.
     * - Off-segments (silence gaps) keep their rhythm intact.
     * - Short tactile pulses (<=120ms) receive full crispness shaping.
     * - Medium pulses (121..400ms) smoothly blend toward 1.0x.
     * - Long continuous holds (>400ms, e.g. ringtones) are preserved unchanged.
     */
    fun scaleDurationMs(rawDurationMs: Long, isOffSegment: Boolean, config: HapticConfig): Long {
        if (rawDurationMs <= 0L) return 0L
        if (isOffSegment) return rawDurationMs.coerceAtMost(MAX_PULSE_DURATION_MS)
        val safe = config.sanitized()
        if (!safe.masterEnabled) {
            return rawDurationMs.coerceIn(MIN_PULSE_DURATION_MS, MAX_PULSE_DURATION_MS)
        }
        val fullMult = effectiveDurationMultiplier(safe)
        val appliedMult = when {
            rawDurationMs <= SHORT_TACTILE_THRESHOLD_MS -> fullMult
            rawDurationMs >= LONG_CONTINUOUS_THRESHOLD_MS -> 1.0f
            else -> {
                val t = (rawDurationMs - SHORT_TACTILE_THRESHOLD_MS).toFloat() /
                    (LONG_CONTINUOUS_THRESHOLD_MS - SHORT_TACTILE_THRESHOLD_MS).toFloat()
                fullMult + (1.0f - fullMult) * t
            }
        }
        val scaled = (rawDurationMs.toDouble() * appliedMult.toDouble()).roundToLong()
        return scaled.coerceIn(MIN_PULSE_DURATION_MS, MAX_PULSE_DURATION_MS)
    }

    /**
     * Scales an entire waveform (timings + amplitudes) through the tactile curve engine.
     * Always returns equal-length arrays with hardware-safe timings and amplitudes.
     */
    fun scaleWaveform(
        timings: LongArray,
        amplitudes: IntArray,
        config: HapticConfig,
        nowMinuteOfDay: Int
    ): ScaledWaveform {
        val len = minOf(timings.size, amplitudes.size)
        if (len == 0) {
            return ScaledWaveform(LongArray(0), IntArray(0), 0L, 0, false)
        }
        val outTimings = LongArray(len)
        val outAmps = IntArray(len)
        var totalMs = 0L
        var peak = 0
        val quietActive = isQuietHoursActive(config, nowMinuteOfDay)

        for (i in 0 until len) {
            val rawAmp = amplitudes[i]
            val isOff = rawAmp == ZERO_AMPLITUDE
            val scaledAmp = if (isOff) {
                ZERO_AMPLITUDE
            } else {
                scaleAmplitude(rawAmp, config, nowMinuteOfDay).coerceIn(MIN_HW_AMPLITUDE, MAX_HW_AMPLITUDE)
            }
            val scaledDur = scaleDurationMs(timings[i].coerceAtLeast(0L), isOff, config)
            outTimings[i] = scaledDur
            outAmps[i] = scaledAmp
            totalMs += scaledDur
            if (scaledAmp > peak) peak = scaledAmp
        }

        return ScaledWaveform(
            timings = outTimings,
            amplitudes = outAmps,
            totalDurationMs = totalMs,
            peakAmplitude = peak,
            quietHoursApplied = quietActive
        )
    }

    fun formatMinuteOfDay(minute: Int): String {
        val normalized = Math.floorMod(minute, HapticConfig.MINUTES_PER_DAY)
        val h = normalized / 60
        val m = normalized % 60
        return String.format("%02d:%02d", h, m)
    }
}
