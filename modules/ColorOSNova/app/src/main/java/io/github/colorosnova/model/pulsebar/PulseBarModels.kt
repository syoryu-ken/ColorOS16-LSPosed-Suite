package io.github.colorosnova.model.pulsebar

import android.content.SharedPreferences
import io.github.colorosnova.core.NovaScopes
import org.json.JSONObject
import kotlin.math.roundToInt

object PulseBarPrefKeys {
    const val PREF_GROUP = NovaScopes.PREF_PULSEBAR
    const val TARGET_PACKAGE = NovaScopes.SCOPE_SYSTEMUI

    const val MODULE_ENABLED = "module_enabled"

    // Battery Bar
    const val BATTERY_BAR_ENABLED = "battery_bar_enabled"
    const val BATTERY_BAR_PRESET = "battery_bar_preset"
    const val BATTERY_BAR_HEIGHT_DP = "battery_bar_height_dp"
    const val BATTERY_BAR_OPACITY = "battery_bar_opacity"
    const val BATTERY_BAR_ALIGNMENT = "battery_bar_alignment"
    const val BATTERY_BAR_ROUNDED_CAP = "battery_bar_rounded_cap"
    const val BATTERY_BAR_CHARGING_SHIMMER = "battery_bar_charging_shimmer"
    const val BATTERY_BAR_HIDE_WHEN_FULL = "battery_bar_hide_when_full"
    const val BATTERY_BAR_HIDE_IN_FULLSCREEN = "battery_bar_hide_in_fullscreen"

    // Clock Beautifier
    const val CLOCK_ENABLED = "clock_enabled"
    const val CLOCK_SHOW_SECONDS = "clock_show_seconds"
    const val CLOCK_SHOW_WEEKDAY = "clock_show_weekday"
    const val CLOCK_SHOW_DATE = "clock_show_date"
    const val CLOCK_PREFIX = "clock_prefix"
    const val CLOCK_FONT_SCALE = "clock_font_scale"
    const val CLOCK_BOLD = "clock_bold"
    const val CLOCK_TABULAR_NUMS = "clock_tabular_nums"

    // Icon Declutter (7 ColorOS / AOSP slots)
    const val HIDE_ALARM = "hide_slot_alarm"
    const val HIDE_VPN = "hide_slot_vpn"
    const val HIDE_NFC = "hide_slot_nfc"
    const val HIDE_BLUETOOTH = "hide_slot_bluetooth"
    const val HIDE_VOLTE = "hide_slot_volte"
    const val HIDE_HOTSPOT = "hide_slot_hotspot"
    const val HIDE_ZEN = "hide_slot_zen"
}

enum class BatteryPreset(
    val key: String,
    val displayName: String,
    val previewColors: IntArray
) {
    AURORA(
        key = "aurora",
        displayName = "极光青紫",
        previewColors = intArrayOf(0xFF00E5FF.toInt(), 0xFF6366F1.toInt(), 0xFFC084FC.toInt())
    ),
    CYBER(
        key = "cyber",
        displayName = "霓虹赛博",
        previewColors = intArrayOf(0xFFFF2A85.toInt(), 0xFFD946EF.toInt(), 0xFF00F5D4.toInt())
    ),
    GLACIER(
        key = "glacier",
        displayName = "冰川蓝",
        previewColors = intArrayOf(0xFFBAE6FD.toInt(), 0xFF38BDF8.toInt(), 0xFF2563EB.toInt())
    ),
    AMBER(
        key = "amber",
        displayName = "琥珀金",
        previewColors = intArrayOf(0xFFFDE047.toInt(), 0xFFF59E0B.toInt(), 0xFFEA580C.toInt())
    ),
    EMERALD(
        key = "emerald",
        displayName = "翡翠绿",
        previewColors = intArrayOf(0xFF6EE7B7.toInt(), 0xFF10B981.toInt(), 0xFF0D9488.toInt())
    ),
    DYNAMIC(
        key = "dynamic",
        displayName = "动态电量三色",
        previewColors = intArrayOf(0xFFEF4444.toInt(), 0xFFF59E0B.toInt(), 0xFF10B981.toInt())
    );

    companion object {
        fun fromKey(key: String?): BatteryPreset =
            entries.firstOrNull { it.key == key } ?: AURORA
    }
}

enum class BarAlignment(val key: String, val displayName: String) {
    LEFT("left", "靠左"),
    CENTER("center", "居中"),
    RIGHT("right", "靠右");

    companion object {
        fun fromKey(key: String?): BarAlignment =
            entries.firstOrNull { it.key == key } ?: LEFT
    }
}

enum class DeclutterCategory(
    val prefKey: String,
    val title: String,
    val slotHint: String
) {
    ALARM(PulseBarPrefKeys.HIDE_ALARM, "隐藏闹钟图标", "alarm_clock"),
    VPN(PulseBarPrefKeys.HIDE_VPN, "隐藏 VPN 钥匙图标", "vpn"),
    NFC(PulseBarPrefKeys.HIDE_NFC, "隐藏 NFC 图标", "nfc"),
    BLUETOOTH(PulseBarPrefKeys.HIDE_BLUETOOTH, "隐藏蓝牙图标", "bluetooth"),
    VOLTE(PulseBarPrefKeys.HIDE_VOLTE, "隐藏 HD / VoLTE / VoNR", "volte / hd / ims"),
    HOTSPOT(PulseBarPrefKeys.HIDE_HOTSPOT, "隐藏个人热点图标", "hotspot"),
    ZEN(PulseBarPrefKeys.HIDE_ZEN, "隐藏静音 / 勿扰图标", "zen / volume")
}

data class PulseBarConfig(
    val moduleEnabled: Boolean = true,

    // Battery Bar
    val batteryBarEnabled: Boolean = true,
    val batteryBarPreset: BatteryPreset = BatteryPreset.AURORA,
    val batteryBarHeightDp: Float = 2.5f,
    val batteryBarOpacity: Int = 92,
    val batteryBarAlignment: BarAlignment = BarAlignment.LEFT,
    val batteryBarRoundedCap: Boolean = true,
    val batteryBarChargingShimmer: Boolean = true,
    val batteryBarHideWhenFull: Boolean = false,
    val batteryBarHideInFullscreen: Boolean = true,

    // Clock Beautifier
    val clockEnabled: Boolean = true,
    val clockShowSeconds: Boolean = true,
    val clockShowWeekday: Boolean = false,
    val clockShowDate: Boolean = false,
    val clockPrefix: String = "",
    val clockFontScalePercent: Int = 100,
    val clockBold: Boolean = false,
    val clockTabularNums: Boolean = true,

    // Icon Declutter
    val hideAlarm: Boolean = false,
    val hideVpn: Boolean = false,
    val hideNfc: Boolean = false,
    val hideBluetooth: Boolean = false,
    val hideVolte: Boolean = false,
    val hideHotspot: Boolean = false,
    val hideZen: Boolean = false
) {
    fun normalized(): PulseBarConfig = copy(
        batteryBarHeightDp = clampHeightDp(batteryBarHeightDp),
        batteryBarOpacity = batteryBarOpacity.coerceIn(MIN_OPACITY, MAX_OPACITY),
        clockPrefix = sanitizePrefix(clockPrefix),
        clockFontScalePercent = clockFontScalePercent.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
    )

    fun isCategoryHidden(category: DeclutterCategory): Boolean = when (category) {
        DeclutterCategory.ALARM -> hideAlarm
        DeclutterCategory.VPN -> hideVpn
        DeclutterCategory.NFC -> hideNfc
        DeclutterCategory.BLUETOOTH -> hideBluetooth
        DeclutterCategory.VOLTE -> hideVolte
        DeclutterCategory.HOTSPOT -> hideHotspot
        DeclutterCategory.ZEN -> hideZen
    }

    fun writeToEditor(editor: SharedPreferences.Editor): SharedPreferences.Editor {
        val c = normalized()
        return editor
            .putBoolean(PulseBarPrefKeys.MODULE_ENABLED, c.moduleEnabled)
            .putBoolean(PulseBarPrefKeys.BATTERY_BAR_ENABLED, c.batteryBarEnabled)
            .putString(PulseBarPrefKeys.BATTERY_BAR_PRESET, c.batteryBarPreset.key)
            .putFloat(PulseBarPrefKeys.BATTERY_BAR_HEIGHT_DP, c.batteryBarHeightDp)
            .putInt(PulseBarPrefKeys.BATTERY_BAR_OPACITY, c.batteryBarOpacity)
            .putString(PulseBarPrefKeys.BATTERY_BAR_ALIGNMENT, c.batteryBarAlignment.key)
            .putBoolean(PulseBarPrefKeys.BATTERY_BAR_ROUNDED_CAP, c.batteryBarRoundedCap)
            .putBoolean(PulseBarPrefKeys.BATTERY_BAR_CHARGING_SHIMMER, c.batteryBarChargingShimmer)
            .putBoolean(PulseBarPrefKeys.BATTERY_BAR_HIDE_WHEN_FULL, c.batteryBarHideWhenFull)
            .putBoolean(PulseBarPrefKeys.BATTERY_BAR_HIDE_IN_FULLSCREEN, c.batteryBarHideInFullscreen)
            .putBoolean(PulseBarPrefKeys.CLOCK_ENABLED, c.clockEnabled)
            .putBoolean(PulseBarPrefKeys.CLOCK_SHOW_SECONDS, c.clockShowSeconds)
            .putBoolean(PulseBarPrefKeys.CLOCK_SHOW_WEEKDAY, c.clockShowWeekday)
            .putBoolean(PulseBarPrefKeys.CLOCK_SHOW_DATE, c.clockShowDate)
            .putString(PulseBarPrefKeys.CLOCK_PREFIX, c.clockPrefix)
            .putInt(PulseBarPrefKeys.CLOCK_FONT_SCALE, c.clockFontScalePercent)
            .putBoolean(PulseBarPrefKeys.CLOCK_BOLD, c.clockBold)
            .putBoolean(PulseBarPrefKeys.CLOCK_TABULAR_NUMS, c.clockTabularNums)
            .putBoolean(PulseBarPrefKeys.HIDE_ALARM, c.hideAlarm)
            .putBoolean(PulseBarPrefKeys.HIDE_VPN, c.hideVpn)
            .putBoolean(PulseBarPrefKeys.HIDE_NFC, c.hideNfc)
            .putBoolean(PulseBarPrefKeys.HIDE_BLUETOOTH, c.hideBluetooth)
            .putBoolean(PulseBarPrefKeys.HIDE_VOLTE, c.hideVolte)
            .putBoolean(PulseBarPrefKeys.HIDE_HOTSPOT, c.hideHotspot)
            .putBoolean(PulseBarPrefKeys.HIDE_ZEN, c.hideZen)
    }

    fun toMap(): Map<String, Any> {
        val c = normalized()
        return linkedMapOf(
            PulseBarPrefKeys.MODULE_ENABLED to c.moduleEnabled,
            PulseBarPrefKeys.BATTERY_BAR_ENABLED to c.batteryBarEnabled,
            PulseBarPrefKeys.BATTERY_BAR_PRESET to c.batteryBarPreset.key,
            PulseBarPrefKeys.BATTERY_BAR_HEIGHT_DP to c.batteryBarHeightDp,
            PulseBarPrefKeys.BATTERY_BAR_OPACITY to c.batteryBarOpacity,
            PulseBarPrefKeys.BATTERY_BAR_ALIGNMENT to c.batteryBarAlignment.key,
            PulseBarPrefKeys.BATTERY_BAR_ROUNDED_CAP to c.batteryBarRoundedCap,
            PulseBarPrefKeys.BATTERY_BAR_CHARGING_SHIMMER to c.batteryBarChargingShimmer,
            PulseBarPrefKeys.BATTERY_BAR_HIDE_WHEN_FULL to c.batteryBarHideWhenFull,
            PulseBarPrefKeys.BATTERY_BAR_HIDE_IN_FULLSCREEN to c.batteryBarHideInFullscreen,
            PulseBarPrefKeys.CLOCK_ENABLED to c.clockEnabled,
            PulseBarPrefKeys.CLOCK_SHOW_SECONDS to c.clockShowSeconds,
            PulseBarPrefKeys.CLOCK_SHOW_WEEKDAY to c.clockShowWeekday,
            PulseBarPrefKeys.CLOCK_SHOW_DATE to c.clockShowDate,
            PulseBarPrefKeys.CLOCK_PREFIX to c.clockPrefix,
            PulseBarPrefKeys.CLOCK_FONT_SCALE to c.clockFontScalePercent,
            PulseBarPrefKeys.CLOCK_BOLD to c.clockBold,
            PulseBarPrefKeys.CLOCK_TABULAR_NUMS to c.clockTabularNums,
            PulseBarPrefKeys.HIDE_ALARM to c.hideAlarm,
            PulseBarPrefKeys.HIDE_VPN to c.hideVpn,
            PulseBarPrefKeys.HIDE_NFC to c.hideNfc,
            PulseBarPrefKeys.HIDE_BLUETOOTH to c.hideBluetooth,
            PulseBarPrefKeys.HIDE_VOLTE to c.hideVolte,
            PulseBarPrefKeys.HIDE_HOTSPOT to c.hideHotspot,
            PulseBarPrefKeys.HIDE_ZEN to c.hideZen
        )
    }

    fun toJsonString(): String {
        val obj = JSONObject()
        for ((k, v) in toMap()) {
            if (v is Float) {
                obj.put(k, v.toDouble())
            } else {
                obj.put(k, v)
            }
        }
        return obj.toString()
    }

    companion object {
        const val MIN_HEIGHT_DP = 1.0f
        const val MAX_HEIGHT_DP = 5.0f
        const val MIN_OPACITY = 20
        const val MAX_OPACITY = 100
        const val MIN_FONT_SCALE = 80
        const val MAX_FONT_SCALE = 130
        const val MAX_PREFIX_LENGTH = 12

        val DEFAULT = PulseBarConfig()

        fun clampHeightDp(dp: Float): Float {
            if (dp.isNaN() || dp.isInfinite()) return DEFAULT.batteryBarHeightDp
            val clamped = dp.coerceIn(MIN_HEIGHT_DP, MAX_HEIGHT_DP)
            return (clamped * 2f).roundToInt() / 2f
        }

        fun sanitizePrefix(raw: String?): String {
            if (raw.isNullOrEmpty()) return ""
            val cleaned = raw.replace('\n', ' ').replace('\r', ' ').trim()
            return if (cleaned.length <= MAX_PREFIX_LENGTH) {
                cleaned
            } else {
                cleaned.substring(0, MAX_PREFIX_LENGTH).trimEnd()
            }
        }

        fun fromPreferences(prefs: SharedPreferences?): PulseBarConfig {
            if (prefs == null) return DEFAULT
            val d = DEFAULT
            return PulseBarConfig(
                moduleEnabled = prefs.getBoolean(PulseBarPrefKeys.MODULE_ENABLED, d.moduleEnabled),
                batteryBarEnabled = prefs.getBoolean(PulseBarPrefKeys.BATTERY_BAR_ENABLED, d.batteryBarEnabled),
                batteryBarPreset = BatteryPreset.fromKey(
                    prefs.getString(PulseBarPrefKeys.BATTERY_BAR_PRESET, d.batteryBarPreset.key)
                ),
                batteryBarHeightDp = prefs.getFloat(PulseBarPrefKeys.BATTERY_BAR_HEIGHT_DP, d.batteryBarHeightDp),
                batteryBarOpacity = prefs.getInt(PulseBarPrefKeys.BATTERY_BAR_OPACITY, d.batteryBarOpacity),
                batteryBarAlignment = BarAlignment.fromKey(
                    prefs.getString(PulseBarPrefKeys.BATTERY_BAR_ALIGNMENT, d.batteryBarAlignment.key)
                ),
                batteryBarRoundedCap = prefs.getBoolean(
                    PulseBarPrefKeys.BATTERY_BAR_ROUNDED_CAP,
                    d.batteryBarRoundedCap
                ),
                batteryBarChargingShimmer = prefs.getBoolean(
                    PulseBarPrefKeys.BATTERY_BAR_CHARGING_SHIMMER,
                    d.batteryBarChargingShimmer
                ),
                batteryBarHideWhenFull = prefs.getBoolean(
                    PulseBarPrefKeys.BATTERY_BAR_HIDE_WHEN_FULL,
                    d.batteryBarHideWhenFull
                ),
                batteryBarHideInFullscreen = prefs.getBoolean(
                    PulseBarPrefKeys.BATTERY_BAR_HIDE_IN_FULLSCREEN,
                    d.batteryBarHideInFullscreen
                ),
                clockEnabled = prefs.getBoolean(PulseBarPrefKeys.CLOCK_ENABLED, d.clockEnabled),
                clockShowSeconds = prefs.getBoolean(PulseBarPrefKeys.CLOCK_SHOW_SECONDS, d.clockShowSeconds),
                clockShowWeekday = prefs.getBoolean(PulseBarPrefKeys.CLOCK_SHOW_WEEKDAY, d.clockShowWeekday),
                clockShowDate = prefs.getBoolean(PulseBarPrefKeys.CLOCK_SHOW_DATE, d.clockShowDate),
                clockPrefix = prefs.getString(PulseBarPrefKeys.CLOCK_PREFIX, d.clockPrefix) ?: "",
                clockFontScalePercent = prefs.getInt(PulseBarPrefKeys.CLOCK_FONT_SCALE, d.clockFontScalePercent),
                clockBold = prefs.getBoolean(PulseBarPrefKeys.CLOCK_BOLD, d.clockBold),
                clockTabularNums = prefs.getBoolean(PulseBarPrefKeys.CLOCK_TABULAR_NUMS, d.clockTabularNums),
                hideAlarm = prefs.getBoolean(PulseBarPrefKeys.HIDE_ALARM, d.hideAlarm),
                hideVpn = prefs.getBoolean(PulseBarPrefKeys.HIDE_VPN, d.hideVpn),
                hideNfc = prefs.getBoolean(PulseBarPrefKeys.HIDE_NFC, d.hideNfc),
                hideBluetooth = prefs.getBoolean(PulseBarPrefKeys.HIDE_BLUETOOTH, d.hideBluetooth),
                hideVolte = prefs.getBoolean(PulseBarPrefKeys.HIDE_VOLTE, d.hideVolte),
                hideHotspot = prefs.getBoolean(PulseBarPrefKeys.HIDE_HOTSPOT, d.hideHotspot),
                hideZen = prefs.getBoolean(PulseBarPrefKeys.HIDE_ZEN, d.hideZen)
            ).normalized()
        }

        fun fromMap(map: Map<String, Any?>): PulseBarConfig {
            val d = DEFAULT
            fun bool(k: String, def: Boolean): Boolean = (map[k] as? Boolean) ?: def
            fun str(k: String, def: String): String = (map[k] as? String) ?: def
            fun intVal(k: String, def: Int): Int = when (val v = map[k]) {
                is Number -> v.toInt()
                else -> def
            }
            fun floatVal(k: String, def: Float): Float = when (val v = map[k]) {
                is Number -> v.toFloat()
                else -> def
            }

            return PulseBarConfig(
                moduleEnabled = bool(PulseBarPrefKeys.MODULE_ENABLED, d.moduleEnabled),
                batteryBarEnabled = bool(PulseBarPrefKeys.BATTERY_BAR_ENABLED, d.batteryBarEnabled),
                batteryBarPreset = BatteryPreset.fromKey(
                    str(PulseBarPrefKeys.BATTERY_BAR_PRESET, d.batteryBarPreset.key)
                ),
                batteryBarHeightDp = floatVal(PulseBarPrefKeys.BATTERY_BAR_HEIGHT_DP, d.batteryBarHeightDp),
                batteryBarOpacity = intVal(PulseBarPrefKeys.BATTERY_BAR_OPACITY, d.batteryBarOpacity),
                batteryBarAlignment = BarAlignment.fromKey(
                    str(PulseBarPrefKeys.BATTERY_BAR_ALIGNMENT, d.batteryBarAlignment.key)
                ),
                batteryBarRoundedCap = bool(PulseBarPrefKeys.BATTERY_BAR_ROUNDED_CAP, d.batteryBarRoundedCap),
                batteryBarChargingShimmer = bool(
                    PulseBarPrefKeys.BATTERY_BAR_CHARGING_SHIMMER,
                    d.batteryBarChargingShimmer
                ),
                batteryBarHideWhenFull = bool(
                    PulseBarPrefKeys.BATTERY_BAR_HIDE_WHEN_FULL,
                    d.batteryBarHideWhenFull
                ),
                batteryBarHideInFullscreen = bool(
                    PulseBarPrefKeys.BATTERY_BAR_HIDE_IN_FULLSCREEN,
                    d.batteryBarHideInFullscreen
                ),
                clockEnabled = bool(PulseBarPrefKeys.CLOCK_ENABLED, d.clockEnabled),
                clockShowSeconds = bool(PulseBarPrefKeys.CLOCK_SHOW_SECONDS, d.clockShowSeconds),
                clockShowWeekday = bool(PulseBarPrefKeys.CLOCK_SHOW_WEEKDAY, d.clockShowWeekday),
                clockShowDate = bool(PulseBarPrefKeys.CLOCK_SHOW_DATE, d.clockShowDate),
                clockPrefix = str(PulseBarPrefKeys.CLOCK_PREFIX, d.clockPrefix),
                clockFontScalePercent = intVal(PulseBarPrefKeys.CLOCK_FONT_SCALE, d.clockFontScalePercent),
                clockBold = bool(PulseBarPrefKeys.CLOCK_BOLD, d.clockBold),
                clockTabularNums = bool(PulseBarPrefKeys.CLOCK_TABULAR_NUMS, d.clockTabularNums),
                hideAlarm = bool(PulseBarPrefKeys.HIDE_ALARM, d.hideAlarm),
                hideVpn = bool(PulseBarPrefKeys.HIDE_VPN, d.hideVpn),
                hideNfc = bool(PulseBarPrefKeys.HIDE_NFC, d.hideNfc),
                hideBluetooth = bool(PulseBarPrefKeys.HIDE_BLUETOOTH, d.hideBluetooth),
                hideVolte = bool(PulseBarPrefKeys.HIDE_VOLTE, d.hideVolte),
                hideHotspot = bool(PulseBarPrefKeys.HIDE_HOTSPOT, d.hideHotspot),
                hideZen = bool(PulseBarPrefKeys.HIDE_ZEN, d.hideZen)
            ).normalized()
        }

        fun fromJsonString(json: String?): PulseBarConfig {
            if (json.isNullOrBlank()) return DEFAULT
            return try {
                val obj = JSONObject(json)
                val map = HashMap<String, Any?>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (!obj.isNull(key)) {
                        map[key] = obj.get(key)
                    }
                }
                fromMap(map)
            } catch (_: Throwable) {
                DEFAULT
            }
        }
    }
}
