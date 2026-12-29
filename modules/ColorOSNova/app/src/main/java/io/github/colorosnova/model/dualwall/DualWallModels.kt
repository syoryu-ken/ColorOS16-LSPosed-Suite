package io.github.colorosnova.model.dualwall

import io.github.colorosnova.core.NovaScopes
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
                            slotsMap[slot] = SlotConfig.fromJson(slotsObj.optJSONObject(slot.key))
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

object DualWallPrefKeys {
    const val PREF_GROUP = NovaScopes.PREF_DUALWALL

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
    const val NOVA_DIR = "/data/system/users/0/colorosnova"
    const val STATE_FILE = "/data/system/users/0/colorosnova/state.json"
    const val LOG_FILE = "/data/system/users/0/colorosnova/engine.log"

    const val SYS_WALLPAPER = "/data/system/users/0/wallpaper"
    const val SYS_WALLPAPER_ORIG = "/data/system/users/0/wallpaper_orig"
    const val SYS_WALLPAPER_LOCK = "/data/system/users/0/wallpaper_lock"
    const val SYS_WALLPAPER_LOCK_ORIG = "/data/system/users/0/wallpaper_lock_orig"
}

object ColorOsSettings {
    const val SECURE_DARK_WALLPAPER_DIM = "oplus_customize_settings_dark_wallpaper"
    const val SECURE_INSPIRATION_THEME_TYPE = "Setting_Inspiration_Theme_Type"
    const val SYSTEM_LOCK_WALLPAPER_URI = "systemui_lockWallpaper"
    const val IMAGE_WALLPAPER_CLASS = "com.android.systemui.wallpapers.ImageWallpaper"
}

object FlagUtils {
    fun isHomeFlag(which: Int): Boolean = (which and WallpaperTarget.HOME.flag) != 0
    fun isLockFlag(which: Int): Boolean = (which and WallpaperTarget.LOCK.flag) != 0
    const val FLAG_BOTH: Int = 3 // FLAG_SYSTEM | FLAG_LOCK
}

data class WmsEventArgs(
    val which: Int,
    val userId: Int
) {
    val isPrimaryUser: Boolean get() = userId == 0
}

/**
 * Pure signature-aware argument parser for WallpaperManagerService hooks.
 * Prevents ColorOS clone/work-profile userIds (e.g. userId=10 = 0x0A, which has bit 0x02 set!)
 * from being misidentified as FLAG_LOCK or corrupting User 0 wallpaper slots.
 */
object DualWallArgParser {

    fun parseWmsCallArgs(methodName: String, args: List<Any?>): WmsEventArgs {
        return when (methodName) {
            "setWallpaperComponentChecked" -> {
                // AOSP Android 14-16:
                //   3-arg: (ComponentName, String callingPackage, int userId)
                //   4-arg: (ComponentName, String callingPackage, int userId, int which)
                when {
                    args.size >= 4 && args[2] is Int && args[3] is Int -> {
                        val userId = args[2] as Int
                        val rawWhich = args[3] as Int
                        val which = if (FlagUtils.isHomeFlag(rawWhich) || FlagUtils.isLockFlag(rawWhich)) {
                            rawWhich
                        } else {
                            FlagUtils.FLAG_BOTH
                        }
                        WmsEventArgs(which = which, userId = userId)
                    }
                    args.size == 3 && args[2] is Int -> {
                        WmsEventArgs(which = FlagUtils.FLAG_BOTH, userId = args[2] as Int)
                    }
                    else -> WmsEventArgs(which = FlagUtils.FLAG_BOTH, userId = 0)
                }
            }

            "setWallpaperComponent" -> {
                // AOSP: (ComponentName) or (ComponentName, int userId)
                if (args.size == 2 && args[1] is Int) {
                    WmsEventArgs(which = FlagUtils.FLAG_BOTH, userId = args[1] as Int)
                } else {
                    WmsEventArgs(which = FlagUtils.FLAG_BOTH, userId = 0)
                }
            }

            "setWallpaper" -> {
                // AOSP Android 14-16:
                // (String name, String callingPackage, Rect cropHint, boolean allowBackup,
                //  Bundle extras, int which, IWallpaperManagerCallback completion, int userId)
                val intValues = args.mapNotNull { it as? Int }
                when {
                    intValues.size >= 2 -> {
                        val userId = intValues.last()
                        val rawWhich = intValues[intValues.size - 2]
                        val which = if (FlagUtils.isHomeFlag(rawWhich) || FlagUtils.isLockFlag(rawWhich)) {
                            rawWhich
                        } else {
                            FlagUtils.FLAG_BOTH
                        }
                        WmsEventArgs(which = which, userId = userId)
                    }
                    intValues.size == 1 -> {
                        val single = intValues[0]
                        if (single in 1..0x33 && (FlagUtils.isHomeFlag(single) || FlagUtils.isLockFlag(single))) {
                            WmsEventArgs(which = single, userId = 0)
                        } else {
                            WmsEventArgs(which = FlagUtils.FLAG_BOTH, userId = single)
                        }
                    }
                    else -> WmsEventArgs(which = FlagUtils.FLAG_BOTH, userId = 0)
                }
            }

            else -> WmsEventArgs(which = 0, userId = 0)
        }
    }

    /**
     * Resolves whether APPLY_ON_BOOT should trigger a wallpaper reapply on boot/unlock.
     * Uses the persisted pre-boot dark mode snapshot (never overwritten by ensureInitialized).
     */
    fun shouldApplyOnBoot(
        enabled: Boolean,
        applyOnBoot: Boolean,
        hadPersistedStateBeforeBoot: Boolean,
        persistedDarkBeforeBoot: Boolean,
        currentDarkNow: Boolean
    ): Boolean {
        if (!enabled || !applyOnBoot) return false
        if (!hadPersistedStateBeforeBoot) return true
        return persistedDarkBeforeBoot != currentDarkNow
    }
}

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
