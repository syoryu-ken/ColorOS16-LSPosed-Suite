package io.github.aodcraft.model

import android.content.SharedPreferences
import org.json.JSONObject

/**
 * Shared preference keys synchronized between the AodCraft app and com.android.systemui
 * via LSPosed API 102 RemotePreferences("aodcraft_config").
 */
object PrefKeys {
    const val PREF_GROUP = "aodcraft_config"
    const val TARGET_PACKAGE = "com.android.systemui"

    const val MODULE_ENABLED = "module_enabled"
    const val WIDGET_ENABLED = "widget_enabled"
    const val BRIGHTNESS_OVERRIDE_ENABLED = "brightness_override_enabled"
    const val DAY_BRIGHTNESS_PERCENT = "day_brightness_percent"
    const val NIGHT_BRIGHTNESS_PERCENT = "night_brightness_percent"
    const val NIGHT_START_MINUTE = "night_start_minute"
    const val NIGHT_END_MINUTE = "night_end_minute"
    const val AUTO_PAUSE_NIGHT_AOD = "auto_pause_night_aod"
    const val SIGNATURE_TEXT = "signature_text"
    const val SHOW_BATTERY_TEMP = "show_battery_temp"
    const val SHOW_WEEKDAY = "show_weekday"
    const val SHOW_CHARGING_BAR = "show_charging_bar"
    const val PRESERVE_NOTIFICATION_TINT = "preserve_notification_tint"
    const val BURN_IN_PROTECTION_ENABLED = "burn_in_protection_enabled"
    const val PALETTE_KEY = "palette_key"
    const val WIDGET_VERTICAL_BIAS_PERCENT = "widget_vertical_bias_percent"
    const val CONFIG_REVISION = "config_revision"
}

/**
 * Five curated OLED-safe neon/pastel accent palettes designed for pure-black (#000000) panels.
 */
enum class AodPalette(
    val key: String,
    val displayName: String,
    val primaryColor: Int,
    val secondaryColor: Int,
    val glowColor: Int,
    val subtleTextColor: Int
) {
    AURORA_CYAN(
        key = "aurora_cyan",
        displayName = "极光青",
        primaryColor = 0xFF5CE1E6.toInt(),
        secondaryColor = 0xFF38BDF8.toInt(),
        glowColor = 0x445CE1E6,
        subtleTextColor = 0xFFD2F5F7.toInt()
    ),
    NEBULA_VIOLET(
        key = "nebula_violet",
        displayName = "星云紫",
        primaryColor = 0xFFC084FC.toInt(),
        secondaryColor = 0xFFF472B6.toInt(),
        glowColor = 0x44C084FC,
        subtleTextColor = 0xFFEBD9FE.toInt()
    ),
    AMBER_EMBER(
        key = "amber_ember",
        displayName = "琥珀暖光",
        primaryColor = 0xFFFBBF24.toInt(),
        secondaryColor = 0xFFFB923C.toInt(),
        glowColor = 0x44FBBF24,
        subtleTextColor = 0xFFFDEBC2.toInt()
    ),
    SAKURA_MIST(
        key = "sakura_mist",
        displayName = "樱雾粉",
        primaryColor = 0xFFFDA4AF.toInt(),
        secondaryColor = 0xFFF9A8D4.toInt(),
        glowColor = 0x44FDA4AF,
        subtleTextColor = 0xFFFDE0E6.toInt()
    ),
    TITANIUM_WHITE(
        key = "titanium_white",
        displayName = "钛金冷白",
        primaryColor = 0xFFE2E8F0.toInt(),
        secondaryColor = 0xFF94A3B8.toInt(),
        glowColor = 0x38E2E8F0,
        subtleTextColor = 0xFFCBD5E1.toInt()
    );

    companion object {
        fun fromKey(key: String?): AodPalette {
            return entries.firstOrNull { it.key == key } ?: AURORA_CYAN
        }
    }
}

/**
 * Immutable configuration snapshot for AodCraft.
 */
data class AodConfig(
    val moduleEnabled: Boolean = true,
    val widgetEnabled: Boolean = true,
    val brightnessOverrideEnabled: Boolean = true,
    val dayBrightnessPercent: Int = DEFAULT_DAY_BRIGHTNESS,
    val nightBrightnessPercent: Int = DEFAULT_NIGHT_BRIGHTNESS,
    val nightStartMinute: Int = DEFAULT_NIGHT_START_MINUTE,
    val nightEndMinute: Int = DEFAULT_NIGHT_END_MINUTE,
    val autoPauseNightAod: Boolean = false,
    val signatureText: String = DEFAULT_SIGNATURE,
    val showBatteryTemp: Boolean = true,
    val showWeekday: Boolean = true,
    val showChargingBar: Boolean = true,
    val preserveNotificationTint: Boolean = true,
    val burnInProtectionEnabled: Boolean = true,
    val paletteKey: String = AodPalette.AURORA_CYAN.key,
    val widgetVerticalBiasPercent: Int = DEFAULT_VERTICAL_BIAS
) {
    val palette: AodPalette
        get() = AodPalette.fromKey(paletteKey)

    /**
     * Returns a validated copy with all numeric bounds, schedule minutes, palette keys,
     * and signature text safely clamped.
     */
    fun sanitized(): AodConfig {
        val cleanSig = signatureText
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
            .take(MAX_SIGNATURE_LENGTH)

        return copy(
            dayBrightnessPercent = dayBrightnessPercent.coerceIn(MIN_DAY_BRIGHTNESS, MAX_DAY_BRIGHTNESS),
            nightBrightnessPercent = nightBrightnessPercent.coerceIn(MIN_NIGHT_BRIGHTNESS, MAX_NIGHT_BRIGHTNESS),
            nightStartMinute = normalizeMinuteOfDay(nightStartMinute),
            nightEndMinute = normalizeMinuteOfDay(nightEndMinute),
            signatureText = cleanSig,
            paletteKey = AodPalette.fromKey(paletteKey).key,
            widgetVerticalBiasPercent = widgetVerticalBiasPercent.coerceIn(MIN_VERTICAL_BIAS, MAX_VERTICAL_BIAS)
        )
    }

    fun toJsonString(): String {
        val c = sanitized()
        return JSONObject().apply {
            put(PrefKeys.MODULE_ENABLED, c.moduleEnabled)
            put(PrefKeys.WIDGET_ENABLED, c.widgetEnabled)
            put(PrefKeys.BRIGHTNESS_OVERRIDE_ENABLED, c.brightnessOverrideEnabled)
            put(PrefKeys.DAY_BRIGHTNESS_PERCENT, c.dayBrightnessPercent)
            put(PrefKeys.NIGHT_BRIGHTNESS_PERCENT, c.nightBrightnessPercent)
            put(PrefKeys.NIGHT_START_MINUTE, c.nightStartMinute)
            put(PrefKeys.NIGHT_END_MINUTE, c.nightEndMinute)
            put(PrefKeys.AUTO_PAUSE_NIGHT_AOD, c.autoPauseNightAod)
            put(PrefKeys.SIGNATURE_TEXT, c.signatureText)
            put(PrefKeys.SHOW_BATTERY_TEMP, c.showBatteryTemp)
            put(PrefKeys.SHOW_WEEKDAY, c.showWeekday)
            put(PrefKeys.SHOW_CHARGING_BAR, c.showChargingBar)
            put(PrefKeys.PRESERVE_NOTIFICATION_TINT, c.preserveNotificationTint)
            put(PrefKeys.BURN_IN_PROTECTION_ENABLED, c.burnInProtectionEnabled)
            put(PrefKeys.PALETTE_KEY, c.paletteKey)
            put(PrefKeys.WIDGET_VERTICAL_BIAS_PERCENT, c.widgetVerticalBiasPercent)
        }.toString()
    }

    fun writeToPreferences(prefs: SharedPreferences): Boolean {
        val c = sanitized()
        return prefs.edit()
            .putBoolean(PrefKeys.MODULE_ENABLED, c.moduleEnabled)
            .putBoolean(PrefKeys.WIDGET_ENABLED, c.widgetEnabled)
            .putBoolean(PrefKeys.BRIGHTNESS_OVERRIDE_ENABLED, c.brightnessOverrideEnabled)
            .putInt(PrefKeys.DAY_BRIGHTNESS_PERCENT, c.dayBrightnessPercent)
            .putInt(PrefKeys.NIGHT_BRIGHTNESS_PERCENT, c.nightBrightnessPercent)
            .putInt(PrefKeys.NIGHT_START_MINUTE, c.nightStartMinute)
            .putInt(PrefKeys.NIGHT_END_MINUTE, c.nightEndMinute)
            .putBoolean(PrefKeys.AUTO_PAUSE_NIGHT_AOD, c.autoPauseNightAod)
            .putString(PrefKeys.SIGNATURE_TEXT, c.signatureText)
            .putBoolean(PrefKeys.SHOW_BATTERY_TEMP, c.showBatteryTemp)
            .putBoolean(PrefKeys.SHOW_WEEKDAY, c.showWeekday)
            .putBoolean(PrefKeys.SHOW_CHARGING_BAR, c.showChargingBar)
            .putBoolean(PrefKeys.PRESERVE_NOTIFICATION_TINT, c.preserveNotificationTint)
            .putBoolean(PrefKeys.BURN_IN_PROTECTION_ENABLED, c.burnInProtectionEnabled)
            .putString(PrefKeys.PALETTE_KEY, c.paletteKey)
            .putInt(PrefKeys.WIDGET_VERTICAL_BIAS_PERCENT, c.widgetVerticalBiasPercent)
            .putLong(PrefKeys.CONFIG_REVISION, System.currentTimeMillis())
            .commit()
    }

    companion object {
        const val MIN_DAY_BRIGHTNESS = 5
        const val MAX_DAY_BRIGHTNESS = 100
        const val DEFAULT_DAY_BRIGHTNESS = 36

        const val MIN_NIGHT_BRIGHTNESS = 1
        const val MAX_NIGHT_BRIGHTNESS = 60
        const val DEFAULT_NIGHT_BRIGHTNESS = 10

        const val DEFAULT_NIGHT_START_MINUTE = 23 * 60 + 30 // 23:30
        const val DEFAULT_NIGHT_END_MINUTE = 6 * 60 + 30    // 06:30

        const val MIN_VERTICAL_BIAS = 15
        const val MAX_VERTICAL_BIAS = 92
        const val DEFAULT_VERTICAL_BIAS = 76

        const val MAX_SIGNATURE_LENGTH = 42
        const val DEFAULT_SIGNATURE = "OnePlus · 息屏美学"

        const val MINUTES_PER_DAY = 1440

        fun normalizeMinuteOfDay(minute: Int): Int {
            val mod = minute % MINUTES_PER_DAY
            return if (mod < 0) mod + MINUTES_PER_DAY else mod
        }

        fun fromPreferences(prefs: SharedPreferences?): AodConfig {
            if (prefs == null) return AodConfig()
            return AodConfig(
                moduleEnabled = prefs.getBoolean(PrefKeys.MODULE_ENABLED, true),
                widgetEnabled = prefs.getBoolean(PrefKeys.WIDGET_ENABLED, true),
                brightnessOverrideEnabled = prefs.getBoolean(PrefKeys.BRIGHTNESS_OVERRIDE_ENABLED, true),
                dayBrightnessPercent = prefs.getInt(PrefKeys.DAY_BRIGHTNESS_PERCENT, DEFAULT_DAY_BRIGHTNESS),
                nightBrightnessPercent = prefs.getInt(PrefKeys.NIGHT_BRIGHTNESS_PERCENT, DEFAULT_NIGHT_BRIGHTNESS),
                nightStartMinute = prefs.getInt(PrefKeys.NIGHT_START_MINUTE, DEFAULT_NIGHT_START_MINUTE),
                nightEndMinute = prefs.getInt(PrefKeys.NIGHT_END_MINUTE, DEFAULT_NIGHT_END_MINUTE),
                autoPauseNightAod = prefs.getBoolean(PrefKeys.AUTO_PAUSE_NIGHT_AOD, false),
                signatureText = prefs.getString(PrefKeys.SIGNATURE_TEXT, DEFAULT_SIGNATURE) ?: DEFAULT_SIGNATURE,
                showBatteryTemp = prefs.getBoolean(PrefKeys.SHOW_BATTERY_TEMP, true),
                showWeekday = prefs.getBoolean(PrefKeys.SHOW_WEEKDAY, true),
                showChargingBar = prefs.getBoolean(PrefKeys.SHOW_CHARGING_BAR, true),
                preserveNotificationTint = prefs.getBoolean(PrefKeys.PRESERVE_NOTIFICATION_TINT, true),
                burnInProtectionEnabled = prefs.getBoolean(PrefKeys.BURN_IN_PROTECTION_ENABLED, true),
                paletteKey = prefs.getString(PrefKeys.PALETTE_KEY, AodPalette.AURORA_CYAN.key)
                    ?: AodPalette.AURORA_CYAN.key,
                widgetVerticalBiasPercent = prefs.getInt(
                    PrefKeys.WIDGET_VERTICAL_BIAS_PERCENT,
                    DEFAULT_VERTICAL_BIAS
                )
            ).sanitized()
        }

        fun fromJsonString(json: String?): AodConfig {
            if (json.isNullOrBlank()) return AodConfig()
            return try {
                val o = JSONObject(json)
                AodConfig(
                    moduleEnabled = o.optBoolean(PrefKeys.MODULE_ENABLED, true),
                    widgetEnabled = o.optBoolean(PrefKeys.WIDGET_ENABLED, true),
                    brightnessOverrideEnabled = o.optBoolean(PrefKeys.BRIGHTNESS_OVERRIDE_ENABLED, true),
                    dayBrightnessPercent = o.optInt(PrefKeys.DAY_BRIGHTNESS_PERCENT, DEFAULT_DAY_BRIGHTNESS),
                    nightBrightnessPercent = o.optInt(PrefKeys.NIGHT_BRIGHTNESS_PERCENT, DEFAULT_NIGHT_BRIGHTNESS),
                    nightStartMinute = o.optInt(PrefKeys.NIGHT_START_MINUTE, DEFAULT_NIGHT_START_MINUTE),
                    nightEndMinute = o.optInt(PrefKeys.NIGHT_END_MINUTE, DEFAULT_NIGHT_END_MINUTE),
                    autoPauseNightAod = o.optBoolean(PrefKeys.AUTO_PAUSE_NIGHT_AOD, false),
                    signatureText = o.optString(PrefKeys.SIGNATURE_TEXT, DEFAULT_SIGNATURE),
                    showBatteryTemp = o.optBoolean(PrefKeys.SHOW_BATTERY_TEMP, true),
                    showWeekday = o.optBoolean(PrefKeys.SHOW_WEEKDAY, true),
                    showChargingBar = o.optBoolean(PrefKeys.SHOW_CHARGING_BAR, true),
                    preserveNotificationTint = o.optBoolean(PrefKeys.PRESERVE_NOTIFICATION_TINT, true),
                    burnInProtectionEnabled = o.optBoolean(PrefKeys.BURN_IN_PROTECTION_ENABLED, true),
                    paletteKey = o.optString(PrefKeys.PALETTE_KEY, AodPalette.AURORA_CYAN.key),
                    widgetVerticalBiasPercent = o.optInt(
                        PrefKeys.WIDGET_VERTICAL_BIAS_PERCENT,
                        DEFAULT_VERTICAL_BIAS
                    )
                ).sanitized()
            } catch (_: Throwable) {
                AodConfig()
            }
        }
    }
}
