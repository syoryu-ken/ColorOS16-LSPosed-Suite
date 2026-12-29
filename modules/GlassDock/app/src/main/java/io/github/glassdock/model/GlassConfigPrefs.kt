package io.github.glassdock.model

import android.content.SharedPreferences

/**
 * Serialization bridge between GlassConfig and LSPosed RemotePreferences / SharedPreferences.
 */
object GlassConfigPrefs {

    fun readFrom(prefs: SharedPreferences?): GlassConfig {
        if (prefs == null) return GlassConfig.DEFAULT
        val preset = GlassPreset.fromKey(prefs.getString(PrefKeys.DOCK_PRESET, GlassPreset.IOS_FROST.key))
        return GlassConfig(
            masterEnabled = prefs.getBoolean(PrefKeys.MASTER_ENABLED, true),
            dockEnabled = prefs.getBoolean(PrefKeys.DOCK_ENABLED, true),
            preset = preset,
            dockCornerRadiusDp = prefs.getInt(PrefKeys.DOCK_CORNER_RADIUS_DP, preset.defaultCornerRadiusDp),
            dockLightAlphaPercent = prefs.getInt(PrefKeys.DOCK_LIGHT_ALPHA_PERCENT, preset.defaultLightAlphaPercent),
            dockDarkAlphaPercent = prefs.getInt(PrefKeys.DOCK_DARK_ALPHA_PERCENT, preset.defaultDarkAlphaPercent),
            dockHorizontalMarginDp = prefs.getInt(PrefKeys.DOCK_HORIZONTAL_MARGIN_DP, preset.defaultHorizontalMarginDp),
            dockBottomMarginDp = prefs.getInt(PrefKeys.DOCK_BOTTOM_MARGIN_DP, preset.defaultBottomMarginDp),
            dockRimHighlightEnabled = prefs.getBoolean(PrefKeys.DOCK_RIM_HIGHLIGHT_ENABLED, preset.defaultRimEnabled),
            dockElevationEnabled = prefs.getBoolean(PrefKeys.DOCK_ELEVATION_ENABLED, preset.defaultElevationEnabled),
            hideDesktopIconLabels = prefs.getBoolean(PrefKeys.HIDE_DESKTOP_ICON_LABELS, false),
            hidePageIndicator = prefs.getBoolean(PrefKeys.HIDE_PAGE_INDICATOR, false),
            desktopIconScalePercent = prefs.getInt(PrefKeys.DESKTOP_ICON_SCALE_PERCENT, 100),
            systemUiEnabled = prefs.getBoolean(PrefKeys.SYSTEMUI_ENABLED, true),
            notificationCardAlphaPercent = prefs.getInt(PrefKeys.NOTIFICATION_CARD_ALPHA_PERCENT, 88),
            notificationGlassBorderEnabled = prefs.getBoolean(PrefKeys.NOTIFICATION_GLASS_BORDER_ENABLED, true),
            shadeScrimDimPercent = prefs.getInt(PrefKeys.SHADE_SCRIM_DIM_PERCENT, 78)
        ).clamped()
    }

    fun writeTo(prefs: SharedPreferences?, config: GlassConfig): Boolean {
        if (prefs == null) return false
        val safe = config.clamped()
        return prefs.edit()
            .putBoolean(PrefKeys.MASTER_ENABLED, safe.masterEnabled)
            .putBoolean(PrefKeys.DOCK_ENABLED, safe.dockEnabled)
            .putString(PrefKeys.DOCK_PRESET, safe.preset.key)
            .putInt(PrefKeys.DOCK_CORNER_RADIUS_DP, safe.dockCornerRadiusDp)
            .putInt(PrefKeys.DOCK_LIGHT_ALPHA_PERCENT, safe.dockLightAlphaPercent)
            .putInt(PrefKeys.DOCK_DARK_ALPHA_PERCENT, safe.dockDarkAlphaPercent)
            .putInt(PrefKeys.DOCK_HORIZONTAL_MARGIN_DP, safe.dockHorizontalMarginDp)
            .putInt(PrefKeys.DOCK_BOTTOM_MARGIN_DP, safe.dockBottomMarginDp)
            .putBoolean(PrefKeys.DOCK_RIM_HIGHLIGHT_ENABLED, safe.dockRimHighlightEnabled)
            .putBoolean(PrefKeys.DOCK_ELEVATION_ENABLED, safe.dockElevationEnabled)
            .putBoolean(PrefKeys.HIDE_DESKTOP_ICON_LABELS, safe.hideDesktopIconLabels)
            .putBoolean(PrefKeys.HIDE_PAGE_INDICATOR, safe.hidePageIndicator)
            .putInt(PrefKeys.DESKTOP_ICON_SCALE_PERCENT, safe.desktopIconScalePercent)
            .putBoolean(PrefKeys.SYSTEMUI_ENABLED, safe.systemUiEnabled)
            .putInt(PrefKeys.NOTIFICATION_CARD_ALPHA_PERCENT, safe.notificationCardAlphaPercent)
            .putBoolean(PrefKeys.NOTIFICATION_GLASS_BORDER_ENABLED, safe.notificationGlassBorderEnabled)
            .putInt(PrefKeys.SHADE_SCRIM_DIM_PERCENT, safe.shadeScrimDimPercent)
            .commit()
    }
}
