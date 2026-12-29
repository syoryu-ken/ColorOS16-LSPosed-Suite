package io.github.lockzen.model

import android.content.SharedPreferences

/**
 * Bidirectional mapper between [SharedPreferences] (RemotePreferences or local fallback) and [LockZenConfig].
 */
object ConfigMapper {

    fun fromPreferences(prefs: SharedPreferences?): LockZenConfig {
        if (prefs == null) return LockZenConfig()
        return LockZenConfig(
            moduleEnabled = prefs.getBoolean(PrefKeys.KEY_MODULE_ENABLED, true),
            quoteEnabled = prefs.getBoolean(PrefKeys.KEY_QUOTE_ENABLED, true),
            quoteCategory = QuoteCategory.fromKey(prefs.getString(PrefKeys.KEY_QUOTE_CATEGORY, null)),
            rotationPolicy = RotationPolicy.fromKey(prefs.getString(PrefKeys.KEY_ROTATION_POLICY, null)),
            cardStyle = CardStyle.fromKey(prefs.getString(PrefKeys.KEY_CARD_STYLE, null)),
            badgeStyle = BadgeStyle.fromKey(prefs.getString(PrefKeys.KEY_BADGE_STYLE, null)),
            quoteFontSizeSp = prefs.getFloat(
                PrefKeys.KEY_QUOTE_FONT_SIZE_SP,
                ClampRules.DEFAULT_FONT_SIZE_SP
            ),
            quoteLetterSpacing = prefs.getFloat(
                PrefKeys.KEY_QUOTE_LETTER_SPACING,
                ClampRules.DEFAULT_LETTER_SPACING
            ),
            quoteOpacity = prefs.getInt(
                PrefKeys.KEY_QUOTE_OPACITY,
                ClampRules.DEFAULT_QUOTE_OPACITY
            ),
            quoteYOffsetDp = prefs.getInt(
                PrefKeys.KEY_QUOTE_Y_OFFSET_DP,
                ClampRules.DEFAULT_Y_OFFSET_DP
            ),
            customQuotesRaw = prefs.getString(PrefKeys.KEY_CUSTOM_QUOTES, "") ?: "",
            clockGradientEnabled = prefs.getBoolean(PrefKeys.KEY_CLOCK_GRADIENT_ENABLED, true),
            clockGradientPreset = ClockGradientPreset.fromKey(
                prefs.getString(PrefKeys.KEY_CLOCK_GRADIENT_PRESET, null)
            ),
            clockScalePercent = prefs.getInt(
                PrefKeys.KEY_CLOCK_SCALE_PERCENT,
                ClampRules.DEFAULT_CLOCK_SCALE_PERCENT
            ),
            clockOpacity = prefs.getInt(
                PrefKeys.KEY_CLOCK_OPACITY,
                ClampRules.DEFAULT_CLOCK_OPACITY
            ),
            hideCarrier = prefs.getBoolean(PrefKeys.KEY_HIDE_CARRIER, false),
            hideIndication = prefs.getBoolean(PrefKeys.KEY_HIDE_INDICATION, false),
            shortcutOpacity = prefs.getInt(
                PrefKeys.KEY_SHORTCUT_OPACITY,
                ClampRules.DEFAULT_SHORTCUT_OPACITY
            )
        ).sanitized()
    }

    fun writeToPreferences(prefs: SharedPreferences, config: LockZenConfig): Boolean {
        val safe = config.sanitized()
        return prefs.edit()
            .putBoolean(PrefKeys.KEY_MODULE_ENABLED, safe.moduleEnabled)
            .putBoolean(PrefKeys.KEY_QUOTE_ENABLED, safe.quoteEnabled)
            .putString(PrefKeys.KEY_QUOTE_CATEGORY, safe.quoteCategory.key)
            .putString(PrefKeys.KEY_ROTATION_POLICY, safe.rotationPolicy.key)
            .putString(PrefKeys.KEY_CARD_STYLE, safe.cardStyle.key)
            .putString(PrefKeys.KEY_BADGE_STYLE, safe.badgeStyle.key)
            .putFloat(PrefKeys.KEY_QUOTE_FONT_SIZE_SP, safe.quoteFontSizeSp)
            .putFloat(PrefKeys.KEY_QUOTE_LETTER_SPACING, safe.quoteLetterSpacing)
            .putInt(PrefKeys.KEY_QUOTE_OPACITY, safe.quoteOpacity)
            .putInt(PrefKeys.KEY_QUOTE_Y_OFFSET_DP, safe.quoteYOffsetDp)
            .putString(PrefKeys.KEY_CUSTOM_QUOTES, safe.customQuotesRaw)
            .putBoolean(PrefKeys.KEY_CLOCK_GRADIENT_ENABLED, safe.clockGradientEnabled)
            .putString(PrefKeys.KEY_CLOCK_GRADIENT_PRESET, safe.clockGradientPreset.key)
            .putInt(PrefKeys.KEY_CLOCK_SCALE_PERCENT, safe.clockScalePercent)
            .putInt(PrefKeys.KEY_CLOCK_OPACITY, safe.clockOpacity)
            .putBoolean(PrefKeys.KEY_HIDE_CARRIER, safe.hideCarrier)
            .putBoolean(PrefKeys.KEY_HIDE_INDICATION, safe.hideIndication)
            .putInt(PrefKeys.KEY_SHORTCUT_OPACITY, safe.shortcutOpacity)
            .commit()
    }
}
