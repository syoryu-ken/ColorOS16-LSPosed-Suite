package io.github.autoclean.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object PrefKeys {
    const val PREF_GROUP = "autoclean_config"

    const val MASTER_ENABLED = "master_enabled"
    const val HISTORY_ENABLED = "history_enabled"

    const val NAG_USB_DEBUGGING = "nag_usb_debugging"
    const val NAG_IME_SWITCHER = "nag_ime_switcher"
    const val NAG_VPN_ACTIVE = "nag_vpn_active"
    const val NAG_BACKGROUND_OVERLAY = "nag_background_overlay"
    const val NAG_SYSTEM_UPDATE = "nag_system_update"

    const val CUSTOM_RULES_JSON = "custom_rules_json"

    const val CMD_ACTION = "cmd_action"
    const val CMD_SEQ = "cmd_seq"

    const val ACTION_CLEAR_HISTORY = "clear_history"
}

object SystemPaths {
    const val AUTOCLEAN_DIR = "/data/system/users/0/autoclean"
    const val HISTORY_FILE = "$AUTOCLEAN_DIR/history.jsonl"
    const val LOG_FILE = "$AUTOCLEAN_DIR/engine.log"
    const val STATUS_FILE = "$AUTOCLEAN_DIR/status.json"
}

enum class FilterAction(val key: String, val displayLabel: String) {
    DROP("drop", "拦截丢弃"),
    MUTE("mute", "静默折叠");

    companion object {
        fun fromKey(raw: String?): FilterAction =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: DROP
    }
}

enum class MatchMode(val key: String, val displayLabel: String) {
    KEYWORD("keyword", "关键词"),
    REGEX("regex", "正则");

    companion object {
        fun fromKey(raw: String?): MatchMode =
            entries.firstOrNull { it.key.equals(raw, ignoreCase = true) } ?: KEYWORD
    }
}

enum class SystemNagType(val key: String, val displayName: String) {
    USB_DEBUGGING("usb_debugging", "正在通过 USB 调试"),
    IME_SWITCHER("ime_switcher", "选择输入法"),
    VPN_ACTIVE("vpn_active", "VPN 已激活"),
    BACKGROUND_OVERLAY("background_overlay", "应用正在后台/上层运行"),
    SYSTEM_UPDATE("system_update", "系统更新可用");
}

data class CustomFilterRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val packageFilter: String = "",
    val pattern: String,
    val matchMode: MatchMode = MatchMode.KEYWORD,
    val action: FilterAction = FilterAction.DROP,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("packageFilter", packageFilter)
        put("pattern", pattern)
        put("matchMode", matchMode.key)
        put("action", action.key)
        put("enabled", enabled)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): CustomFilterRule? {
            val pattern = obj.optString("pattern", "")
            if (pattern.isEmpty()) return null
            val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() }
            val name = obj.optString("name", "").ifBlank { pattern.take(24) }
            return CustomFilterRule(
                id = id,
                name = name,
                packageFilter = obj.optString("packageFilter", "").trim(),
                pattern = pattern,
                matchMode = MatchMode.fromKey(obj.optString("matchMode", MatchMode.KEYWORD.key)),
                action = FilterAction.fromKey(obj.optString("action", FilterAction.DROP.key)),
                enabled = obj.optBoolean("enabled", true),
                createdAt = obj.optLong("createdAt", 0L)
            )
        }

        fun listToJson(rules: List<CustomFilterRule>): String {
            val arr = JSONArray()
            for (rule in rules) {
                arr.put(rule.toJson())
            }
            return arr.toString()
        }

        fun listFromJson(raw: String?): List<CustomFilterRule> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList(arr.length()) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        fromJson(obj)?.let(::add)
                    }
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }

        fun presetTemplates(): List<CustomFilterRule> = listOf(
            CustomFilterRule(
                id = "preset_promo_mute",
                name = "电商大促静默",
                packageFilter = "",
                pattern = "(满减|优惠券|限时秒杀|领券立减|折上折|大促狂欢|百亿补贴)",
                matchMode = MatchMode.REGEX,
                action = FilterAction.MUTE,
                enabled = true
            ),
            CustomFilterRule(
                id = "preset_loan_drop",
                name = "借贷推广拦截",
                packageFilter = "",
                pattern = "(专属额度|极速放款|日息低至|信用借钱|免息分期|提额通知)",
                matchMode = MatchMode.REGEX,
                action = FilterAction.DROP,
                enabled = true
            ),
            CustomFilterRule(
                id = "preset_live_mute",
                name = "直播开播折叠",
                packageFilter = "",
                pattern = "(正在直播|开播啦|进入直播间|直播抢好礼)",
                matchMode = MatchMode.REGEX,
                action = FilterAction.MUTE,
                enabled = true
            )
        )
    }
}

data class AutoCleanConfig(
    val masterEnabled: Boolean = true,
    val historyEnabled: Boolean = true,
    val hideUsbDebugging: Boolean = true,
    val hideImeSwitcher: Boolean = true,
    val hideVpnActive: Boolean = false,
    val hideBackgroundOverlay: Boolean = true,
    val hideSystemUpdate: Boolean = true,
    val customRules: List<CustomFilterRule> = emptyList()
) {
    fun enabledNagCount(): Int {
        var count = 0
        if (hideUsbDebugging) count++
        if (hideImeSwitcher) count++
        if (hideVpnActive) count++
        if (hideBackgroundOverlay) count++
        if (hideSystemUpdate) count++
        return count
    }

    fun enabledCustomRuleCount(): Int = customRules.count { it.enabled }
}

data class NotificationPayload(
    val packageName: String,
    val opPkg: String = "",
    val tag: String? = null,
    val id: Int = 0,
    val channelId: String = "",
    val category: String = "",
    val title: String = "",
    val text: String = "",
    val subText: String = "",
    val bigText: String = "",
    val tickerText: String = "",
    val isOngoing: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
) {
    /**
     * Best human-readable body text for blackbox history recovery (prefers expanded bigText).
     */
    fun bestDisplayText(): String {
        val primary = when {
            bigText.isNotBlank() && bigText.length >= text.length -> bigText.trim()
            text.isNotBlank() -> text.trim()
            subText.isNotBlank() -> subText.trim()
            tickerText.isNotBlank() -> tickerText.trim()
            else -> ""
        }
        return if (subText.isNotBlank() && primary.isNotBlank() && !primary.contains(subText.trim())) {
            "$primary · ${subText.trim()}"
        } else {
            primary
        }
    }

    /**
     * Combined text corpus used for keyword/regex matching.
     */
    fun searchableCorpus(maxChars: Int = 2048): String {
        val parts = listOf(title, text, bigText, subText, tickerText)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val joined = parts.joinToString("\n")
        return if (joined.length > maxChars) joined.substring(0, maxChars) else joined
    }
}

data class FilterDecision(
    val action: FilterAction? = null,
    val reason: String = "",
    val matchedNag: SystemNagType? = null,
    val matchedRuleId: String? = null,
    val matchedRuleName: String? = null
) {
    val isFiltered: Boolean get() = action != null

    companion object {
        val ALLOW = FilterDecision(action = null, reason = "正常放行")
    }
}

data class EngineStatus(
    val apiVersion: Int = 0,
    val frameworkInfo: String = "",
    val installedHooks: List<String> = emptyList(),
    val totalProcessed: Long = 0L,
    val totalDropped: Long = 0L,
    val totalMuted: Long = 0L,
    val historyCount: Int = 0,
    val lastEventTimeMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    fun toJsonString(): String = JSONObject().apply {
        put("apiVersion", apiVersion)
        put("frameworkInfo", frameworkInfo)
        put("installedHooks", JSONArray(installedHooks))
        put("totalProcessed", totalProcessed)
        put("totalDropped", totalDropped)
        put("totalMuted", totalMuted)
        put("historyCount", historyCount)
        put("lastEventTimeMs", lastEventTimeMs)
        put("updatedAtMs", updatedAtMs)
    }.toString()

    companion object {
        fun fromJsonString(raw: String?): EngineStatus? {
            if (raw.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(raw)
                val hooksArr = obj.optJSONArray("installedHooks")
                val hooks = buildList {
                    if (hooksArr != null) {
                        for (i in 0 until hooksArr.length()) {
                            val item = hooksArr.optString(i, "")
                            if (item.isNotBlank()) add(item)
                        }
                    }
                }
                EngineStatus(
                    apiVersion = obj.optInt("apiVersion", 0),
                    frameworkInfo = obj.optString("frameworkInfo", ""),
                    installedHooks = hooks,
                    totalProcessed = obj.optLong("totalProcessed", 0L),
                    totalDropped = obj.optLong("totalDropped", 0L),
                    totalMuted = obj.optLong("totalMuted", 0L),
                    historyCount = obj.optInt("historyCount", 0),
                    lastEventTimeMs = obj.optLong("lastEventTimeMs", 0L),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L)
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}
