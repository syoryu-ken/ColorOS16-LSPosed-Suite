package io.github.snapboost.model

/**
 * Shared preference group and key constants shared between UI (XposedService)
 * and hooked processes (system_server & com.android.systemui).
 */
object PrefKeys {
    const val PREF_GROUP = "snapboost_config"

    const val ENABLED = "module_enabled"

    // Screenshot enhancements (com.android.systemui)
    const val SCREENSHOT_AUTO_COPY = "screenshot_auto_copy"
    const val SCREENSHOT_SILENCE_SHUTTER = "screenshot_silence_shutter"
    const val SCREENSHOT_HAPTIC_TICK = "screenshot_haptic_tick"
    const val SCREENSHOT_AUTO_CLEAN_SEC = "screenshot_auto_clean_sec"
    const val SCREENSHOT_RECENCY_MS = "screenshot_recency_ms"

    // Share sheet declutter (system_server)
    const val SHARE_FILTER_ENABLED = "share_filter_enabled"
    const val SHARE_BLACKLIST_JSON = "share_blacklist_json"
    const val SHARE_PINNED_JSON = "share_pinned_json"

    // Diagnostics
    const val VERBOSE_LOG = "verbose_log"

    const val DEFAULT_RECENCY_MS = 3000L
    const val SCOPE_SYSTEM = "system"
    const val SCOPE_SYSTEMUI = "com.android.systemui"
}
