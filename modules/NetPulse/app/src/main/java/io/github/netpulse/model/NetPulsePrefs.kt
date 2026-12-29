package io.github.netpulse.model

import android.content.SharedPreferences

/**
 * Reads and writes [NetPulseConfig] to/from LSPosed RemotePreferences or local fallback SharedPreferences.
 */
object NetPulsePrefs {

    fun read(prefs: SharedPreferences?): NetPulseConfig {
        if (prefs == null) return NetPulseConfig.DEFAULT
        return runCatching {
            NetPulseConfig(
                enabled = prefs.getBoolean(PrefKeys.ENABLED, NetPulseConfig.DEFAULT.enabled),
                displayMode = DisplayMode.fromKey(
                    prefs.getString(PrefKeys.DISPLAY_MODE, NetPulseConfig.DEFAULT.displayMode.key)
                ),
                position = BarPosition.fromKey(
                    prefs.getString(PrefKeys.POSITION, NetPulseConfig.DEFAULT.position.key)
                ),
                refreshIntervalMs = prefs.getInt(
                    PrefKeys.REFRESH_INTERVAL_MS,
                    NetPulseConfig.DEFAULT.refreshIntervalMs
                ),
                hideThresholdBps = prefs.getLong(
                    PrefKeys.HIDE_THRESHOLD_BPS,
                    NetPulseConfig.DEFAULT.hideThresholdBps
                ),
                fontSizeSp = prefs.getFloat(
                    PrefKeys.FONT_SIZE_SP,
                    NetPulseConfig.DEFAULT.fontSizeSp
                ),
                horizontalMarginDp = prefs.getInt(
                    PrefKeys.HORIZONTAL_MARGIN_DP,
                    NetPulseConfig.DEFAULT.horizontalMarginDp
                ),
                peakColorEnabled = prefs.getBoolean(
                    PrefKeys.PEAK_COLOR_ENABLED,
                    NetPulseConfig.DEFAULT.peakColorEnabled
                ),
                boldText = prefs.getBoolean(
                    PrefKeys.BOLD_TEXT,
                    NetPulseConfig.DEFAULT.boldText
                ),
                showArrows = prefs.getBoolean(
                    PrefKeys.SHOW_ARROWS,
                    NetPulseConfig.DEFAULT.showArrows
                ),
                swapLines = prefs.getBoolean(
                    PrefKeys.SWAP_LINES,
                    NetPulseConfig.DEFAULT.swapLines
                ),
                hideSystemSpeed = prefs.getBoolean(
                    PrefKeys.HIDE_SYSTEM_SPEED,
                    NetPulseConfig.DEFAULT.hideSystemSpeed
                )
            ).sanitized()
        }.getOrDefault(NetPulseConfig.DEFAULT)
    }

    fun write(prefs: SharedPreferences?, config: NetPulseConfig): Boolean {
        if (prefs == null) return false
        val safe = config.sanitized()
        return runCatching {
            prefs.edit()
                .putBoolean(PrefKeys.ENABLED, safe.enabled)
                .putString(PrefKeys.DISPLAY_MODE, safe.displayMode.key)
                .putString(PrefKeys.POSITION, safe.position.key)
                .putInt(PrefKeys.REFRESH_INTERVAL_MS, safe.refreshIntervalMs)
                .putLong(PrefKeys.HIDE_THRESHOLD_BPS, safe.hideThresholdBps)
                .putFloat(PrefKeys.FONT_SIZE_SP, safe.fontSizeSp)
                .putInt(PrefKeys.HORIZONTAL_MARGIN_DP, safe.horizontalMarginDp)
                .putBoolean(PrefKeys.PEAK_COLOR_ENABLED, safe.peakColorEnabled)
                .putBoolean(PrefKeys.BOLD_TEXT, safe.boldText)
                .putBoolean(PrefKeys.SHOW_ARROWS, safe.showArrows)
                .putBoolean(PrefKeys.SWAP_LINES, safe.swapLines)
                .putBoolean(PrefKeys.HIDE_SYSTEM_SPEED, safe.hideSystemSpeed)
                .commit()
        }.getOrDefault(false)
    }
}
