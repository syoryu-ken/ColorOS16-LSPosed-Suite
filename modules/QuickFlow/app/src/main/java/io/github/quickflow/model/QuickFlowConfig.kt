package io.github.quickflow.model

import android.content.SharedPreferences

object SystemPaths {
    const val QUICKFLOW_DIR = "/data/system/users/0/quickflow"
    const val ENGINE_LOG_FILE = "$QUICKFLOW_DIR/engine.log"
    const val BLOCKED_LOG_FILE = "$QUICKFLOW_DIR/blocked.log"
}

object PrefKeys {
    const val PREF_GROUP = "quickflow_config"

    // Master toggle
    const val MASTER_ENABLED = "master_enabled"

    // Pillar 1: Screen-off Volume Key Blind Control
    const val VOL_MUSIC_SKIP_ENABLED = "vol_music_skip_enabled"
    const val VOL_LONG_PRESS_MS = "vol_long_press_ms"
    const val VOL_SWAP_DIRECTION = "vol_swap_direction"
    const val VOL_HAPTIC_ENABLED = "vol_haptic_enabled"
    const val VOL_TORCH_ENABLED = "vol_torch_enabled"
    const val VOL_TORCH_KEY = "vol_torch_key"

    // Pillar 2: Status Bar Gestures
    const val SB_DOUBLE_TAP_SLEEP_ENABLED = "sb_double_tap_sleep_enabled"
    const val SB_DOUBLE_TAP_WINDOW_MS = "sb_double_tap_window_ms"
    const val SB_SLIDE_BRIGHTNESS_ENABLED = "sb_slide_brightness_enabled"
    const val SB_SLIDE_SENSITIVITY_PCT = "sb_slide_sensitivity_pct"
    const val SB_SLIDE_HAPTIC_TICKS = "sb_slide_haptic_ticks"
    const val SB_LONG_PRESS_ACTION = "sb_long_press_action"
    const val SB_LONG_PRESS_MS = "sb_long_press_ms"

    // Pillar 3: Window Freedom (FLAG_SECURE + MultiWindow/Freeform)
    const val FLAG_SECURE_BYPASS_ENABLED = "flag_secure_bypass_enabled"
    const val FLAG_SECURE_MODE = "flag_secure_mode"
    const val FLAG_SECURE_PACKAGES = "flag_secure_packages"
    const val MULTI_WINDOW_UNLOCK_ENABLED = "multi_window_unlock_enabled"

    // Pillar 4: Clipboard Silence & Quick Snippets
    const val CLIPBOARD_SILENT_ENABLED = "clipboard_silent_enabled"
    const val QUICK_SNIPPETS_JSON = "quick_snippets_json"

    // Pillar 5: Zen & Bedside Convenience
    const val NOTIF_HIDE_ADB_ENABLED = "notif_hide_adb_enabled"
    const val NOTIF_HIDE_IME_ENABLED = "notif_hide_ime_enabled"
    const val NOTIF_HIDE_BG_OVERLAY_ENABLED = "notif_hide_bg_overlay_enabled"
    const val NOTIF_KEYWORD_FILTER_ENABLED = "notif_keyword_filter_enabled"
    const val NOTIF_KEYWORD_RULES = "notif_keyword_rules"
    const val NO_WAKE_ON_CHARGE_ENABLED = "no_wake_on_charge_enabled"
    const val UNLOCK_180_ROTATION_ENABLED = "unlock_180_rotation_enabled"
}

enum class TorchKeyChoice(val key: String, val label: String) {
    VOLUME_UP("volume_up", "仅音量+"),
    VOLUME_DOWN("volume_down", "仅音量-"),
    BOTH("both", "音量±均可");

    companion object {
        fun fromKey(key: String?): TorchKeyChoice =
            entries.firstOrNull { it.key == key } ?: VOLUME_UP
    }
}

enum class StatusBarLongPressAction(val key: String, val label: String) {
    TORCH("torch", "开关手电筒"),
    TOGGLE_RINGER("toggle_ringer", "切换静音与响铃"),
    LOCK_SCREEN("lock_screen", "立即锁屏"),
    NONE("none", "关闭");

    companion object {
        fun fromKey(key: String?): StatusBarLongPressAction =
            entries.firstOrNull { it.key == key } ?: TORCH
    }
}

enum class FlagSecureMode(val key: String, val label: String) {
    GLOBAL("global", "全局生效"),
    WHITELIST("whitelist", "仅白名单生效"),
    BLACKLIST("blacklist", "全局(排除黑名单)");

    companion object {
        fun fromKey(key: String?): FlagSecureMode =
            entries.firstOrNull { it.key == key } ?: GLOBAL
    }
}

data class QuickFlowSettings(
    val masterEnabled: Boolean = true,

    // Pillar 1
    val volMusicSkipEnabled: Boolean = true,
    val volLongPressMs: Int = DEFAULT_VOL_LONG_PRESS_MS,
    val volSwapDirection: Boolean = false,
    val volHapticEnabled: Boolean = true,
    val volTorchEnabled: Boolean = true,
    val volTorchKey: TorchKeyChoice = TorchKeyChoice.VOLUME_UP,

    // Pillar 2
    val sbDoubleTapSleepEnabled: Boolean = true,
    val sbDoubleTapWindowMs: Int = DEFAULT_SB_DOUBLE_TAP_WINDOW_MS,
    val sbSlideBrightnessEnabled: Boolean = true,
    val sbSlideSensitivityPct: Int = DEFAULT_SB_SENSITIVITY_PCT,
    val sbSlideHapticTicks: Boolean = true,
    val sbLongPressAction: StatusBarLongPressAction = StatusBarLongPressAction.TORCH,
    val sbLongPressMs: Int = DEFAULT_SB_LONG_PRESS_MS,

    // Pillar 3
    val flagSecureBypassEnabled: Boolean = true,
    val flagSecureMode: FlagSecureMode = FlagSecureMode.GLOBAL,
    val flagSecurePackages: String = "",
    val multiWindowUnlockEnabled: Boolean = true,

    // Pillar 4
    val clipboardSilentEnabled: Boolean = true,

    // Pillar 5
    val notifHideAdbEnabled: Boolean = true,
    val notifHideImeEnabled: Boolean = false,
    val notifHideBgOverlayEnabled: Boolean = true,
    val notifKeywordFilterEnabled: Boolean = false,
    val notifKeywordRules: String = "",
    val noWakeOnChargeEnabled: Boolean = false,
    val unlock180RotationEnabled: Boolean = false
) {
    val sbSlideSensitivity: Float
        get() = clampSensitivityPct(sbSlideSensitivityPct) / 100f

    val parsedFlagSecurePackages: Set<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        PackageFilterRules.parsePackageSet(flagSecurePackages)
    }

    val parsedNotifRules: List<NotificationFilterEngine.KeywordRule> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        NotificationFilterEngine.compileKeywordRules(notifKeywordRules)
    }

    companion object {
        const val MIN_VOL_LONG_PRESS_MS = 250
        const val MAX_VOL_LONG_PRESS_MS = 800
        const val DEFAULT_VOL_LONG_PRESS_MS = 420

        const val MIN_SB_DOUBLE_TAP_WINDOW_MS = 220
        const val MAX_SB_DOUBLE_TAP_WINDOW_MS = 450
        const val DEFAULT_SB_DOUBLE_TAP_WINDOW_MS = 320

        const val MIN_SB_SENSITIVITY_PCT = 50
        const val MAX_SB_SENSITIVITY_PCT = 200
        const val DEFAULT_SB_SENSITIVITY_PCT = 100

        const val MIN_SB_LONG_PRESS_MS = 350
        const val MAX_SB_LONG_PRESS_MS = 900
        const val DEFAULT_SB_LONG_PRESS_MS = 550

        fun clampVolLongPressMs(ms: Int): Int =
            ms.coerceIn(MIN_VOL_LONG_PRESS_MS, MAX_VOL_LONG_PRESS_MS)

        fun clampDoubleTapWindowMs(ms: Int): Int =
            ms.coerceIn(MIN_SB_DOUBLE_TAP_WINDOW_MS, MAX_SB_DOUBLE_TAP_WINDOW_MS)

        fun clampSensitivityPct(pct: Int): Int =
            pct.coerceIn(MIN_SB_SENSITIVITY_PCT, MAX_SB_SENSITIVITY_PCT)

        fun clampSbLongPressMs(ms: Int): Int =
            ms.coerceIn(MIN_SB_LONG_PRESS_MS, MAX_SB_LONG_PRESS_MS)

        fun fromPrefs(prefs: SharedPreferences?): QuickFlowSettings {
            if (prefs == null) return QuickFlowSettings()
            return QuickFlowSettings(
                masterEnabled = prefs.getBoolean(PrefKeys.MASTER_ENABLED, true),

                volMusicSkipEnabled = prefs.getBoolean(PrefKeys.VOL_MUSIC_SKIP_ENABLED, true),
                volLongPressMs = clampVolLongPressMs(
                    prefs.getInt(PrefKeys.VOL_LONG_PRESS_MS, DEFAULT_VOL_LONG_PRESS_MS)
                ),
                volSwapDirection = prefs.getBoolean(PrefKeys.VOL_SWAP_DIRECTION, false),
                volHapticEnabled = prefs.getBoolean(PrefKeys.VOL_HAPTIC_ENABLED, true),
                volTorchEnabled = prefs.getBoolean(PrefKeys.VOL_TORCH_ENABLED, true),
                volTorchKey = TorchKeyChoice.fromKey(
                    prefs.getString(PrefKeys.VOL_TORCH_KEY, TorchKeyChoice.VOLUME_UP.key)
                ),

                sbDoubleTapSleepEnabled = prefs.getBoolean(PrefKeys.SB_DOUBLE_TAP_SLEEP_ENABLED, true),
                sbDoubleTapWindowMs = clampDoubleTapWindowMs(
                    prefs.getInt(PrefKeys.SB_DOUBLE_TAP_WINDOW_MS, DEFAULT_SB_DOUBLE_TAP_WINDOW_MS)
                ),
                sbSlideBrightnessEnabled = prefs.getBoolean(PrefKeys.SB_SLIDE_BRIGHTNESS_ENABLED, true),
                sbSlideSensitivityPct = clampSensitivityPct(
                    prefs.getInt(PrefKeys.SB_SLIDE_SENSITIVITY_PCT, DEFAULT_SB_SENSITIVITY_PCT)
                ),
                sbSlideHapticTicks = prefs.getBoolean(PrefKeys.SB_SLIDE_HAPTIC_TICKS, true),
                sbLongPressAction = StatusBarLongPressAction.fromKey(
                    prefs.getString(PrefKeys.SB_LONG_PRESS_ACTION, StatusBarLongPressAction.TORCH.key)
                ),
                sbLongPressMs = clampSbLongPressMs(
                    prefs.getInt(PrefKeys.SB_LONG_PRESS_MS, DEFAULT_SB_LONG_PRESS_MS)
                ),

                flagSecureBypassEnabled = prefs.getBoolean(PrefKeys.FLAG_SECURE_BYPASS_ENABLED, true),
                flagSecureMode = FlagSecureMode.fromKey(
                    prefs.getString(PrefKeys.FLAG_SECURE_MODE, FlagSecureMode.GLOBAL.key)
                ),
                flagSecurePackages = prefs.getString(PrefKeys.FLAG_SECURE_PACKAGES, "") ?: "",
                multiWindowUnlockEnabled = prefs.getBoolean(PrefKeys.MULTI_WINDOW_UNLOCK_ENABLED, true),

                clipboardSilentEnabled = prefs.getBoolean(PrefKeys.CLIPBOARD_SILENT_ENABLED, true),

                notifHideAdbEnabled = prefs.getBoolean(PrefKeys.NOTIF_HIDE_ADB_ENABLED, true),
                notifHideImeEnabled = prefs.getBoolean(PrefKeys.NOTIF_HIDE_IME_ENABLED, false),
                notifHideBgOverlayEnabled = prefs.getBoolean(PrefKeys.NOTIF_HIDE_BG_OVERLAY_ENABLED, true),
                notifKeywordFilterEnabled = prefs.getBoolean(PrefKeys.NOTIF_KEYWORD_FILTER_ENABLED, false),
                notifKeywordRules = prefs.getString(PrefKeys.NOTIF_KEYWORD_RULES, "") ?: "",
                noWakeOnChargeEnabled = prefs.getBoolean(PrefKeys.NO_WAKE_ON_CHARGE_ENABLED, false),
                unlock180RotationEnabled = prefs.getBoolean(PrefKeys.UNLOCK_180_ROTATION_ENABLED, false)
            )
        }
    }
}
