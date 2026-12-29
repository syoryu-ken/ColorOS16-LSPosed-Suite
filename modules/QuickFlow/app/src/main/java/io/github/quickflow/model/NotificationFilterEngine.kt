package io.github.quickflow.model

import java.util.Locale

/**
 * Pure JVM notification evaluation engine for Pillar 5: Zen Notification Filtering.
 */
object NotificationFilterEngine {

    data class NotificationMeta(
        val packageName: String,
        val tag: String? = null,
        val id: Int = 0,
        val channelId: String? = null,
        val category: String? = null,
        val title: String? = null,
        val text: String? = null,
        val subText: String? = null
    )

    data class Decision(
        val blocked: Boolean,
        val reason: String = ""
    ) {
        companion object {
            val ALLOW = Decision(blocked = false)
        }
    }

    private val SYSTEM_NAG_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.oplus.notificationmanager",
        "com.coloros.notificationmanager"
    )

    private val PROTECTED_CATEGORIES = setOf("call", "alarm", "missed_call")
    private const val MAX_REGEX_SCAN_CHARS = 512

    sealed class KeywordRule(val raw: String) {
        class Literal(raw: String, val lower: String) : KeywordRule(raw)
        class Pattern(raw: String, val regex: Regex) : KeywordRule(raw)
    }

    fun parseKeywords(rawRules: String?): List<String> {
        if (rawRules.isNullOrBlank()) return emptyList()
        val result = ArrayList<String>()
        for (line in rawRules.lines()) {
            val trimmedLine = line.trim()
            if (trimmedLine.isEmpty() || trimmedLine.startsWith("#")) continue
            for (part in splitRespectingRegexDelimiters(trimmedLine)) {
                val kw = part.trim()
                if (kw.isNotEmpty()) {
                    result.add(kw)
                }
            }
        }
        return result
    }

    fun compileKeywordRules(rawRules: String?): List<KeywordRule> {
        val tokens = parseKeywords(rawRules)
        if (tokens.isEmpty()) return emptyList()
        val compiled = ArrayList<KeywordRule>(tokens.size)
        for (kw in tokens) {
            if (kw.length >= 3 && kw.startsWith("/") && kw.endsWith("/")) {
                val pattern = kw.substring(1, kw.length - 1)
                if (pattern.isNotEmpty()) {
                    val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
                    if (regex != null) {
                        compiled.add(KeywordRule.Pattern(kw, regex))
                    }
                    // Malformed /.../ regex is safely skipped rather than crashing system_server
                }
            } else {
                compiled.add(KeywordRule.Literal(kw, kw.lowercase(Locale.ROOT)))
            }
        }
        return compiled
    }

    private fun splitRespectingRegexDelimiters(line: String): List<String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        var inRegex = false
        var escaped = false

        for (i in line.indices) {
            val ch = line[i]
            if (inRegex) {
                current.append(ch)
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '/') {
                    inRegex = false
                }
            } else {
                if (ch == ',' || ch == '，' || ch == ';' || ch == '；') {
                    parts.add(current.toString())
                    current.setLength(0)
                } else {
                    if (ch == '/' && current.isBlank() && hasClosingSlash(line, i + 1)) {
                        inRegex = true
                    }
                    current.append(ch)
                }
            }
        }
        if (current.isNotEmpty()) {
            parts.add(current.toString())
        }
        return parts
    }

    private fun hasClosingSlash(line: String, startIdx: Int): Boolean {
        var escaped = false
        for (i in startIdx until line.length) {
            val ch = line[i]
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '/') {
                return true
            }
        }
        return false
    }

    fun evaluate(meta: NotificationMeta, settings: QuickFlowSettings): Decision {
        if (!settings.masterEnabled) return Decision.ALLOW

        // Never drop phone calls, missed calls, or alarms
        val catLower = meta.category?.lowercase(Locale.ROOT)
        if (catLower != null && catLower in PROTECTED_CATEGORIES) {
            return Decision.ALLOW
        }

        val combinedText = buildString {
            if (!meta.title.isNullOrBlank()) append(meta.title).append(' ')
            if (!meta.text.isNullOrBlank()) append(meta.text).append(' ')
            if (!meta.subText.isNullOrBlank()) append(meta.subText)
        }.trim()
        val combinedLower = combinedText.lowercase(Locale.ROOT)
        val channelLower = meta.channelId?.lowercase(Locale.ROOT) ?: ""
        val tagLower = meta.tag?.lowercase(Locale.ROOT) ?: ""
        val isSystemNagSource = meta.packageName in SYSTEM_NAG_PACKAGES

        // 1. Hide USB / Wireless Debugging nag
        if (settings.notifHideAdbEnabled && isSystemNagSource) {
            if (isAdbDebuggingNag(channelLower, tagLower, combinedLower)) {
                return Decision(blocked = true, reason = "USB调试提醒")
            }
        }

        // 2. Hide Select Input Method persistent notification
        if (settings.notifHideImeEnabled && isSystemNagSource) {
            if (isImeSelectorNag(channelLower, tagLower, combinedLower)) {
                return Decision(blocked = true, reason = "输入法切换提醒")
            }
        }

        // 3. Hide "App running in background / displaying over other apps" system nag
        if (settings.notifHideBgOverlayEnabled && isSystemNagSource) {
            if (isBackgroundOrOverlayNag(channelLower, tagLower, combinedLower)) {
                return Decision(blocked = true, reason = "后台/悬浮窗系统提醒")
            }
        }

        // 4. Custom user keyword & safe /regex/ rules (never filter our own app's caffeine notification)
        if (settings.notifKeywordFilterEnabled &&
            meta.packageName != "io.github.quickflow" &&
            combinedLower.isNotEmpty()
        ) {
            val rules = settings.parsedNotifRules
            val regexInput by lazy(LazyThreadSafetyMode.NONE) {
                if (combinedText.length > MAX_REGEX_SCAN_CHARS) {
                    combinedText.substring(0, MAX_REGEX_SCAN_CHARS)
                } else {
                    combinedText
                }
            }
            for (rule in rules) {
                when (rule) {
                    is KeywordRule.Literal -> {
                        if (combinedLower.contains(rule.lower)) {
                            return Decision(blocked = true, reason = "关键词:${rule.raw}")
                        }
                    }
                    is KeywordRule.Pattern -> {
                        val matched = runCatching { rule.regex.containsMatchIn(regexInput) }.getOrDefault(false)
                        if (matched) {
                            return Decision(blocked = true, reason = "正则:${rule.raw}")
                        }
                    }
                }
            }
        }

        return Decision.ALLOW
    }

    private fun isAdbDebuggingNag(channelLower: String, tagLower: String, textLower: String): Boolean {
        if (tagLower.contains("adb") && (textLower.contains("usb") || textLower.contains("调试") || textLower.contains("debug"))) {
            return true
        }
        val mentionsDebug = textLower.contains("usb 调试") ||
            textLower.contains("usb调试") ||
            textLower.contains("usb debugging") ||
            textLower.contains("无线调试") ||
            textLower.contains("wireless debugging")
        if (mentionsDebug) return true
        if ((channelLower == "developer" || channelLower == "developer_important") &&
            (textLower.contains("adb") || textLower.contains("debugging") || textLower.contains("调试"))
        ) {
            return true
        }
        return false
    }

    private fun isImeSelectorNag(channelLower: String, tagLower: String, textLower: String): Boolean {
        if (channelLower == "virtual_keyboard" || tagLower.contains("select_input_method")) {
            return true
        }
        return textLower.contains("选择输入法") ||
            textLower.contains("更改键盘") ||
            textLower.contains("choose input method") ||
            textLower.contains("select keyboard") ||
            textLower.contains("change keyboard")
    }

    private fun isBackgroundOrOverlayNag(channelLower: String, tagLower: String, textLower: String): Boolean {
        if (channelLower == "foreground_service" || tagLower.contains("alert_window")) {
            return true
        }
        val isOverlayText = textLower.contains("显示在其他应用上层") ||
            textLower.contains("覆盖在其他应用上层") ||
            textLower.contains("正在其他应用上层显示") ||
            textLower.contains("displaying over other apps") ||
            textLower.contains("draw over other apps")
        val isBgText = textLower.contains("正在后台运行") ||
            textLower.contains("running in the background") ||
            textLower.contains("在后台消耗电量") ||
            textLower.contains("apps are running in the background")
        return isOverlayText || isBgText
    }
}
