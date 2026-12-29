package io.github.colorosnova.model.liquidnav

import android.content.SharedPreferences
import io.github.colorosnova.core.NovaScopes

object LiquidNavPrefKeys {
    const val PREF_GROUP = NovaScopes.PREF_LIQUIDNAV
    const val TARGET_PACKAGE = NovaScopes.SCOPE_SYSTEMUI

    const val ENABLED = "enabled"
    const val STYLE = "style"
    const val WIDTH_DP = "width_dp"
    const val THICKNESS_DP = "thickness_dp"
    const val BOTTOM_OFFSET_DP = "bottom_offset_dp"
    const val CORNER_STYLE = "corner_style"
    const val OPACITY_PERCENT = "opacity_percent"
    const val MUSIC_RHYTHM_ENABLED = "music_rhythm_enabled"
    const val MUSIC_SENSITIVITY = "music_sensitivity"
    const val TOUCH_GLOW_ENABLED = "touch_glow_enabled"
    const val OLED_BURN_IN_PROTECTION = "oled_burn_in_protection"
    const val HIDE_IN_LANDSCAPE = "hide_in_landscape"
}

enum class PillStyle(
    val key: String,
    val displayName: String,
    val subtitle: String,
    val animatedFlow: Boolean
) {
    AUTO("auto", "极简自适应", "随应用深浅底色无感切换", false),
    AURORA("aurora", "极光流光", "青蓝紫液态极光缓慢流动", true),
    GLACIER("glacier", "冰川青蓝", "通透冷冽冰川质感渐变", false),
    CYBER("cyber", "赛博霓虹", "霓虹品红与电光青流动撞色", true),
    AMBER("amber", "琥珀流金", "温润鎏金渐变与微光流转", true),
    STEALTH("stealth", "隐形沉浸", "完全隐形并完整保留手势", false);

    companion object {
        fun fromKey(key: String?): PillStyle =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

enum class CornerStyle(
    val key: String,
    val displayName: String
) {
    CAPSULE("capsule", "全胶囊圆角"),
    ROUNDED("rounded", "微圆角光条");

    companion object {
        fun fromKey(key: String?): CornerStyle =
            entries.firstOrNull { it.key == key } ?: CAPSULE
    }
}

data class LiquidNavConfig(
    val enabled: Boolean = true,
    val style: PillStyle = PillStyle.AUTO,
    val widthDp: Float = DEFAULT_WIDTH_DP,
    val thicknessDp: Float = DEFAULT_THICKNESS_DP,
    val bottomOffsetDp: Float = DEFAULT_BOTTOM_OFFSET_DP,
    val cornerStyle: CornerStyle = CornerStyle.CAPSULE,
    val opacityPercent: Int = DEFAULT_OPACITY_PERCENT,
    val musicRhythmEnabled: Boolean = true,
    val musicSensitivity: Int = DEFAULT_MUSIC_SENSITIVITY,
    val touchGlowEnabled: Boolean = true,
    val oledBurnInProtection: Boolean = true,
    val hideInLandscape: Boolean = true
) {
    fun sanitized(): LiquidNavConfig = copy(
        widthDp = widthDp.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP),
        thicknessDp = thicknessDp.coerceIn(MIN_THICKNESS_DP, MAX_THICKNESS_DP),
        bottomOffsetDp = bottomOffsetDp.coerceIn(MIN_BOTTOM_OFFSET_DP, MAX_BOTTOM_OFFSET_DP),
        opacityPercent = opacityPercent.coerceIn(MIN_OPACITY_PERCENT, MAX_OPACITY_PERCENT),
        musicSensitivity = musicSensitivity.coerceIn(MIN_MUSIC_SENSITIVITY, MAX_MUSIC_SENSITIVITY)
    )

    fun isEffectivelyInvisible(): Boolean =
        style == PillStyle.STEALTH || opacityPercent <= 0

    fun writeToEditor(editor: SharedPreferences.Editor): SharedPreferences.Editor {
        val clean = sanitized()
        return editor
            .putBoolean(LiquidNavPrefKeys.ENABLED, clean.enabled)
            .putString(LiquidNavPrefKeys.STYLE, clean.style.key)
            .putFloat(LiquidNavPrefKeys.WIDTH_DP, clean.widthDp)
            .putFloat(LiquidNavPrefKeys.THICKNESS_DP, clean.thicknessDp)
            .putFloat(LiquidNavPrefKeys.BOTTOM_OFFSET_DP, clean.bottomOffsetDp)
            .putString(LiquidNavPrefKeys.CORNER_STYLE, clean.cornerStyle.key)
            .putInt(LiquidNavPrefKeys.OPACITY_PERCENT, clean.opacityPercent)
            .putBoolean(LiquidNavPrefKeys.MUSIC_RHYTHM_ENABLED, clean.musicRhythmEnabled)
            .putInt(LiquidNavPrefKeys.MUSIC_SENSITIVITY, clean.musicSensitivity)
            .putBoolean(LiquidNavPrefKeys.TOUCH_GLOW_ENABLED, clean.touchGlowEnabled)
            .putBoolean(LiquidNavPrefKeys.OLED_BURN_IN_PROTECTION, clean.oledBurnInProtection)
            .putBoolean(LiquidNavPrefKeys.HIDE_IN_LANDSCAPE, clean.hideInLandscape)
    }

    companion object {
        const val MIN_WIDTH_DP = 60f
        const val MAX_WIDTH_DP = 220f
        const val DEFAULT_WIDTH_DP = 136f

        const val MIN_THICKNESS_DP = 2f
        const val MAX_THICKNESS_DP = 9f
        const val DEFAULT_THICKNESS_DP = 4.5f

        const val MIN_BOTTOM_OFFSET_DP = 2f
        const val MAX_BOTTOM_OFFSET_DP = 20f
        const val DEFAULT_BOTTOM_OFFSET_DP = 8f

        const val MIN_OPACITY_PERCENT = 0
        const val MAX_OPACITY_PERCENT = 100
        const val DEFAULT_OPACITY_PERCENT = 92

        const val MIN_MUSIC_SENSITIVITY = 10
        const val MAX_MUSIC_SENSITIVITY = 100
        const val DEFAULT_MUSIC_SENSITIVITY = 65

        val DEFAULT = LiquidNavConfig()

        fun fromPreferences(prefs: SharedPreferences?): LiquidNavConfig {
            if (prefs == null) return DEFAULT
            return LiquidNavConfig(
                enabled = prefs.getBoolean(LiquidNavPrefKeys.ENABLED, DEFAULT.enabled),
                style = PillStyle.fromKey(prefs.getString(LiquidNavPrefKeys.STYLE, DEFAULT.style.key)),
                widthDp = prefs.getFloat(LiquidNavPrefKeys.WIDTH_DP, DEFAULT.widthDp),
                thicknessDp = prefs.getFloat(LiquidNavPrefKeys.THICKNESS_DP, DEFAULT.thicknessDp),
                bottomOffsetDp = prefs.getFloat(LiquidNavPrefKeys.BOTTOM_OFFSET_DP, DEFAULT.bottomOffsetDp),
                cornerStyle = CornerStyle.fromKey(
                    prefs.getString(LiquidNavPrefKeys.CORNER_STYLE, DEFAULT.cornerStyle.key)
                ),
                opacityPercent = prefs.getInt(LiquidNavPrefKeys.OPACITY_PERCENT, DEFAULT.opacityPercent),
                musicRhythmEnabled = prefs.getBoolean(
                    LiquidNavPrefKeys.MUSIC_RHYTHM_ENABLED,
                    DEFAULT.musicRhythmEnabled
                ),
                musicSensitivity = prefs.getInt(
                    LiquidNavPrefKeys.MUSIC_SENSITIVITY,
                    DEFAULT.musicSensitivity
                ),
                touchGlowEnabled = prefs.getBoolean(
                    LiquidNavPrefKeys.TOUCH_GLOW_ENABLED,
                    DEFAULT.touchGlowEnabled
                ),
                oledBurnInProtection = prefs.getBoolean(
                    LiquidNavPrefKeys.OLED_BURN_IN_PROTECTION,
                    DEFAULT.oledBurnInProtection
                ),
                hideInLandscape = prefs.getBoolean(
                    LiquidNavPrefKeys.HIDE_IN_LANDSCAPE,
                    DEFAULT.hideInLandscape
                )
            ).sanitized()
        }
    }
}
