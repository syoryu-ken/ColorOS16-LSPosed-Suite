package io.github.volumepro.model

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object PrefKeys {
    const val PREF_GROUP = "volumepro_config"

    const val KEY_MASTER_ENABLED = "master_enabled"
    const val KEY_MEDIA_STEPS = "media_steps"
    const val KEY_FORCE_MEDIA_DEFAULT = "force_media_default"
    const val KEY_DISABLE_SAFE_VOLUME = "disable_safe_volume"

    const val KEY_DIALOG_TIMEOUT_ENABLED = "dialog_timeout_enabled"
    const val KEY_DIALOG_TIMEOUT_MS = "dialog_timeout_ms"

    const val KEY_APP_PROFILES_ENABLED = "app_profiles_enabled"
    const val KEY_RESTORE_VOLUME_ON_EXIT = "restore_volume_on_exit"
    const val KEY_SMOOTH_TRANSITION = "smooth_transition"
    const val KEY_APP_RULES_JSON = "app_rules_json"
}

/**
 * Per-app automatic media volume profile rule.
 */
data class AppVolumeRule(
    val packageName: String,
    val appLabel: String,
    val volumePercent: Int,
    val enabled: Boolean = true
) {
    fun normalized(): AppVolumeRule = copy(
        packageName = packageName.trim(),
        appLabel = appLabel.trim().ifEmpty { packageName.trim() },
        volumePercent = VolumeMath.clampPercent(volumePercent)
    )
}

/**
 * JSON serializer/deserializer for [AppVolumeRule] lists.
 * Gracefully skips malformed entries and deduplicates by packageName (keeping latest entry).
 */
object AppVolumeRuleCodec {

    private const val FIELD_PKG = "pkg"
    private const val FIELD_LABEL = "label"
    private const val FIELD_PERCENT = "percent"
    private const val FIELD_ENABLED = "enabled"

    fun toJson(rules: List<AppVolumeRule>): String {
        val dedup = LinkedHashMap<String, AppVolumeRule>()
        for (rule in rules) {
            val clean = rule.normalized()
            if (clean.packageName.isNotEmpty()) {
                dedup[clean.packageName] = clean
            }
        }
        val array = JSONArray()
        for (rule in dedup.values) {
            val obj = JSONObject()
                .put(FIELD_PKG, rule.packageName)
                .put(FIELD_LABEL, rule.appLabel)
                .put(FIELD_PERCENT, rule.volumePercent)
                .put(FIELD_ENABLED, rule.enabled)
            array.put(obj)
        }
        return array.toString()
    }

    fun fromJson(raw: String?): List<AppVolumeRule> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            val dedup = LinkedHashMap<String, AppVolumeRule>()
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val pkg = obj.optString(FIELD_PKG, "").trim()
                if (pkg.isEmpty()) continue
                val label = obj.optString(FIELD_LABEL, pkg).trim().ifEmpty { pkg }
                val percent = VolumeMath.clampPercent(obj.optInt(FIELD_PERCENT, 30))
                val enabled = obj.optBoolean(FIELD_ENABLED, true)
                dedup[pkg] = AppVolumeRule(
                    packageName = pkg,
                    appLabel = label,
                    volumePercent = percent,
                    enabled = enabled
                )
            }
            dedup.values.toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }
}

/**
 * Complete VolumePro module configuration synchronized across UI, system_server, and SystemUI
 * via LSPosed API 102 RemotePreferences ("volumepro_config").
 */
data class VolumeConfig(
    val masterEnabled: Boolean = true,
    val mediaSteps: Int = VolumeMath.DEFAULT_MEDIA_STEPS,
    val forceMediaDefault: Boolean = true,
    val disableSafeVolume: Boolean = true,
    val dialogTimeoutEnabled: Boolean = true,
    val dialogTimeoutMs: Int = VolumeMath.DEFAULT_DIALOG_TIMEOUT_MS,
    val appProfilesEnabled: Boolean = true,
    val restoreVolumeOnExit: Boolean = true,
    val smoothTransition: Boolean = true,
    val appRules: List<AppVolumeRule> = emptyList()
) {
    private val ruleMap: Map<String, AppVolumeRule> by lazy {
        appRules.associateBy { it.packageName }
    }

    fun findEnabledRule(packageName: String): AppVolumeRule? {
        val rule = ruleMap[packageName] ?: return null
        return if (rule.enabled) rule else null
    }

    companion object {
        fun fromPreferences(prefs: SharedPreferences?): VolumeConfig {
            if (prefs == null) return VolumeConfig()
            return try {
                val rawSteps = prefs.getInt(PrefKeys.KEY_MEDIA_STEPS, VolumeMath.DEFAULT_MEDIA_STEPS)
                val rawTimeout = prefs.getInt(
                    PrefKeys.KEY_DIALOG_TIMEOUT_MS,
                    VolumeMath.DEFAULT_DIALOG_TIMEOUT_MS
                )
                val rawRules = prefs.getString(PrefKeys.KEY_APP_RULES_JSON, "")
                VolumeConfig(
                    masterEnabled = prefs.getBoolean(PrefKeys.KEY_MASTER_ENABLED, true),
                    mediaSteps = VolumeMath.sanitizeSteps(rawSteps),
                    forceMediaDefault = prefs.getBoolean(PrefKeys.KEY_FORCE_MEDIA_DEFAULT, true),
                    disableSafeVolume = prefs.getBoolean(PrefKeys.KEY_DISABLE_SAFE_VOLUME, true),
                    dialogTimeoutEnabled = prefs.getBoolean(PrefKeys.KEY_DIALOG_TIMEOUT_ENABLED, true),
                    dialogTimeoutMs = VolumeMath.clampDialogTimeoutMs(rawTimeout),
                    appProfilesEnabled = prefs.getBoolean(PrefKeys.KEY_APP_PROFILES_ENABLED, true),
                    restoreVolumeOnExit = prefs.getBoolean(PrefKeys.KEY_RESTORE_VOLUME_ON_EXIT, true),
                    smoothTransition = prefs.getBoolean(PrefKeys.KEY_SMOOTH_TRANSITION, true),
                    appRules = AppVolumeRuleCodec.fromJson(rawRules)
                )
            } catch (_: Throwable) {
                VolumeConfig()
            }
        }
    }
}
