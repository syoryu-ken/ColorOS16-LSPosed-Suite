package io.github.lockzen.model

object PrefKeys {
    const val PREF_GROUP = "lockzen_config"
    const val SCOPE_SYSTEMUI = "com.android.systemui"

    const val KEY_MODULE_ENABLED = "module_enabled"

    // Quote Banner
    const val KEY_QUOTE_ENABLED = "quote_enabled"
    const val KEY_QUOTE_CATEGORY = "quote_category"
    const val KEY_ROTATION_POLICY = "rotation_policy"
    const val KEY_CARD_STYLE = "card_style"
    const val KEY_BADGE_STYLE = "badge_style"
    const val KEY_QUOTE_FONT_SIZE_SP = "quote_font_size_sp"
    const val KEY_QUOTE_LETTER_SPACING = "quote_letter_spacing"
    const val KEY_QUOTE_OPACITY = "quote_opacity"
    const val KEY_QUOTE_Y_OFFSET_DP = "quote_y_offset_dp"
    const val KEY_CUSTOM_QUOTES = "custom_quotes"

    // Clock Aesthetics
    const val KEY_CLOCK_GRADIENT_ENABLED = "clock_gradient_enabled"
    const val KEY_CLOCK_GRADIENT_PRESET = "clock_gradient_preset"
    const val KEY_CLOCK_SCALE_PERCENT = "clock_scale_percent"
    const val KEY_CLOCK_OPACITY = "clock_opacity"

    // Declutter
    const val KEY_HIDE_CARRIER = "hide_carrier"
    const val KEY_HIDE_INDICATION = "hide_indication"
    const val KEY_SHORTCUT_OPACITY = "shortcut_opacity"

    // App / Misc
    const val KEY_HIDE_LAUNCHER_ICON = "hide_launcher_icon"
}

enum class QuoteCategory(val key: String, val displayName: String) {
    POETRY("poetry", "古诗词"),
    ZEN("zen", "禅意短句"),
    PHILOSOPHY("philosophy", "英文格言"),
    CUSTOM("custom", "自定义"),
    MIXED("mixed", "全部混合");

    companion object {
        fun fromKey(key: String?): QuoteCategory =
            entries.firstOrNull { it.key == key } ?: POETRY
    }
}

enum class RotationPolicy(val key: String, val displayName: String, val description: String) {
    SCREEN_ON("screen_on", "每次亮屏", "每次点亮屏幕自动轮换新一句"),
    HOURLY("hourly", "按小时轮换", "每个整点静默切换下一句"),
    DAILY("daily", "每日一句", "同一天保持同一句沉静相伴"),
    FIXED_FIRST("fixed_first", "固定首句", "固定显示自定义首句或当前语录首句");

    companion object {
        fun fromKey(key: String?): RotationPolicy =
            entries.firstOrNull { it.key == key } ?: SCREEN_ON
    }
}

enum class CardStyle(val key: String, val displayName: String) {
    MINIMAL_TEXT("minimal_text", "极简纯字"),
    FROSTED_PILL("frosted_pill", "毛玻璃胶囊"),
    POETRY_NOTE("poetry_note", "细线诗笺");

    companion object {
        fun fromKey(key: String?): CardStyle =
            entries.firstOrNull { it.key == key } ?: FROSTED_PILL
    }
}

enum class BadgeStyle(val key: String, val displayName: String) {
    DIVIDER("divider", "星纹 ── ✦ ──"),
    DATE_WEEKDAY("date_weekday", "日期星期"),
    NONE("none", "不显示");

    companion object {
        fun fromKey(key: String?): BadgeStyle =
            entries.firstOrNull { it.key == key } ?: DIVIDER
    }
}

enum class ClockGradientPreset(
    val key: String,
    val displayName: String,
    val startColor: Int,
    val midColor: Int,
    val endColor: Int,
    val shadowColor: Int,
    val isPureWhiteShadow: Boolean = false
) {
    MORNING_GOLD(
        key = "morning_gold",
        displayName = "晨曦暖金",
        startColor = 0xFFFFF5D6.toInt(),
        midColor = 0xFFFFD37A.toInt(),
        endColor = 0xFFF29E52.toInt(),
        shadowColor = 0x88321A00.toInt()
    ),
    GLACIER_BLUE(
        key = "glacier_blue",
        displayName = "冰川极蓝",
        startColor = 0xFFECF9FF.toInt(),
        midColor = 0xFF8FD9FF.toInt(),
        endColor = 0xFF4D94FF.toInt(),
        shadowColor = 0x88082342.toInt()
    ),
    AURORA_VIOLET(
        key = "aurora_violet",
        displayName = "极光紫粉",
        startColor = 0xFFFFE6F7.toInt(),
        midColor = 0xFFD99BFF.toInt(),
        endColor = 0xFF8C7AFF.toInt(),
        shadowColor = 0x88240D3A.toInt()
    ),
    JADE_GREEN(
        key = "jade_green",
        displayName = "青玉翠绿",
        startColor = 0xFFE8FFF6.toInt(),
        midColor = 0xFF7BE8BE.toInt(),
        endColor = 0xFF33B596.toInt(),
        shadowColor = 0x88062E24.toInt()
    ),
    PURE_WHITE_SHADOW(
        key = "pure_white_shadow",
        displayName = "纯白柔影",
        startColor = 0xFFFFFFFF.toInt(),
        midColor = 0xFFF4F7FB.toInt(),
        endColor = 0xFFE6ECF5.toInt(),
        shadowColor = 0xB3000000.toInt(),
        isPureWhiteShadow = true
    );

    fun colorsArray(): IntArray = intArrayOf(startColor, midColor, endColor)

    companion object {
        fun fromKey(key: String?): ClockGradientPreset =
            entries.firstOrNull { it.key == key } ?: MORNING_GOLD
    }
}

object ClampRules {
    const val MIN_FONT_SIZE_SP = 11f
    const val MAX_FONT_SIZE_SP = 20f
    const val DEFAULT_FONT_SIZE_SP = 14f

    const val MIN_LETTER_SPACING = 0.00f
    const val MAX_LETTER_SPACING = 0.30f
    const val DEFAULT_LETTER_SPACING = 0.08f

    const val MIN_QUOTE_OPACITY = 30
    const val MAX_QUOTE_OPACITY = 100
    const val DEFAULT_QUOTE_OPACITY = 92

    const val MIN_Y_OFFSET_DP = -180
    const val MAX_Y_OFFSET_DP = 180
    const val DEFAULT_Y_OFFSET_DP = 0

    const val MIN_CLOCK_SCALE_PERCENT = 80
    const val MAX_CLOCK_SCALE_PERCENT = 125
    const val DEFAULT_CLOCK_SCALE_PERCENT = 100

    const val MIN_CLOCK_OPACITY = 40
    const val MAX_CLOCK_OPACITY = 100
    const val DEFAULT_CLOCK_OPACITY = 100

    const val MIN_SHORTCUT_OPACITY = 0
    const val MAX_SHORTCUT_OPACITY = 100
    const val DEFAULT_SHORTCUT_OPACITY = 100

    fun clampFontSizeSp(value: Float): Float =
        if (value.isNaN()) DEFAULT_FONT_SIZE_SP else value.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP)

    fun clampLetterSpacing(value: Float): Float =
        if (value.isNaN()) DEFAULT_LETTER_SPACING else value.coerceIn(MIN_LETTER_SPACING, MAX_LETTER_SPACING)

    fun clampQuoteOpacity(value: Int): Int = value.coerceIn(MIN_QUOTE_OPACITY, MAX_QUOTE_OPACITY)

    fun clampYOffsetDp(value: Int): Int = value.coerceIn(MIN_Y_OFFSET_DP, MAX_Y_OFFSET_DP)

    fun clampClockScalePercent(value: Int): Int =
        value.coerceIn(MIN_CLOCK_SCALE_PERCENT, MAX_CLOCK_SCALE_PERCENT)

    fun clampClockOpacity(value: Int): Int = value.coerceIn(MIN_CLOCK_OPACITY, MAX_CLOCK_OPACITY)

    fun clampShortcutOpacity(value: Int): Int =
        value.coerceIn(MIN_SHORTCUT_OPACITY, MAX_SHORTCUT_OPACITY)
}

data class LockZenConfig(
    val moduleEnabled: Boolean = true,
    val quoteEnabled: Boolean = true,
    val quoteCategory: QuoteCategory = QuoteCategory.POETRY,
    val rotationPolicy: RotationPolicy = RotationPolicy.SCREEN_ON,
    val cardStyle: CardStyle = CardStyle.FROSTED_PILL,
    val badgeStyle: BadgeStyle = BadgeStyle.DIVIDER,
    val quoteFontSizeSp: Float = ClampRules.DEFAULT_FONT_SIZE_SP,
    val quoteLetterSpacing: Float = ClampRules.DEFAULT_LETTER_SPACING,
    val quoteOpacity: Int = ClampRules.DEFAULT_QUOTE_OPACITY,
    val quoteYOffsetDp: Int = ClampRules.DEFAULT_Y_OFFSET_DP,
    val customQuotesRaw: String = "",
    val clockGradientEnabled: Boolean = true,
    val clockGradientPreset: ClockGradientPreset = ClockGradientPreset.MORNING_GOLD,
    val clockScalePercent: Int = ClampRules.DEFAULT_CLOCK_SCALE_PERCENT,
    val clockOpacity: Int = ClampRules.DEFAULT_CLOCK_OPACITY,
    val hideCarrier: Boolean = false,
    val hideIndication: Boolean = false,
    val shortcutOpacity: Int = ClampRules.DEFAULT_SHORTCUT_OPACITY
) {
    fun sanitized(): LockZenConfig = copy(
        quoteFontSizeSp = ClampRules.clampFontSizeSp(quoteFontSizeSp),
        quoteLetterSpacing = ClampRules.clampLetterSpacing(quoteLetterSpacing),
        quoteOpacity = ClampRules.clampQuoteOpacity(quoteOpacity),
        quoteYOffsetDp = ClampRules.clampYOffsetDp(quoteYOffsetDp),
        clockScalePercent = ClampRules.clampClockScalePercent(clockScalePercent),
        clockOpacity = ClampRules.clampClockOpacity(clockOpacity),
        shortcutOpacity = ClampRules.clampShortcutOpacity(shortcutOpacity)
    )
}
