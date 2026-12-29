package io.github.screentone.model

import android.content.SharedPreferences

/**
 * Encodes and decodes ScreenToneConfig to/from LSPosed RemotePreferences ("screentone_config")
 * or local fallback SharedPreferences.
 */
object ConfigPrefCodec {

    fun read(prefs: SharedPreferences?): ScreenToneConfig {
        if (prefs == null) return ScreenToneConfig()
        val policiesInitialized = prefs.getBoolean(PrefKeys.POLICIES_INITIALIZED, false)
        val rawPoliciesJson = prefs.getString(PrefKeys.APP_POLICIES_JSON, null)
        val policies = when {
            rawPoliciesJson != null -> PolicyStore.fromJson(rawPoliciesJson)
            policiesInitialized -> emptyMap()
            else -> PolicyStore.DEFAULT_APP_POLICIES
        }
        return ScreenToneConfig(
            masterEnabled = prefs.getBoolean(PrefKeys.MASTER_ENABLED, false),
            activePreset = TonePreset.fromKey(
                prefs.getString(PrefKeys.ACTIVE_PRESET, TonePreset.PAPER_WARM.key)
            ),
            dimIntensity = prefs.getInt(PrefKeys.DIM_INTENSITY, 22),
            warmthIntensity = prefs.getInt(PrefKeys.WARMTH_INTENSITY, 58),
            nightScheduleEnabled = prefs.getBoolean(PrefKeys.NIGHT_SCHEDULE_ENABLED, true),
            nightStartMinute = prefs.getInt(PrefKeys.NIGHT_START_MIN, 22 * 60 + 30),
            nightEndMinute = prefs.getInt(PrefKeys.NIGHT_END_MIN, 6 * 60 + 30),
            nightPreset = TonePreset.fromKey(
                prefs.getString(PrefKeys.NIGHT_PRESET, TonePreset.AMBER_NIGHT.key)
            ),
            nightDimIntensity = prefs.getInt(PrefKeys.NIGHT_DIM_INTENSITY, 30),
            nightWarmthIntensity = prefs.getInt(PrefKeys.NIGHT_WARMTH_INTENSITY, 72),
            perAppEnabled = prefs.getBoolean(PrefKeys.PER_APP_ENABLED, true),
            appPolicies = policies,
            boostBrightnessFloor = prefs.getInt(
                PrefKeys.BOOST_BRIGHTNESS_FLOOR,
                ToneFilterMath.DEFAULT_BOOST_BRIGHTNESS
            ),
            debugLog = prefs.getBoolean(PrefKeys.DEBUG_LOG, true)
        ).sanitized()
    }

    fun write(prefs: SharedPreferences?, config: ScreenToneConfig): Boolean {
        if (prefs == null) return false
        val safe = config.sanitized()
        return prefs.edit()
            .putBoolean(PrefKeys.MASTER_ENABLED, safe.masterEnabled)
            .putString(PrefKeys.ACTIVE_PRESET, safe.activePreset.key)
            .putInt(PrefKeys.DIM_INTENSITY, safe.dimIntensity)
            .putInt(PrefKeys.WARMTH_INTENSITY, safe.warmthIntensity)
            .putBoolean(PrefKeys.NIGHT_SCHEDULE_ENABLED, safe.nightScheduleEnabled)
            .putInt(PrefKeys.NIGHT_START_MIN, safe.nightStartMinute)
            .putInt(PrefKeys.NIGHT_END_MIN, safe.nightEndMinute)
            .putString(PrefKeys.NIGHT_PRESET, safe.nightPreset.key)
            .putInt(PrefKeys.NIGHT_DIM_INTENSITY, safe.nightDimIntensity)
            .putInt(PrefKeys.NIGHT_WARMTH_INTENSITY, safe.nightWarmthIntensity)
            .putBoolean(PrefKeys.PER_APP_ENABLED, safe.perAppEnabled)
            .putString(PrefKeys.APP_POLICIES_JSON, PolicyStore.toJson(safe.appPolicies))
            .putBoolean(PrefKeys.POLICIES_INITIALIZED, true)
            .putInt(PrefKeys.BOOST_BRIGHTNESS_FLOOR, safe.boostBrightnessFloor)
            .putBoolean(PrefKeys.DEBUG_LOG, safe.debugLog)
            .commit()
    }
}
