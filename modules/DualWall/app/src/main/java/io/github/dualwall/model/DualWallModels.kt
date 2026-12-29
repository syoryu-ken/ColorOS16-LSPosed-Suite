package io.github.dualwall.model

import org.json.JSONArray
import org.json.JSONObject

enum class ThemeMode(val key: String, val displayName: String) {
    LIGHT("light", "亮色模式"),
    DARK("dark", "暗色模式");

    fun opposite(): ThemeMode = if (this == DARK) LIGHT else DARK

    companion object {
        fun fromDark(isDark: Boolean): ThemeMode = if (isDark) DARK else LIGHT
        fun fromKey(key: String?): ThemeMode? = entries.firstOrNull { it.key == key }
    }
}

enum class WallpaperTarget(val key: String, val flag: Int, val displayName: String) {
    HOME("home", 1 /* WallpaperManager.FLAG_SYSTEM */, "桌面壁纸"),
    LOCK("lock", 2 /* WallpaperManager.FLAG_LOCK */, "锁屏壁纸");

    companion object {
        fun fromKey(key: String?): WallpaperTarget? = entries.firstOrNull { it.key == key }
    }
}

enum class WallpaperSlot(
    val key: String,
    val mode: ThemeMode,
    val target: WallpaperTarget,
    val remoteFileName: String,
    val systemFileName: String
) {
    LIGHT_HOME("light_home", ThemeMode.LIGHT, WallpaperTarget.HOME, "light_home.jpg", "light_home.img"),
    LIGHT_LOCK("light_lock", ThemeMode.LIGHT, WallpaperTarget.LOCK, "light_lock.jpg", "light_lock.img"),
    DARK_HOME("dark_home", ThemeMode.DARK, WallpaperTarget.HOME, "dark_home.jpg", "dark_home.img"),
    DARK_LOCK("dark_lock", ThemeMode.DARK, WallpaperTarget.LOCK, "dark_lock.jpg", "dark_lock.img");

    companion object {
        fun of(mode: ThemeMode, target: WallpaperTarget): WallpaperSlot = when (mode) {
            ThemeMode.LIGHT -> if (target == WallpaperTarget.HOME) LIGHT_HOME else LIGHT_LOCK
            ThemeMode.DARK -> if (target == WallpaperTarget.HOME) DARK_HOME else DARK_LOCK
        }

        fun fromKey(key: String?): WallpaperSlot? = entries.firstOrNull { it.key == key }
    }
}

enum class SlotType(val key: String) {
    NONE("none"),
    STATIC_REMOTE("static_remote"),
    STATIC_SYSTEM("static_system"),
    LIVE("live");

    companion object {
        fun fromKey(key: String?): SlotType = entries.firstOrNull { it.key == key } ?: NONE
    }
}

data class SlotConfig(
    val type: SlotType = SlotType.NONE,
    val version: Long = 0L,
    val component: String = "",
    val label: String = "",
    val sha256: String = "",
    val colorOsLockUri: String = "",
    val inspirationThemeType: Int = -1
) {
    fun isConfigured(): Boolean = when (type) {
        SlotType.NONE -> false
        SlotType.LIVE -> component.isNotBlank()
        SlotType.STATIC_REMOTE, SlotType.STATIC_SYSTEM -> true
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type.key)
        put("version", version)
        put("component", component)
        put("label", label)
        put("sha256", sha256)
        put("colorOsLockUri", colorOsLockUri)
        put("inspirationThemeType", inspirationThemeType)
    }

    companion object {
        val EMPTY = SlotConfig()

        fun fromJson(obj: JSONObject?): SlotConfig {
            if (obj == null) return EMPTY
            return SlotConfig(
                type = SlotType.fromKey(obj.optString("type", "none")),
                version = obj.optLong("version", 0L),
                component = obj.optString("component", ""),
                label = obj.optString("label", ""),
                sha256 = obj.optString("sha256", ""),
                colorOsLockUri = obj.optString("colorOsLockUri", ""),
                inspirationThemeType = obj.optInt("inspirationThemeType", -1)
            )
        }
    }
}

data class EngineState(
    val engineReady: Boolean = false,
    val activeDarkMode: Boolean = false,
    val lastSwitchTime: Long = 0L,
    val lastSwitchReason: String = "",
    val savedDarkWallpaperDim: Int = -1,
    val frameworkInfo: String = "",
    val hooksInstalled: List<String> = emptyList(),
    val capturedSlots: Map<WallpaperSlot, SlotConfig> = emptyMap()
) {
    fun toJsonString(): String {
        val root = JSONObject()
        root.put("engineReady", engineReady)
        root.put("activeDarkMode", activeDarkMode)
        root.put("lastSwitchTime", lastSwitchTime)
        root.put("lastSwitchReason", lastSwitchReason)
        root.put("savedDarkWallpaperDim", savedDarkWallpaperDim)
        root.put("frameworkInfo", frameworkInfo)
        val hooksArr = JSONArray()
        hooksInstalled.forEach { hooksArr.put(it) }
        root.put("hooksInstalled", hooksArr)
        val slotsObj = JSONObject()
        WallpaperSlot.entries.forEach { slot ->
            capturedSlots[slot]?.let { cfg ->
                slotsObj.put(slot.key, cfg.toJson())
            }
        }
        root.put("capturedSlots", slotsObj)
        return root.toString(2)
    }

    companion object {
        fun fromJsonString(text: String?): EngineState {
            if (text.isNullOrBlank()) return EngineState()
            return try {
                val root = JSONObject(text)
                val hooksList = mutableListOf<String>()
                val hooksArr = root.optJSONArray("hooksInstalled")
                if (hooksArr != null) {
                    for (i in 0 until hooksArr.length()) {
                        hooksList.add(hooksArr.optString(i))
                    }
                }
                val slotsObj = root.optJSONObject("capturedSlots")
                val slotsMap = mutableMapOf<WallpaperSlot, SlotConfig>()
                if (slotsObj != null) {
                    WallpaperSlot.entries.forEach { slot ->
                        if (slotsObj.has(slot.key)) {
                            slotsMap[slot.key.let { WallpaperSlot.fromKey(it)!! }] =
                                SlotConfig.fromJson(slotsObj.optJSONObject(slot.key))
                        }
                    }
                }
                EngineState(
                    engineReady = root.optBoolean("engineReady", false),
                    activeDarkMode = root.optBoolean("activeDarkMode", false),
                    lastSwitchTime = root.optLong("lastSwitchTime", 0L),
                    lastSwitchReason = root.optString("lastSwitchReason", ""),
                    savedDarkWallpaperDim = root.optInt("savedDarkWallpaperDim", -1),
                    frameworkInfo = root.optString("frameworkInfo", ""),
                    hooksInstalled = hooksList,
                    capturedSlots = slotsMap
                )
            } catch (_: Throwable) {
                EngineState()
            }
        }
    }
}

object PrefKeys {
    const val PREF_GROUP = "dualwall_config"

    const val ENABLED = "enabled"
    const val AUTO_CAPTURE = "auto_capture"
    const val AUTO_DISABLE_DARK_DIM = "auto_disable_dark_dim"
    const val SYNC_COLOROS_EXTRAS = "sync_coloros_extras"
    const val APPLY_ON_BOOT = "apply_on_boot"

    const val CMD_SEQ = "cmd_seq"
    const val CMD_ACTION = "cmd_action"
    const val CMD_SLOT = "cmd_slot"

    const val ACTION_APPLY_CURRENT = "apply_current"
    const val ACTION_APPLY_LIGHT = "apply_light"
    const val ACTION_APPLY_DARK = "apply_dark"
    const val ACTION_CAPTURE_SLOT = "capture_slot"
    const val ACTION_CLEAR_SLOT = "clear_slot"
    const val ACTION_SYNC_STATUS = "sync_status"

    fun slotTypeKey(slot: WallpaperSlot) = "slot_${slot.key}_type"
    fun slotVersionKey(slot: WallpaperSlot) = "slot_${slot.key}_version"
    fun slotComponentKey(slot: WallpaperSlot) = "slot_${slot.key}_component"
    fun slotLabelKey(slot: WallpaperSlot) = "slot_${slot.key}_label"
    fun slotShaKey(slot: WallpaperSlot) = "slot_${slot.key}_sha"
}

object SystemPaths {
    const val USER0_DIR = "/data/system/users/0"
    const val DUALWALL_DIR = "/data/system/users/0/dualwall"
    const val STATE_FILE = "/data/system/users/0/dualwall/state.json"
    const val LOG_FILE = "/data/system/users/0/dualwall/engine.log"

    const val SYS_WALLPAPER = "/data/system/users/0/wallpaper"
    const val SYS_WALLPAPER_ORIG = "/data/system/users/0/wallpaper_orig"
    const val SYS_WALLPAPER_LOCK = "/data/system/users/0/wallpaper_lock"
    const val SYS_WALLPAPER_LOCK_ORIG = "/data/system/users/0/wallpaper_lock_orig"
}

object ColorOsSettings {
    /** ColorOS 16: Settings.Secure key controlling dark-mode wallpaper dimming (1=dim, 0=normal) */
    const val SECURE_DARK_WALLPAPER_DIM = "oplus_customize_settings_dark_wallpaper"

    /** ColorOS 16: Settings.Secure key for Inspiration / Flux Theme type (0=none) */
    const val SECURE_INSPIRATION_THEME_TYPE = "Setting_Inspiration_Theme_Type"

    /** ColorOS 16: Settings.System key storing lockscreen cropped URI for SystemUI/Wallpapers */
    const val SYSTEM_LOCK_WALLPAPER_URI = "systemui_lockWallpaper"

    /** AOSP/ColorOS static wallpaper renderer component */
    const val IMAGE_WALLPAPER_CLASS = "com.android.systemui.wallpapers.ImageWallpaper"
}

object FlagUtils {
    /**
     * Bitwise check for home wallpaper flag.
     * ColorOS 16 may set upper Oplus display bits (e.g., 0x11 = 0x10 | FLAG_SYSTEM, 0x12 = 0x10 | FLAG_LOCK).
     */
    fun isHomeFlag(which: Int): Boolean = (which and WallpaperTarget.HOME.flag) != 0

    /**
     * Bitwise check for lockscreen wallpaper flag.
     * Handles standard FLAG_LOCK (0x2) and ColorOS extended flags such as 0x12.
     */
    fun isLockFlag(which: Int): Boolean = (which and WallpaperTarget.LOCK.flag) != 0
}

/**
 * Resolves the active configuration for a slot given both module RemotePreferences
 * and system_server auto-captured state. The entry with the higher monotonic timestamp wins.
 */
object SlotResolver {
    fun resolve(remote: SlotConfig?, captured: SlotConfig?): SlotConfig {
        val r = remote ?: SlotConfig.EMPTY
        val c = captured ?: SlotConfig.EMPTY
        if (r.version == 0L && c.version == 0L) {
            return if (r.isConfigured()) r else c
        }
        return if (r.version >= c.version) r else c
    }
}
