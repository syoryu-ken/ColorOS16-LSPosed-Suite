package io.github.hapticcraft.model

import android.content.SharedPreferences
import java.util.Calendar

object HapticConfigPrefs {

    fun read(prefs: SharedPreferences?): HapticConfig {
        if (prefs == null) return HapticConfig.DEFAULT
        return try {
            HapticConfig(
                masterEnabled = prefs.getBoolean(PrefKeys.MASTER_ENABLED, true),
                profile = HapticProfile.fromId(
                    prefs.getString(PrefKeys.PROFILE_ID, HapticProfile.CRISP_MECHANICAL.id)
                ),
                amplitudeScalePct = prefs.getInt(
                    PrefKeys.AMPLITUDE_SCALE_PCT,
                    PrefKeys.DEFAULT_AMPLITUDE_PCT
                ),
                durationScalePct = prefs.getInt(
                    PrefKeys.DURATION_SCALE_PCT,
                    PrefKeys.DEFAULT_DURATION_PCT
                ),
                quietHoursEnabled = prefs.getBoolean(PrefKeys.QUIET_HOURS_ENABLED, false),
                quietStartMinute = prefs.getInt(
                    PrefKeys.QUIET_START_MINUTE,
                    PrefKeys.DEFAULT_QUIET_START_MINUTE
                ),
                quietEndMinute = prefs.getInt(
                    PrefKeys.QUIET_END_MINUTE,
                    PrefKeys.DEFAULT_QUIET_END_MINUTE
                ),
                quietSoftenPct = prefs.getInt(
                    PrefKeys.QUIET_SOFTEN_PCT,
                    PrefKeys.DEFAULT_QUIET_SOFTEN_PCT
                ),
                eventChargingEnabled = prefs.getBoolean(PrefKeys.EVENT_CHARGING_ENABLED, true),
                eventBatteryFullEnabled = prefs.getBoolean(PrefKeys.EVENT_BATTERY_FULL_ENABLED, true),
                eventUnlockEnabled = prefs.getBoolean(PrefKeys.EVENT_UNLOCK_ENABLED, true),
                eventScreenshotEnabled = prefs.getBoolean(PrefKeys.EVENT_SCREENSHOT_ENABLED, true),
                bypassAlarmRingtone = prefs.getBoolean(PrefKeys.BYPASS_ALARM_RINGTONE, true)
            ).sanitized()
        } catch (_: Throwable) {
            HapticConfig.DEFAULT
        }
    }

    fun write(prefs: SharedPreferences?, config: HapticConfig): Boolean {
        if (prefs == null) return false
        val safe = config.sanitized()
        return try {
            prefs.edit()
                .putBoolean(PrefKeys.MASTER_ENABLED, safe.masterEnabled)
                .putString(PrefKeys.PROFILE_ID, safe.profile.id)
                .putInt(PrefKeys.AMPLITUDE_SCALE_PCT, safe.amplitudeScalePct)
                .putInt(PrefKeys.DURATION_SCALE_PCT, safe.durationScalePct)
                .putBoolean(PrefKeys.QUIET_HOURS_ENABLED, safe.quietHoursEnabled)
                .putInt(PrefKeys.QUIET_START_MINUTE, safe.quietStartMinute)
                .putInt(PrefKeys.QUIET_END_MINUTE, safe.quietEndMinute)
                .putInt(PrefKeys.QUIET_SOFTEN_PCT, safe.quietSoftenPct)
                .putBoolean(PrefKeys.EVENT_CHARGING_ENABLED, safe.eventChargingEnabled)
                .putBoolean(PrefKeys.EVENT_BATTERY_FULL_ENABLED, safe.eventBatteryFullEnabled)
                .putBoolean(PrefKeys.EVENT_UNLOCK_ENABLED, safe.eventUnlockEnabled)
                .putBoolean(PrefKeys.EVENT_SCREENSHOT_ENABLED, safe.eventScreenshotEnabled)
                .putBoolean(PrefKeys.BYPASS_ALARM_RINGTONE, safe.bypassAlarmRingtone)
                .commit()
        } catch (_: Throwable) {
            false
        }
    }

    fun currentMinuteOfDay(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }
}
