package io.github.autoclean.model

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

/**
 * Pure, thread-safe notification filter & heuristic engine shared by:
 * 1) system_server NotificationCleanHook
 * 2) com.android.systemui SystemUiNotificationHook
 * 3) Interactive Regex & Filter Test Sandbox UI
 * 4) JVM unit tests
 */
object NotificationFilterEngine {

    private const val MAX_REGEX_CACHE = 128
    private const val MAX_PATTERN_LENGTH = 512
    private const val MAX_SEARCH_CHARS = 2048

    // Sentinel stored in cache when a pattern failed to compile so we don't re-throw repeatedly.
    private sealed class CompiledEntry {
        data class Valid(val pattern: Pattern) : CompiledEntry()
        data class Invalid(val error: String) : CompiledEntry()
    }

    private val regexCache = ConcurrentHashMap<String, CompiledEntry>()

    // AOSP SystemMessage notification IDs
    private const val NOTE_SELECT_INPUT_METHOD = 8
    private const val NOTE_VPN_STATUS = 20
    private const val NOTE_ADB_ACTIVE = 26
    private const val NOTE_FOREGROUND_SERVICES = 40
    private const val NOTE_ADB_WIFI_ACTIVE = 62

    private val USB_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.oplus.usb",
        "com.coloros.usb",
        "com.android.settings"
    )

    private val IME_PACKAGES = setOf(
        "android",
        "com.android.systemui"
    )

    private val VPN_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.vpndialogs"
    )

    private val BG_OVERLAY_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.oplus.battery",
        "com.oplus.athena",
        "com.oplus.safecenter",
        "com.coloros.safecenter",
        "com.oplus.securitypermission"
    )

    private val OTA_DEDICATED_PACKAGES = setOf(
        "com.oplus.ota",
        "com.oneplus.opbackup",
        "com.coloros.ota",
        "com.oppo.ota",
        "com.android.dynsystem"
    )

    private val OTA_SECONDARY_PACKAGES = setOf(
        "android",
        "com.android.settings",
        "com.google.android.gms",
        "com.android.systemui"
    )

    private val USB_DEBUG_KEYWORDS = listOf(
        "正在通过 usb 调试",
        "正在通过usb调试",
        "通过 usb 调试",
        "通过usb调试",
        "已连接 usb 调试",
        "usb 调试已连接",
        "usb调试已连接",
        "已启用 usb 调试",
        "usb 调试已开启",
        "无线调试已连接",
        "正在进行无线调试",
        "usb debugging connected",
        "usb debugging enabled",
        "wireless debugging connected",
        "debugging over usb"
    )

    private val IME_KEYWORDS = listOf(
        "选择输入法",
        "更改键盘",
        "切换输入法",
        "切换键盘",
        "选择键盘",
        "change keyboard",
        "choose input method",
        "select input method",
        "select keyboard"
    )

    private val VPN_KEYWORDS = listOf(
        "vpn 已激活",
        "vpn已激活",
        "已连接到 vpn",
        "已连接到vpn",
        "已连接 vpn",
        "已连接vpn",
        "已通过 vpn 连接",
        "vpn is activated",
        "vpn connected",
        "connected to vpn",
        "device may be monitored",
        "network may be monitored",
        "网络可能受到监控",
        "网络可能正在受到监控"
    )

    private val BG_OVERLAY_KEYWORDS = listOf(
        "正在其他应用上层显示",
        "在其他应用上层显示",
        "显示在其他应用的上层",
        "正在后台运行",
        "应用正在后台运行",
        "正在运行后台服务",
        "后台运行中",
        "正在后台耗电",
        "高耗电应用",
        "displaying over other apps",
        "drawing over other apps",
        "running in the background",
        "is running in background",
        "apps are running in the background",
        "apps are running in background",
        "are using battery"
    )

    private val OTA_GENERAL_KEYWORDS = listOf(
        "系统更新",
        "发现新版本",
        "新版本可用",
        "软件更新",
        "系统更新可用",
        "版本更新",
        "检测到新版本",
        "新系统版本",
        "夜间自动更新",
        "夜间安装",
        "立即升级",
        "立即更新",
        "system update",
        "software update",
        "new version available",
        "update available",
        "update ready to install"
    )

    private val OTA_STRICT_KEYWORDS = listOf(
        "系统更新可用",
        "发现新版本",
        "新版本可用",
        "系统更新已就绪",
        "检测到系统更新",
        "软件更新可用",
        "system update available",
        "software update available",
        "system update ready"
    )

    /**
     * Validates a regex string safely. Returns null when valid, or a non-empty error message when invalid.
     * Guaranteed never to throw.
     */
    fun validateRegex(rawPattern: String): String? {
        if (rawPattern.isBlank()) return "正则表达式不能为空"
        if (rawPattern.length > MAX_PATTERN_LENGTH) {
            return "正则表达式长度超出限制（最多 $MAX_PATTERN_LENGTH 字符）"
        }
        return when (val entry = compileEntry(rawPattern)) {
            is CompiledEntry.Valid -> null
            is CompiledEntry.Invalid -> entry.error
        }
    }

    /**
     * Compiles and caches a regex safely without ever throwing. Returns null if invalid.
     */
    fun compileRegexSafely(rawPattern: String): Pattern? {
        if (rawPattern.isBlank() || rawPattern.length > MAX_PATTERN_LENGTH) return null
        return (compileEntry(rawPattern) as? CompiledEntry.Valid)?.pattern
    }

    private fun compileEntry(rawPattern: String): CompiledEntry {
        regexCache[rawPattern]?.let { return it }
        if (regexCache.size >= MAX_REGEX_CACHE) {
            regexCache.clear()
        }
        val compiled = try {
            CompiledEntry.Valid(
                Pattern.compile(
                    rawPattern,
                    Pattern.CASE_INSENSITIVE or Pattern.DOTALL or Pattern.UNICODE_CASE
                )
            )
        } catch (t: Throwable) {
            CompiledEntry.Invalid(t.message?.lineSequence()?.firstOrNull()?.trim().orEmpty().ifEmpty { "无效的正则表达式" })
        }
        regexCache[rawPattern] = compiled
        return compiled
    }

    /**
     * Checks whether a package name matches an optional user package filter.
     * Blank filter matches all packages. Multiple packages can be separated by comma, semicolon, or whitespace.
     * Supports trailing '*' prefix wildcard (e.g. "com.ss.android.*").
     */
    fun matchesPackageFilter(packageName: String, filter: String): Boolean {
        val trimmed = filter.trim()
        if (trimmed.isEmpty()) return true
        val target = packageName.trim().lowercase(Locale.ROOT)
        if (target.isEmpty()) return false

        val tokens = trimmed.split(',', ';', '\n', ' ', '\t')
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }

        if (tokens.isEmpty()) return true

        for (token in tokens) {
            if (token == "*") return true
            if (token.endsWith("*")) {
                val prefix = token.dropLast(1)
                if (target.startsWith(prefix)) return true
            } else if (target == token) {
                return true
            }
        }
        return false
    }

    /**
     * Evaluates a notification payload against the active AutoCleanConfig.
     * Never throws even when rules contain malformed regexes.
     */
    fun evaluate(payload: NotificationPayload, config: AutoCleanConfig): FilterDecision {
        if (!config.masterEnabled) {
            return FilterDecision.ALLOW
        }

        // Never filter AutoClean itself
        if (payload.packageName.equals("io.github.autoclean", ignoreCase = true)) {
            return FilterDecision.ALLOW
        }

        // 1. Evaluate built-in 1-tap system nag cleaners
        matchSystemNag(payload, config)?.let { nag ->
            return FilterDecision(
                action = FilterAction.DROP,
                reason = "系统降噪：隐藏「${nag.displayName}」",
                matchedNag = nag
            )
        }

        // 2. Evaluate user-defined custom keyword & regex rules in order
        if (config.customRules.isEmpty()) {
            return FilterDecision.ALLOW
        }

        val corpus = payload.searchableCorpus(MAX_SEARCH_CHARS)
        if (corpus.isEmpty()) {
            return FilterDecision.ALLOW
        }

        for (rule in config.customRules) {
            if (!rule.enabled) continue
            if (rule.pattern.isBlank()) continue
            if (!matchesPackageFilter(payload.packageName, rule.packageFilter)) continue

            val matched = when (rule.matchMode) {
                MatchMode.KEYWORD -> corpus.contains(rule.pattern.trim(), ignoreCase = true)
                MatchMode.REGEX -> safeRegexFind(rule.pattern, corpus)
            }

            if (matched) {
                val modeTag = rule.matchMode.displayLabel
                return FilterDecision(
                    action = rule.action,
                    reason = "自定义规则「${rule.name}」($modeTag·${rule.action.displayLabel})",
                    matchedRuleId = rule.id,
                    matchedRuleName = rule.name
                )
            }
        }

        return FilterDecision.ALLOW
    }

    private fun safeRegexFind(rawPattern: String, input: String): Boolean {
        val pattern = compileRegexSafely(rawPattern) ?: return false
        return try {
            pattern.matcher(input).find()
        } catch (_: Throwable) {
            false
        }
    }

    internal fun matchSystemNag(payload: NotificationPayload, config: AutoCleanConfig): SystemNagType? {
        val pkg = payload.packageName.trim().lowercase(Locale.ROOT)
        val channel = payload.channelId.trim().lowercase(Locale.ROOT)
        val tag = payload.tag?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val corpusLower = payload.searchableCorpus(MAX_SEARCH_CHARS).lowercase(Locale.ROOT)

        if (config.hideUsbDebugging && isUsbDebuggingNag(pkg, payload.id, channel, tag, corpusLower)) {
            return SystemNagType.USB_DEBUGGING
        }
        if (config.hideImeSwitcher && isImeSwitcherNag(pkg, payload.id, channel, tag, corpusLower)) {
            return SystemNagType.IME_SWITCHER
        }
        if (config.hideVpnActive && isVpnActiveNag(pkg, payload.id, channel, tag, corpusLower)) {
            return SystemNagType.VPN_ACTIVE
        }
        if (config.hideBackgroundOverlay && isBackgroundOverlayNag(pkg, payload.id, channel, tag, corpusLower)) {
            return SystemNagType.BACKGROUND_OVERLAY
        }
        if (config.hideSystemUpdate && isSystemUpdateNag(pkg, channel, tag, corpusLower)) {
            return SystemNagType.SYSTEM_UPDATE
        }
        return null
    }

    private fun isUsbDebuggingNag(
        pkg: String,
        id: Int,
        channel: String,
        tag: String,
        corpusLower: String
    ): Boolean {
        if (pkg !in USB_PACKAGES) return false
        if ((pkg == "android" || pkg == "com.android.systemui") &&
            (id == NOTE_ADB_ACTIVE || id == NOTE_ADB_WIFI_ACTIVE)
        ) {
            return true
        }
        if (tag.contains("adb") || tag.contains("usb_debug")) return true
        if (channel == "adb" || channel.contains("usb_debug")) return true
        return USB_DEBUG_KEYWORDS.any { corpusLower.contains(it) }
    }

    private fun isImeSwitcherNag(
        pkg: String,
        id: Int,
        channel: String,
        tag: String,
        corpusLower: String
    ): Boolean {
        if (pkg !in IME_PACKAGES) return false
        if (channel == "virtual_keyboard" || channel == "ime") return true
        if (tag.contains("select_input_method") || tag.contains("ime_switcher")) return true
        if (id == NOTE_SELECT_INPUT_METHOD && (corpusLower.isEmpty() || IME_KEYWORDS.any { corpusLower.contains(it) })) {
            return true
        }
        return IME_KEYWORDS.any { corpusLower.contains(it) }
    }

    private fun isVpnActiveNag(
        pkg: String,
        id: Int,
        channel: String,
        tag: String,
        corpusLower: String
    ): Boolean {
        if (pkg !in VPN_PACKAGES) return false
        if (channel == "vpn") return true
        if (pkg == "android" && id == NOTE_VPN_STATUS) return true
        if (tag.contains("vpn")) return true
        return VPN_KEYWORDS.any { corpusLower.contains(it) }
    }

    private fun isBackgroundOverlayNag(
        pkg: String,
        id: Int,
        channel: String,
        tag: String,
        corpusLower: String
    ): Boolean {
        if (pkg !in BG_OVERLAY_PACKAGES) return false
        if (channel == "foreground_service" || channel == "system_alert_window" || channel == "running_in_background") {
            return true
        }
        if (pkg == "android" && id == NOTE_FOREGROUND_SERVICES) return true
        if (tag.contains("foreground_service") ||
            tag.contains("display_over_other_apps") ||
            tag.contains("running_in_background")
        ) {
            return true
        }
        return BG_OVERLAY_KEYWORDS.any { corpusLower.contains(it) }
    }

    private fun isSystemUpdateNag(
        pkg: String,
        channel: String,
        tag: String,
        corpusLower: String
    ): Boolean {
        if (pkg in OTA_DEDICATED_PACKAGES) {
            if (channel.contains("ota") || channel.contains("update")) return true
            if (tag.contains("ota") || tag.contains("update")) return true
            if (OTA_GENERAL_KEYWORDS.any { corpusLower.contains(it) }) return true
            if (corpusLower.contains("coloros") || corpusLower.contains("oxygenos") || corpusLower.contains("新版本")) {
                return true
            }
            return false
        }
        if (pkg in OTA_SECONDARY_PACKAGES) {
            if (channel.contains("system_update") || channel.contains("software_update") || channel.contains("ota_update")) {
                return true
            }
            if (tag.contains("system_update") || tag.contains("ota_update")) return true
            return OTA_STRICT_KEYWORDS.any { corpusLower.contains(it) }
        }
        return false
    }
}
