package io.github.keyforge.model

import org.json.JSONArray
import org.json.JSONObject

object PrefKeys {
    const val PREF_GROUP = "keyforge_config"

    const val ENABLED = "enabled"
    const val DOUBLE_POWER_ACTION = "double_power_action"
    const val DOUBLE_POWER_CUSTOM_PKG = "double_power_custom_pkg"
    const val DOUBLE_POWER_CUSTOM_LABEL = "double_power_custom_label"

    const val TRIPLE_POWER_ENABLED = "triple_power_enabled"
    const val TRIPLE_POWER_ACTION = "triple_power_action"
    const val TRIPLE_POWER_CUSTOM_PKG = "triple_power_custom_pkg"
    const val TRIPLE_POWER_CUSTOM_LABEL = "triple_power_custom_label"
    const val PROTECT_EMERGENCY_SOS = "protect_emergency_sos"

    const val VOLUME_CHORD_ENABLED = "volume_chord_enabled"
    const val VOLUME_CHORD_ACTION = "volume_chord_action"
    const val VOLUME_CHORD_CUSTOM_PKG = "volume_chord_custom_pkg"
    const val VOLUME_CHORD_CUSTOM_LABEL = "volume_chord_custom_label"

    const val TAP_TIMEOUT_MS = "tap_timeout_ms"
    const val CHORD_WINDOW_MS = "chord_window_ms"
    const val VOLUME_ANTI_MISTOUCH = "volume_anti_mistouch"
    const val HAPTIC_FEEDBACK = "haptic_feedback"
    const val SYSTEMUI_HUD_ENABLED = "systemui_hud_enabled"
    const val SCREEN_OFF_ALLOW_LAUNCH = "screen_off_allow_launch"

    const val ACTION_KEY_FEEDBACK = "io.github.keyforge.ACTION_KEY_FEEDBACK"
    const val EXTRA_TITLE = "title"
    const val EXTRA_SUBTITLE = "subtitle"
    const val EXTRA_TRIGGER_TYPE = "trigger_type"
    const val EXTRA_ACTION_ID = "action_id"
    const val EXTRA_SUCCESS = "success"

    const val SYSTEM_DIR = "/data/system/keyforge"
    const val SYSTEM_STATE_PATH = "/data/system/keyforge/state.json"
    const val SYSTEM_LOG_PATH = "/data/system/keyforge/engine.log"

    const val SCOPE_SYSTEM = "system"
    const val SCOPE_SYSTEMUI = "com.android.systemui"
}

object HardwareKeyCodes {
    const val KEYCODE_VOLUME_UP = 24
    const val KEYCODE_VOLUME_DOWN = 25
    const val KEYCODE_POWER = 26
    const val KEYCODE_MEDIA_PLAY_PAUSE = 85
}

enum class KeyAction(
    val key: String,
    val titleZh: String,
    val subtitleZh: String,
    val requiresScreenWake: Boolean
) {
    SYSTEM_DEFAULT(
        key = "system_default",
        titleZh = "系统默认",
        subtitleZh = "不拦截按键，保持 ColorOS 原始行为",
        requiresScreenWake = false
    ),
    TOGGLE_FLASHLIGHT(
        key = "toggle_flashlight",
        titleZh = "开关手电筒",
        subtitleZh = "快速点亮或熄灭后置闪光灯，支持息屏盲操",
        requiresScreenWake = false
    ),
    WECHAT_SCAN(
        key = "wechat_scan",
        titleZh = "打开微信扫一扫",
        subtitleZh = "直达微信扫码界面 (com.tencent.mm)",
        requiresScreenWake = true
    ),
    ALIPAY_PAY_CODE(
        key = "alipay_pay_code",
        titleZh = "打开支付宝付款码",
        subtitleZh = "直达支付宝收付款码 (saId=20000056)",
        requiresScreenWake = true
    ),
    ALIPAY_SCAN(
        key = "alipay_scan",
        titleZh = "打开支付宝扫一扫",
        subtitleZh = "直达支付宝扫码页面 (saId=10000007)",
        requiresScreenWake = true
    ),
    TOGGLE_SILENT(
        key = "toggle_silent",
        titleZh = "切换静音 / 响铃",
        subtitleZh = "在静音与响铃模式之间一键切换",
        requiresScreenWake = false
    ),
    TOGGLE_DARK_MODE(
        key = "toggle_dark_mode",
        titleZh = "切换深浅色模式",
        subtitleZh = "立即切换系统浅色与深色主题",
        requiresScreenWake = false
    ),
    MEDIA_PLAY_PAUSE(
        key = "media_play_pause",
        titleZh = "媒体播放 / 暂停",
        subtitleZh = "发送系统级媒体播放暂停控制事件",
        requiresScreenWake = false
    ),
    LAUNCH_CUSTOM_APP(
        key = "launch_custom_app",
        titleZh = "启动自定义应用",
        subtitleZh = "启动指定包名的目标应用程序",
        requiresScreenWake = true
    );

    val isSystemDefault: Boolean
        get() = this == SYSTEM_DEFAULT

    companion object {
        fun fromKey(raw: String?): KeyAction {
            if (raw.isNullOrBlank()) return SYSTEM_DEFAULT
            return entries.firstOrNull { it.key == raw } ?: SYSTEM_DEFAULT
        }

        val powerActionOrder: List<KeyAction> = listOf(
            TOGGLE_FLASHLIGHT,
            WECHAT_SCAN,
            ALIPAY_PAY_CODE,
            ALIPAY_SCAN,
            TOGGLE_SILENT,
            TOGGLE_DARK_MODE,
            MEDIA_PLAY_PAUSE,
            LAUNCH_CUSTOM_APP,
            SYSTEM_DEFAULT
        )

        val volumeChordActionOrder: List<KeyAction> = listOf(
            TOGGLE_FLASHLIGHT,
            TOGGLE_SILENT,
            TOGGLE_DARK_MODE,
            MEDIA_PLAY_PAUSE,
            WECHAT_SCAN,
            ALIPAY_PAY_CODE,
            ALIPAY_SCAN,
            LAUNCH_CUSTOM_APP,
            SYSTEM_DEFAULT
        )
    }
}

enum class TriggerType(val key: String, val labelZh: String) {
    DOUBLE_POWER("double_power", "电源键双击"),
    TRIPLE_POWER("triple_power", "电源键三击"),
    VOLUME_CHORD("volume_chord", "音量+ / 音量- 组合键");

    companion object {
        fun fromKey(raw: String?): TriggerType? = entries.firstOrNull { it.key == raw }
    }
}

data class KeyForgeConfig(
    val enabled: Boolean = true,
    val doublePowerAction: KeyAction = KeyAction.TOGGLE_FLASHLIGHT,
    val doublePowerCustomPkg: String = "",
    val triplePowerEnabled: Boolean = false,
    val triplePowerAction: KeyAction = KeyAction.SYSTEM_DEFAULT,
    val triplePowerCustomPkg: String = "",
    val protectEmergencySos: Boolean = true,
    val volumeChordEnabled: Boolean = true,
    val volumeChordAction: KeyAction = KeyAction.TOGGLE_FLASHLIGHT,
    val volumeChordCustomPkg: String = "",
    val tapTimeoutMs: Int = DEFAULT_TAP_TIMEOUT_MS,
    val chordWindowMs: Int = DEFAULT_CHORD_WINDOW_MS,
    val volumeAntiMistouchEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val systemUiHudEnabled: Boolean = true,
    val screenOffAllowLaunch: Boolean = true
) {
    companion object {
        const val MIN_TIMEOUT_MS = 200
        const val MAX_TIMEOUT_MS = 500
        const val DEFAULT_TAP_TIMEOUT_MS = 320
        const val DEFAULT_CHORD_WINDOW_MS = 300
    }

    fun normalized(): KeyForgeConfig = copy(
        doublePowerCustomPkg = doublePowerCustomPkg.trim(),
        triplePowerCustomPkg = triplePowerCustomPkg.trim(),
        volumeChordCustomPkg = volumeChordCustomPkg.trim(),
        tapTimeoutMs = tapTimeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS),
        chordWindowMs = chordWindowMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
    )

    fun isDoublePowerActive(): Boolean =
        enabled && !doublePowerAction.isSystemDefault

    fun isTriplePowerActive(): Boolean =
        enabled && triplePowerEnabled && !triplePowerAction.isSystemDefault

    fun isPowerMultiTapActive(): Boolean =
        isDoublePowerActive() || isTriplePowerActive()

    fun isVolumeChordActive(): Boolean =
        enabled && volumeChordEnabled && !volumeChordAction.isSystemDefault
}

data class EngineTelemetry(
    val systemHooks: List<String> = emptyList(),
    val systemReadyAtMs: Long = 0L,
    val systemUiReadyAtMs: Long = 0L,
    val triggerCount: Long = 0L,
    val lastTriggerSummary: String = "",
    val lastTriggerAtMs: Long = 0L
) {
    fun toJsonString(): String {
        val obj = JSONObject()
        obj.put("systemHooks", JSONArray(systemHooks))
        obj.put("systemReadyAtMs", systemReadyAtMs)
        obj.put("systemUiReadyAtMs", systemUiReadyAtMs)
        obj.put("triggerCount", triggerCount)
        obj.put("lastTriggerSummary", lastTriggerSummary)
        obj.put("lastTriggerAtMs", lastTriggerAtMs)
        return obj.toString(2)
    }

    companion object {
        fun fromJsonString(raw: String?): EngineTelemetry? {
            if (raw.isNullOrBlank()) return null
            return try {
                val obj = JSONObject(raw)
                val hooksArr = obj.optJSONArray("systemHooks")
                val hooks = mutableListOf<String>()
                if (hooksArr != null) {
                    for (i in 0 until hooksArr.length()) {
                        val item = hooksArr.optString(i, "")
                        if (item.isNotBlank()) hooks.add(item)
                    }
                }
                EngineTelemetry(
                    systemHooks = hooks,
                    systemReadyAtMs = obj.optLong("systemReadyAtMs", 0L),
                    systemUiReadyAtMs = obj.optLong("systemUiReadyAtMs", 0L),
                    triggerCount = obj.optLong("triggerCount", 0L),
                    lastTriggerSummary = obj.optString("lastTriggerSummary", ""),
                    lastTriggerAtMs = obj.optLong("lastTriggerAtMs", 0L)
                )
            } catch (_: Throwable) {
                null
            }
        }
    }
}
