package io.github.hapticcraft.model

object PrefKeys {
    const val PREF_GROUP = "hapticcraft_config"
    const val MODULE_PACKAGE = "io.github.hapticcraft"
    const val SCOPE_SYSTEM = "system"
    const val SCOPE_SYSTEMUI = "com.android.systemui"

    const val MASTER_ENABLED = "master_enabled"
    const val PROFILE_ID = "profile_id"
    const val AMPLITUDE_SCALE_PCT = "amplitude_scale_pct"
    const val DURATION_SCALE_PCT = "duration_scale_pct"

    const val QUIET_HOURS_ENABLED = "quiet_hours_enabled"
    const val QUIET_START_MINUTE = "quiet_start_minute"
    const val QUIET_END_MINUTE = "quiet_end_minute"
    const val QUIET_SOFTEN_PCT = "quiet_soften_pct"

    const val EVENT_CHARGING_ENABLED = "event_charging_enabled"
    const val EVENT_BATTERY_FULL_ENABLED = "event_battery_full_enabled"
    const val EVENT_UNLOCK_ENABLED = "event_unlock_enabled"
    const val EVENT_SCREENSHOT_ENABLED = "event_screenshot_enabled"

    const val BYPASS_ALARM_RINGTONE = "bypass_alarm_ringtone"

    const val MIN_AMPLITUDE_PCT = 30
    const val MAX_AMPLITUDE_PCT = 150
    const val DEFAULT_AMPLITUDE_PCT = 100

    const val MIN_DURATION_PCT = 50
    const val MAX_DURATION_PCT = 150
    const val DEFAULT_DURATION_PCT = 100

    const val DEFAULT_QUIET_START_MINUTE = 23 * 60 // 23:00
    const val DEFAULT_QUIET_END_MINUTE = 7 * 60    // 07:00
    const val MIN_QUIET_SOFTEN_PCT = 20
    const val MAX_QUIET_SOFTEN_PCT = 80
    const val DEFAULT_QUIET_SOFTEN_PCT = 50        // 50% (halves vibration intensity)
}
