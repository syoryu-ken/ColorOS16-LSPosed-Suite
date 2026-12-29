package io.github.colorosnova.model.lockzen

import android.content.SharedPreferences

object ConfigMapper {

    fun fromPreferences(prefs: SharedPreferences?): LockZenConfig {
        if (prefs == null) return LockZenConfig()
        return LockZenConfig(
            moduleEnabled = prefs.getBoolean(LockZenPrefKeys.KEY_MODULE_ENABLED, true),
            quoteEnabled = prefs.getBoolean(LockZenPrefKeys.KEY_QUOTE_ENABLED, true),
            quoteCategory = QuoteCategory.fromKey(prefs.getString(LockZenPrefKeys.KEY_QUOTE_CATEGORY, null)),
            rotationPolicy = RotationPolicy.fromKey(prefs.getString(LockZenPrefKeys.KEY_ROTATION_POLICY, null)),
            cardStyle = CardStyle.fromKey(prefs.getString(LockZenPrefKeys.KEY_CARD_STYLE, null)),
            badgeStyle = BadgeStyle.fromKey(prefs.getString(LockZenPrefKeys.KEY_BADGE_STYLE, null)),
            quoteFontSizeSp = prefs.getFloat(
                LockZenPrefKeys.KEY_QUOTE_FONT_SIZE_SP,
                ClampRules.DEFAULT_FONT_SIZE_SP
            ),
            quoteLetterSpacing = prefs.getFloat(
                LockZenPrefKeys.KEY_QUOTE_LETTER_SPACING,
                ClampRules.DEFAULT_LETTER_SPACING
            ),
            quoteOpacity = prefs.getInt(
                LockZenPrefKeys.KEY_QUOTE_OPACITY,
                ClampRules.DEFAULT_QUOTE_OPACITY
            ),
            quoteYOffsetDp = prefs.getInt(
                LockZenPrefKeys.KEY_QUOTE_Y_OFFSET_DP,
                ClampRules.DEFAULT_Y_OFFSET_DP
            ),
            customQuotesRaw = prefs.getString(LockZenPrefKeys.KEY_CUSTOM_QUOTES, "") ?: "",
            clockGradientEnabled = prefs.getBoolean(LockZenPrefKeys.KEY_CLOCK_GRADIENT_ENABLED, true),
            clockGradientPreset = ClockGradientPreset.fromKey(
                prefs.getString(LockZenPrefKeys.KEY_CLOCK_GRADIENT_PRESET, null)
            ),
            clockScalePercent = prefs.getInt(
                LockZenPrefKeys.KEY_CLOCK_SCALE_PERCENT,
                ClampRules.DEFAULT_CLOCK_SCALE_PERCENT
            ),
            clockOpacity = prefs.getInt(
                LockZenPrefKeys.KEY_CLOCK_OPACITY,
                ClampRules.DEFAULT_CLOCK_OPACITY
            ),
            hideCarrier = prefs.getBoolean(LockZenPrefKeys.KEY_HIDE_CARRIER, false),
            hideIndication = prefs.getBoolean(LockZenPrefKeys.KEY_HIDE_INDICATION, false),
            shortcutOpacity = prefs.getInt(
                LockZenPrefKeys.KEY_SHORTCUT_OPACITY,
                ClampRules.DEFAULT_SHORTCUT_OPACITY
            )
        ).sanitized()
    }

    fun writeToPreferences(prefs: SharedPreferences, config: LockZenConfig): Boolean {
        val safe = config.sanitized()
        return prefs.edit()
            .putBoolean(LockZenPrefKeys.KEY_MODULE_ENABLED, safe.moduleEnabled)
            .putBoolean(LockZenPrefKeys.KEY_QUOTE_ENABLED, safe.quoteEnabled)
            .putString(LockZenPrefKeys.KEY_QUOTE_CATEGORY, safe.quoteCategory.key)
            .putString(LockZenPrefKeys.KEY_ROTATION_POLICY, safe.rotationPolicy.key)
            .putString(LockZenPrefKeys.KEY_CARD_STYLE, safe.cardStyle.key)
            .putString(LockZenPrefKeys.KEY_BADGE_STYLE, safe.badgeStyle.key)
            .putFloat(LockZenPrefKeys.KEY_QUOTE_FONT_SIZE_SP, safe.quoteFontSizeSp)
            .putFloat(LockZenPrefKeys.KEY_QUOTE_LETTER_SPACING, safe.quoteLetterSpacing)
            .putInt(LockZenPrefKeys.KEY_QUOTE_OPACITY, safe.quoteOpacity)
            .putInt(LockZenPrefKeys.KEY_QUOTE_Y_OFFSET_DP, safe.quoteYOffsetDp)
            .putString(LockZenPrefKeys.KEY_CUSTOM_QUOTES, safe.customQuotesRaw)
            .putBoolean(LockZenPrefKeys.KEY_CLOCK_GRADIENT_ENABLED, safe.clockGradientEnabled)
            .putString(LockZenPrefKeys.KEY_CLOCK_GRADIENT_PRESET, safe.clockGradientPreset.key)
            .putInt(LockZenPrefKeys.KEY_CLOCK_SCALE_PERCENT, safe.clockScalePercent)
            .putInt(LockZenPrefKeys.KEY_CLOCK_OPACITY, safe.clockOpacity)
            .putBoolean(LockZenPrefKeys.KEY_HIDE_CARRIER, safe.hideCarrier)
            .putBoolean(LockZenPrefKeys.KEY_HIDE_INDICATION, safe.hideIndication)
            .putInt(LockZenPrefKeys.KEY_SHORTCUT_OPACITY, safe.shortcutOpacity)
            .commit()
    }
}
