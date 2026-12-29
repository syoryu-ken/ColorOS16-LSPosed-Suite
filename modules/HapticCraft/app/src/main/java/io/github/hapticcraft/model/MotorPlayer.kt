package io.github.hapticcraft.model

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

data class MotorHardwareInfo(
    val hasVibrator: Boolean,
    val hasAmplitudeControl: Boolean,
    val resonantFrequencyHz: Float,
    val qFactor: Float
)

/**
 * Hardware-safe vibrator helper used by both the in-app Real-Motor Test Bench
 * and SystemUI event haptic signatures.
 */
object MotorPlayer {

    @Suppress("DEPRECATION")
    fun resolveVibrator(context: Context): Vibrator? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator ?: context.getSystemService(Vibrator::class.java)
            } else {
                context.getSystemService(Vibrator::class.java)
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun queryHardwareInfo(context: Context): MotorHardwareInfo {
        val v = resolveVibrator(context) ?: return MotorHardwareInfo(false, false, Float.NaN, Float.NaN)
        val hasVib = runCatching { v.hasVibrator() }.getOrDefault(false)
        val hasAmp = runCatching { v.hasAmplitudeControl() }.getOrDefault(false)
        val freq = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { v.resonantFrequency }.getOrDefault(Float.NaN)
        } else {
            Float.NaN
        }
        val q = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { v.qFactor }.getOrDefault(Float.NaN)
        } else {
            Float.NaN
        }
        return MotorHardwareInfo(hasVib, hasAmp, freq, q)
    }

    /**
     * Plays a [ScaledWaveform] on the device's linear motor.
     * Returns true if dispatched to the vibrator hardware.
     */
    fun playWaveform(
        context: Context,
        waveform: ScaledWaveform,
        usage: Int = VibrationAttributes.USAGE_HARDWARE_FEEDBACK
    ): Boolean {
        if (waveform.timings.isEmpty() || waveform.amplitudes.isEmpty()) return false
        val vibrator = resolveVibrator(context) ?: return false
        return try {
            if (!vibrator.hasVibrator()) return false
            val effect = if (vibrator.hasAmplitudeControl()) {
                val safeAmps = IntArray(waveform.amplitudes.size) { idx ->
                    val a = waveform.amplitudes[idx]
                    if (a <= 0) 0 else a.coerceIn(1, 255)
                }
                VibrationEffect.createWaveform(waveform.timings, safeAmps, -1)
            } else {
                VibrationEffect.createWaveform(waveform.timings, -1)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.createForUsage(usage)
                vibrator.vibrate(effect, attrs)
            } else {
                vibrator.vibrate(effect)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun cancel(context: Context) {
        runCatching { resolveVibrator(context)?.cancel() }
    }
}
