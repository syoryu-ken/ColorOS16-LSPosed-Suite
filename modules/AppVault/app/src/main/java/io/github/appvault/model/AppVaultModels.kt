package io.github.appvault.model

import org.json.JSONObject

/**
 * Shared preference keys synchronized between AppVault UI and hooked system processes
 * via LSPosed API 102 RemotePreferences("appvault_config").
 */
object PrefKeys {
    const val PREF_GROUP = "appvault_config"

    const val KEY_GLOBAL_ENABLED = "global_enabled"
    const val KEY_RECENTS_PRIVACY_ENABLED = "recents_privacy_enabled"
    const val KEY_RECENTS_PRIVACY_MODE = "recents_privacy_mode"
    const val KEY_KEEP_AWAKE_ENABLED = "keep_awake_enabled"
    const val KEY_REFRESH_RATE_ENABLED = "refresh_rate_enabled"
    const val KEY_GLOBAL_120HZ_ALL = "global_120hz_all"
    const val KEY_DEFAULT_TARGET_HZ = "default_target_hz"
    const val KEY_VERBOSE_LOG = "verbose_log"
    const val KEY_RULES_JSON = "app_rules_json"
    const val KEY_CONFIG_VERSION = "config_version"

    // Local UI-only preferences
    const val LOCAL_UI_PREFS = "appvault_ui_prefs"
    const val KEY_SHOW_SYSTEM_APPS = "show_system_apps"
}

/**
 * Protection strategy applied to Recents task thumbnails for protected packages.
 */
enum class RecentsPrivacyMode(val key: String, val displayName: String, val description: String) {
    BLUR_OVERLAY(
        key = "blur_overlay",
        displayName = "模糊 / 主题隐私遮罩",
        description = "优先对缩略图施加高斯模糊并在系统层回退为主题隐私卡片，杜绝敏感内容预览"
    ),
    APP_THEME(
        key = "app_theme",
        displayName = "纯色主题隐私卡片",
        description = "通过系统 TaskSnapshotController 直接返回空白应用主题卡片，零像素泄露"
    ),
    DISABLE_SNAPSHOT(
        key = "disable_snapshot",
        displayName = "完全禁止生成快照",
        description = "彻底阻止系统为受保护应用截取最近任务缩略图"
    );

    companion object {
        fun fromKey(raw: String?): RecentsPrivacyMode =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: BLUR_OVERLAY
    }
}

/**
 * Per-application convenience & privacy rule.
 *
 * @property packageName Target Android package name (e.g. "com.tencent.mm").
 * @property recentsPrivacy Whether to hide/blur this app's preview in Recents.
 * @property keepAwake Whether to automatically keep the screen awake while this app is foregrounded.
 * @property highRefreshRate Whether to unlock high refresh rate for this app.
 * @property preferredHz Optional per-app target refresh rate in Hz (0 = inherit global target, typically 120Hz).
 */
data class AppRule(
    val packageName: String,
    val recentsPrivacy: Boolean = false,
    val keepAwake: Boolean = false,
    val highRefreshRate: Boolean = false,
    val preferredHz: Int = 0
) {
    val hasAnyRule: Boolean
        get() = recentsPrivacy || keepAwake || highRefreshRate

    fun normalized(): AppRule {
        val clampedHz = if (preferredHz <= 0) 0 else preferredHz.coerceIn(60, 144)
        return copy(
            packageName = packageName.trim(),
            preferredHz = if (highRefreshRate) clampedHz else 0
        )
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("rp", recentsPrivacy)
        put("ka", keepAwake)
        put("hr", highRefreshRate)
        if (preferredHz > 0) {
            put("hz", preferredHz.coerceIn(60, 144))
        }
    }

    companion object {
        fun fromJsonObject(packageName: String, obj: JSONObject): AppRule {
            val rp = obj.optBoolean("rp", obj.optBoolean("recentsPrivacy", false))
            val ka = obj.optBoolean("ka", obj.optBoolean("keepAwake", false))
            val hr = obj.optBoolean("hr", obj.optBoolean("highRefreshRate", false))
            val hz = obj.optInt("hz", obj.optInt("preferredHz", 0))
            return AppRule(
                packageName = packageName.trim(),
                recentsPrivacy = rp,
                keepAwake = ka,
                highRefreshRate = hr,
                preferredHz = hz
            ).normalized()
        }
    }
}

/**
 * Complete immutable configuration snapshot shared between UI and Xposed hooks.
 */
data class AppVaultConfig(
    val globalEnabled: Boolean = true,
    val recentsPrivacyEnabled: Boolean = true,
    val recentsPrivacyMode: RecentsPrivacyMode = RecentsPrivacyMode.BLUR_OVERLAY,
    val keepAwakeEnabled: Boolean = true,
    val refreshRateEnabled: Boolean = true,
    val global120HzAllApps: Boolean = false,
    val defaultTargetHz: Int = DEFAULT_REFRESH_HZ,
    val verboseLog: Boolean = false,
    val rules: Map<String, AppRule> = emptyMap()
) {
    val recentsProtectedCount: Int
        get() = rules.values.count { it.recentsPrivacy }

    val keepAwakeCount: Int
        get() = rules.values.count { it.keepAwake }

    val highRefreshCount: Int
        get() = rules.values.count { it.highRefreshRate }

    val configuredAppCount: Int
        get() = rules.values.count { it.hasAnyRule }

    fun ruleFor(packageName: String): AppRule =
        rules[packageName] ?: AppRule(packageName = packageName)

    fun withUpdatedRule(rule: AppRule): AppVaultConfig {
        val clean = rule.normalized()
        if (clean.packageName.isEmpty()) return this
        val next = LinkedHashMap(rules)
        if (clean.hasAnyRule) {
            next[clean.packageName] = clean
        } else {
            next.remove(clean.packageName)
        }
        return copy(rules = next)
    }

    fun withMergedRules(updates: Collection<AppRule>): AppVaultConfig {
        val next = LinkedHashMap(rules)
        for (raw in updates) {
            val clean = raw.normalized()
            if (clean.packageName.isEmpty()) continue
            if (clean.hasAnyRule) {
                next[clean.packageName] = clean
            } else {
                next.remove(clean.packageName)
            }
        }
        return copy(rules = next)
    }

    fun toRulesJson(): String {
        val root = JSONObject()
        for ((pkg, rule) in rules.entries.sortedBy { it.key }) {
            val clean = rule.normalized()
            if (pkg.isNotBlank() && clean.hasAnyRule) {
                root.put(pkg, clean.toJsonObject())
            }
        }
        return root.toString()
    }

    companion object {
        const val DEFAULT_REFRESH_HZ = 120
        val SUPPORTED_REFRESH_RATES = listOf(90, 120, 144)

        fun parseRulesJson(rawJson: String?): Map<String, AppRule> {
            if (rawJson.isNullOrBlank()) return emptyMap()
            return try {
                val root = JSONObject(rawJson)
                val out = LinkedHashMap<String, AppRule>()
                val keys = root.keys()
                while (keys.hasNext()) {
                    val pkg = keys.next().trim()
                    if (pkg.isEmpty()) continue
                    val obj = root.optJSONObject(pkg) ?: continue
                    val rule = AppRule.fromJsonObject(pkg, obj)
                    if (rule.hasAnyRule) {
                        out[pkg] = rule
                    }
                }
                out
            } catch (_: Throwable) {
                emptyMap()
            }
        }
    }
}
