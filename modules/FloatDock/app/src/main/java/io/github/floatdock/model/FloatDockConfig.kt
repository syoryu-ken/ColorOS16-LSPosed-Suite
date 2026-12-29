package io.github.floatdock.model

import android.content.SharedPreferences
import org.json.JSONArray

/**
 * Configurable system actions executable from the FloatDock radial pie wheel.
 */
enum class DockAction(
    val key: String,
    val title: String,
    val shortLabel: String,
    val description: String
) {
    SCREEN_OFF(
        key = "screen_off",
        title = "一键息屏锁屏",
        shortLabel = "息屏",
        description = "立即关闭屏幕并锁定设备"
    ),
    TORCH(
        key = "torch",
        title = "开关手电筒",
        shortLabel = "手电筒",
        description = "快速切换后置闪光灯手电筒"
    ),
    NOTIFICATIONS(
        key = "notifications",
        title = "下拉通知栏",
        shortLabel = "通知栏",
        description = "单手轻松展开顶部通知中心"
    ),
    SCREENSHOT(
        key = "screenshot",
        title = "快速截屏",
        shortLabel = "截屏",
        description = "轮盘隐藏后触发系统全屏截图"
    ),
    RINGER_TOGGLE(
        key = "ringer_toggle",
        title = "切换静音/响铃",
        shortLabel = "静音",
        description = "在响铃模式与静音模式之间一键切换"
    ),
    DARK_MODE(
        key = "dark_mode",
        title = "切换深浅色模式",
        shortLabel = "深浅色",
        description = "即时切换系统浅色/深色主题"
    ),
    LAST_APP(
        key = "last_app",
        title = "返回上一应用",
        shortLabel = "上个应用",
        description = "快速切回最近使用的上一个应用"
    ),
    VOLUME_PANEL(
        key = "volume_panel",
        title = "调出音量面板",
        shortLabel = "音量",
        description = "呼出系统悬浮音量调节条"
    );

    companion object {
        val DEFAULT_SLOTS: List<DockAction> = listOf(
            NOTIFICATIONS,
            SCREENSHOT,
            LAST_APP,
            TORCH,
            VOLUME_PANEL,
            SCREEN_OFF
        )

        const val SLOT_COUNT: Int = 6

        fun fromKey(key: String?): DockAction? {
            if (key.isNullOrBlank()) return null
            val normalized = key.trim().lowercase()
            return entries.firstOrNull { it.key == normalized }
        }

        /**
         * Serializes a 6-slot action list into a compact JSON array string.
         */
        fun serializeSlots(slots: List<DockAction>): String {
            val normalized = normalizeSlots(slots)
            val arr = JSONArray()
            for (action in normalized) {
                arr.put(action.key)
            }
            return arr.toString()
        }

        /**
         * Deserializes a JSON array (or legacy comma-separated string) into exactly 6 [DockAction]s.
         * Any missing, malformed, or unknown slot falls back to [DEFAULT_SLOTS] at the same index.
         */
        fun deserializeSlots(raw: String?): List<DockAction> {
            if (raw.isNullOrBlank()) return DEFAULT_SLOTS
            val trimmed = raw.trim()
            val parsedKeys = mutableListOf<String>()

            if (trimmed.startsWith("[")) {
                try {
                    val arr = JSONArray(trimmed)
                    for (i in 0 until arr.length()) {
                        parsedKeys.add(arr.optString(i, ""))
                    }
                } catch (_: Throwable) {
                    return DEFAULT_SLOTS
                }
            } else {
                trimmed.split(",").forEach { token ->
                    parsedKeys.add(token.trim())
                }
            }

            return List(SLOT_COUNT) { idx ->
                val parsed = parsedKeys.getOrNull(idx)?.let { fromKey(it) }
                parsed ?: DEFAULT_SLOTS[idx]
            }
        }

        fun normalizeSlots(slots: List<DockAction>): List<DockAction> {
            return List(SLOT_COUNT) { idx ->
                slots.getOrNull(idx) ?: DEFAULT_SLOTS[idx]
            }
        }
    }
}

/**
 * Which screen edge(s) display an active trigger strip.
 */
enum class TriggerSide(val key: String, val label: String) {
    RIGHT("right", "右侧"),
    LEFT("left", "左侧"),
    BOTH("both", "双侧");

    fun includesLeft(): Boolean = this == LEFT || this == BOTH
    fun includesRight(): Boolean = this == RIGHT || this == BOTH

    companion object {
        fun fromKey(key: String?): TriggerSide =
            entries.firstOrNull { it.key == key?.trim()?.lowercase() } ?: RIGHT
    }
}

/**
 * The concrete screen edge from which a single radial wheel gesture originates.
 */
enum class WheelEdge {
    LEFT,
    RIGHT
}

/**
 * Frosted glass visual theme for the radial pie wheel.
 */
enum class GlassStyle(val key: String, val label: String) {
    AUTO("auto", "跟随系统"),
    DARK("dark", "暗夜磨砂"),
    LIGHT("light", "极光浅玻");

    fun resolveDark(systemNightMode: Boolean): Boolean = when (this) {
        AUTO -> systemNightMode
        DARK -> true
        LIGHT -> false
    }

    companion object {
        fun fromKey(key: String?): GlassStyle =
            entries.firstOrNull { it.key == key?.trim()?.lowercase() } ?: AUTO
    }
}

/**
 * Preference group and keys shared via LSPosed API 102 RemotePreferences.
 */
object PrefKeys {
    const val PREF_GROUP = "floatdock_config"
    const val TARGET_PACKAGE = "com.android.systemui"

    const val ENABLED = "enabled"
    const val TRIGGER_SIDE = "trigger_side"
    const val HANDLE_WIDTH_DP = "handle_width_dp"
    const val HANDLE_HEIGHT_DP = "handle_height_dp"
    const val VERTICAL_POS_PERCENT = "vertical_pos_percent"
    const val HANDLE_ALPHA_PERCENT = "handle_alpha_percent"
    const val WHEEL_RADIUS_DP = "wheel_radius_dp"
    const val GLASS_STYLE = "glass_style"
    const val HAPTIC_ENABLED = "haptic_enabled"
    const val HIDE_IN_LANDSCAPE = "hide_in_landscape"
    const val SLOTS_JSON = "slots_json"
    const val CONFIG_REVISION = "config_revision"
}

/**
 * Complete user configuration for FloatDock (单手快捷轮盘).
 */
data class FloatDockConfig(
    val enabled: Boolean = true,
    val triggerSide: TriggerSide = TriggerSide.RIGHT,
    val handleWidthDp: Int = DEFAULT_HANDLE_WIDTH_DP,
    val handleHeightDp: Int = DEFAULT_HANDLE_HEIGHT_DP,
    val verticalPosPercent: Int = DEFAULT_VERTICAL_POS_PERCENT,
    val handleAlphaPercent: Int = DEFAULT_HANDLE_ALPHA_PERCENT,
    val wheelRadiusDp: Int = DEFAULT_WHEEL_RADIUS_DP,
    val glassStyle: GlassStyle = GlassStyle.AUTO,
    val hapticEnabled: Boolean = true,
    val hideInLandscape: Boolean = true,
    val slots: List<DockAction> = DockAction.DEFAULT_SLOTS
) {
    fun clamped(): FloatDockConfig = copy(
        handleWidthDp = handleWidthDp.coerceIn(MIN_HANDLE_WIDTH_DP, MAX_HANDLE_WIDTH_DP),
        handleHeightDp = handleHeightDp.coerceIn(MIN_HANDLE_HEIGHT_DP, MAX_HANDLE_HEIGHT_DP),
        verticalPosPercent = verticalPosPercent.coerceIn(MIN_VERTICAL_POS_PERCENT, MAX_VERTICAL_POS_PERCENT),
        handleAlphaPercent = handleAlphaPercent.coerceIn(MIN_HANDLE_ALPHA_PERCENT, MAX_HANDLE_ALPHA_PERCENT),
        wheelRadiusDp = wheelRadiusDp.coerceIn(MIN_WHEEL_RADIUS_DP, MAX_WHEEL_RADIUS_DP),
        slots = DockAction.normalizeSlots(slots)
    )

    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor {
        val safe = clamped()
        return editor
            .putBoolean(PrefKeys.ENABLED, safe.enabled)
            .putString(PrefKeys.TRIGGER_SIDE, safe.triggerSide.key)
            .putInt(PrefKeys.HANDLE_WIDTH_DP, safe.handleWidthDp)
            .putInt(PrefKeys.HANDLE_HEIGHT_DP, safe.handleHeightDp)
            .putInt(PrefKeys.VERTICAL_POS_PERCENT, safe.verticalPosPercent)
            .putInt(PrefKeys.HANDLE_ALPHA_PERCENT, safe.handleAlphaPercent)
            .putInt(PrefKeys.WHEEL_RADIUS_DP, safe.wheelRadiusDp)
            .putString(PrefKeys.GLASS_STYLE, safe.glassStyle.key)
            .putBoolean(PrefKeys.HAPTIC_ENABLED, safe.hapticEnabled)
            .putBoolean(PrefKeys.HIDE_IN_LANDSCAPE, safe.hideInLandscape)
            .putString(PrefKeys.SLOTS_JSON, DockAction.serializeSlots(safe.slots))
            .putLong(PrefKeys.CONFIG_REVISION, System.currentTimeMillis())
    }

    companion object {
        const val MIN_HANDLE_WIDTH_DP = 10
        const val MAX_HANDLE_WIDTH_DP = 26
        const val DEFAULT_HANDLE_WIDTH_DP = 16

        const val MIN_HANDLE_HEIGHT_DP = 100
        const val MAX_HANDLE_HEIGHT_DP = 260
        const val DEFAULT_HANDLE_HEIGHT_DP = 176

        const val MIN_VERTICAL_POS_PERCENT = 20
        const val MAX_VERTICAL_POS_PERCENT = 85
        const val DEFAULT_VERTICAL_POS_PERCENT = 58

        const val MIN_HANDLE_ALPHA_PERCENT = 0
        const val MAX_HANDLE_ALPHA_PERCENT = 100
        const val DEFAULT_HANDLE_ALPHA_PERCENT = 38

        const val MIN_WHEEL_RADIUS_DP = 110
        const val MAX_WHEEL_RADIUS_DP = 200
        const val DEFAULT_WHEEL_RADIUS_DP = 154

        fun readFrom(prefs: SharedPreferences): FloatDockConfig {
            return FloatDockConfig(
                enabled = prefs.getBoolean(PrefKeys.ENABLED, true),
                triggerSide = TriggerSide.fromKey(prefs.getString(PrefKeys.TRIGGER_SIDE, TriggerSide.RIGHT.key)),
                handleWidthDp = prefs.getInt(PrefKeys.HANDLE_WIDTH_DP, DEFAULT_HANDLE_WIDTH_DP),
                handleHeightDp = prefs.getInt(PrefKeys.HANDLE_HEIGHT_DP, DEFAULT_HANDLE_HEIGHT_DP),
                verticalPosPercent = prefs.getInt(PrefKeys.VERTICAL_POS_PERCENT, DEFAULT_VERTICAL_POS_PERCENT),
                handleAlphaPercent = prefs.getInt(PrefKeys.HANDLE_ALPHA_PERCENT, DEFAULT_HANDLE_ALPHA_PERCENT),
                wheelRadiusDp = prefs.getInt(PrefKeys.WHEEL_RADIUS_DP, DEFAULT_WHEEL_RADIUS_DP),
                glassStyle = GlassStyle.fromKey(prefs.getString(PrefKeys.GLASS_STYLE, GlassStyle.AUTO.key)),
                hapticEnabled = prefs.getBoolean(PrefKeys.HAPTIC_ENABLED, true),
                hideInLandscape = prefs.getBoolean(PrefKeys.HIDE_IN_LANDSCAPE, true),
                slots = DockAction.deserializeSlots(prefs.getString(PrefKeys.SLOTS_JSON, null))
            ).clamped()
        }
    }
}
