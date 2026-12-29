package io.github.appvault.model

import android.content.SharedPreferences

/**
 * Shared serialization codec for persisting [AppVaultConfig] to/from [SharedPreferences]
 * (both LSPosed API 102 `RemotePreferences("appvault_config")` and local mirror preferences).
 */
object ConfigPreferencesCodec {

    fun read(prefs: SharedPreferences): AppVaultConfig {
        return AppVaultConfig(
            globalEnabled = prefs.getBoolean(PrefKeys.KEY_GLOBAL_ENABLED, true),
            recentsPrivacyEnabled = prefs.getBoolean(PrefKeys.KEY_RECENTS_PRIVACY_ENABLED, true),
            recentsPrivacyMode = RecentsPrivacyMode.fromKey(
                prefs.getString(PrefKeys.KEY_RECENTS_PRIVACY_MODE, RecentsPrivacyMode.BLUR_OVERLAY.key)
            ),
            keepAwakeEnabled = prefs.getBoolean(PrefKeys.KEY_KEEP_AWAKE_ENABLED, true),
            refreshRateEnabled = prefs.getBoolean(PrefKeys.KEY_REFRESH_RATE_ENABLED, true),
            global120HzAllApps = prefs.getBoolean(PrefKeys.KEY_GLOBAL_120HZ_ALL, false),
            defaultTargetHz = prefs.getInt(
                PrefKeys.KEY_DEFAULT_TARGET_HZ,
                AppVaultConfig.DEFAULT_REFRESH_HZ
            ).coerceIn(60, 144),
            verboseLog = prefs.getBoolean(PrefKeys.KEY_VERBOSE_LOG, false),
            rules = AppVaultConfig.parseRulesJson(prefs.getString(PrefKeys.KEY_RULES_JSON, null))
        )
    }

    fun write(
        prefs: SharedPreferences,
        config: AppVaultConfig,
        commitSync: Boolean = false
    ): Long {
        val nextVersion = readVersion(prefs) + 1L
        val editor = prefs.edit()
            .putBoolean(PrefKeys.KEY_GLOBAL_ENABLED, config.globalEnabled)
            .putBoolean(PrefKeys.KEY_RECENTS_PRIVACY_ENABLED, config.recentsPrivacyEnabled)
            .putString(PrefKeys.KEY_RECENTS_PRIVACY_MODE, config.recentsPrivacyMode.key)
            .putBoolean(PrefKeys.KEY_KEEP_AWAKE_ENABLED, config.keepAwakeEnabled)
            .putBoolean(PrefKeys.KEY_REFRESH_RATE_ENABLED, config.refreshRateEnabled)
            .putBoolean(PrefKeys.KEY_GLOBAL_120HZ_ALL, config.global120HzAllApps)
            .putInt(PrefKeys.KEY_DEFAULT_TARGET_HZ, config.defaultTargetHz.coerceIn(60, 144))
            .putBoolean(PrefKeys.KEY_VERBOSE_LOG, config.verboseLog)
            .putString(PrefKeys.KEY_RULES_JSON, config.toRulesJson())
            .putLong(PrefKeys.KEY_CONFIG_VERSION, nextVersion)

        if (commitSync) {
            editor.commit()
        } else {
            editor.apply()
        }
        return nextVersion
    }

    fun readVersion(prefs: SharedPreferences): Long =
        try {
            prefs.getLong(PrefKeys.KEY_CONFIG_VERSION, 0L)
        } catch (_: ClassCastException) {
            prefs.getInt(PrefKeys.KEY_CONFIG_VERSION, 0).toLong()
        }

    fun hasPersistedConfig(prefs: SharedPreferences): Boolean =
        readVersion(prefs) > 0L || prefs.contains(PrefKeys.KEY_RULES_JSON)
}
