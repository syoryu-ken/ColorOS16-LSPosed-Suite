package io.github.hapticcraft.model

/**
 * Immutable snapshot of all HapticCraft settings, shared safely across
 * system_server, com.android.systemui, UI, and pure JVM unit tests.
 */
data class HapticConfig(
    val masterEnabled: Boolean = true,
    val profile: HapticProfile = HapticProfile.CRISP_MECHANICAL,
    val amplitudeScalePct: Int = PrefKeys.DEFAULT_AMPLITUDE_PCT,
    val durationScalePct: Int = PrefKeys.DEFAULT_DURATION_PCT,
    val quietHoursEnabled: Boolean = false,
    val quietStartMinute: Int = PrefKeys.DEFAULT_QUIET_START_MINUTE,
    val quietEndMinute: Int = PrefKeys.DEFAULT_QUIET_END_MINUTE,
    val quietSoftenPct: Int = PrefKeys.DEFAULT_QUIET_SOFTEN_PCT,
    val eventChargingEnabled: Boolean = true,
    val eventBatteryFullEnabled: Boolean = true,
    val eventUnlockEnabled: Boolean = true,
    val eventScreenshotEnabled: Boolean = true,
    val bypassAlarmRingtone: Boolean = true
) {
    /** Returns a copy with all numeric bounds clamped to hardware-safe limits. */
    fun sanitized(): HapticConfig = copy(
        amplitudeScalePct = amplitudeScalePct.coerceIn(
            PrefKeys.MIN_AMPLITUDE_PCT,
            PrefKeys.MAX_AMPLITUDE_PCT
        ),
        durationScalePct = durationScalePct.coerceIn(
            PrefKeys.MIN_DURATION_PCT,
            PrefKeys.MAX_DURATION_PCT
        ),
        quietStartMinute = Math.floorMod(quietStartMinute, MINUTES_PER_DAY),
        quietEndMinute = Math.floorMod(quietEndMinute, MINUTES_PER_DAY),
        quietSoftenPct = quietSoftenPct.coerceIn(
            PrefKeys.MIN_QUIET_SOFTEN_PCT,
            PrefKeys.MAX_QUIET_SOFTEN_PCT
        )
    )

    val amplitudeSliderFactor: Float
        get() = amplitudeScalePct.coerceIn(
            PrefKeys.MIN_AMPLITUDE_PCT,
            PrefKeys.MAX_AMPLITUDE_PCT
        ) / 100f

    val durationSliderFactor: Float
        get() = durationScalePct.coerceIn(
            PrefKeys.MIN_DURATION_PCT,
            PrefKeys.MAX_DURATION_PCT
        ) / 100f

    val quietSoftenFactor: Float
        get() = quietSoftenPct.coerceIn(
            PrefKeys.MIN_QUIET_SOFTEN_PCT,
            PrefKeys.MAX_QUIET_SOFTEN_PCT
        ) / 100f

    companion object {
        const val MINUTES_PER_DAY = 24 * 60
        val DEFAULT = HapticConfig()
    }
}
