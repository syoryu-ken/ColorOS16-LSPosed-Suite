package io.github.colorosnova.model.glassdock

import android.content.SharedPreferences

object GlassConfigPrefs {

    fun readFrom(prefs: SharedPreferences?): GlassConfig {
        if (prefs == null) return GlassConfig.DEFAULT
        val preset = GlassPreset.fromKey(prefs.getString(GlassDockPrefKeys.DOCK_PRESET, GlassPreset.IOS_FROST.key))
        return GlassConfig(
            masterEnabled = prefs.getBoolean(GlassDockPrefKeys.MASTER_ENABLED, true),
            dockEnabled = prefs.getBoolean(GlassDockPrefKeys.DOCK_ENABLED, true),
            preset = preset,
            dockCornerRadiusDp = prefs.getInt(GlassDockPrefKeys.DOCK_CORNER_RADIUS_DP, preset.defaultCornerRadiusDp),
            dockLightAlphaPercent = prefs.getInt(
                GlassDockPrefKeys.DOCK_LIGHT_ALPHA_PERCENT,
                preset.defaultLightAlphaPercent
            ),
            dockDarkAlphaPercent = prefs.getInt(
                GlassDockPrefKeys.DOCK_DARK_ALPHA_PERCENT,
                preset.defaultDarkAlphaPercent
            ),
            dockHorizontalMarginDp = prefs.getInt(
                GlassDockPrefKeys.DOCK_HORIZONTAL_MARGIN_DP,
                preset.defaultHorizontalMarginDp
            ),
            dockBottomMarginDp = prefs.getInt(
                GlassDockPrefKeys.DOCK_BOTTOM_MARGIN_DP,
                preset.defaultBottomMarginDp
            ),
            dockRimHighlightEnabled = prefs.getBoolean(
                GlassDockPrefKeys.DOCK_RIM_HIGHLIGHT_ENABLED,
                preset.defaultRimEnabled
            ),
            dockElevationEnabled = prefs.getBoolean(
                GlassDockPrefKeys.DOCK_ELEVATION_ENABLED,
                preset.defaultElevationEnabled
            ),
            hideDesktopIconLabels = prefs.getBoolean(GlassDockPrefKeys.HIDE_DESKTOP_ICON_LABELS, false),
            hidePageIndicator = prefs.getBoolean(GlassDockPrefKeys.HIDE_PAGE_INDICATOR, false),
            desktopIconScalePercent = prefs.getInt(GlassDockPrefKeys.DESKTOP_ICON_SCALE_PERCENT, 100),
            systemUiEnabled = prefs.getBoolean(GlassDockPrefKeys.SYSTEMUI_ENABLED, true),
            notificationCardAlphaPercent = prefs.getInt(GlassDockPrefKeys.NOTIFICATION_CARD_ALPHA_PERCENT, 88),
            notificationGlassBorderEnabled = prefs.getBoolean(
                GlassDockPrefKeys.NOTIFICATION_GLASS_BORDER_ENABLED,
                true
            ),
            shadeScrimDimPercent = prefs.getInt(GlassDockPrefKeys.SHADE_SCRIM_DIM_PERCENT, 78)
        ).clamped()
    }

    fun writeTo(prefs: SharedPreferences?, config: GlassConfig): Boolean {
        if (prefs == null) return false
        val safe = config.clamped()
        val editor = prefs.edit()
        var dirty = false

        fun putBoolIfChanged(key: String, value: Boolean) {
            if (!prefs.contains(key) || prefs.getBoolean(key, !value) != value) {
                editor.putBoolean(key, value)
                dirty = true
            }
        }

        fun putIntIfChanged(key: String, value: Int) {
            if (!prefs.contains(key) || prefs.getInt(key, value xor 1) != value) {
                editor.putInt(key, value)
                dirty = true
            }
        }

        fun putStringIfChanged(key: String, value: String) {
            if (!prefs.contains(key) || prefs.getString(key, null) != value) {
                editor.putString(key, value)
                dirty = true
            }
        }

        putBoolIfChanged(GlassDockPrefKeys.MASTER_ENABLED, safe.masterEnabled)
        putBoolIfChanged(GlassDockPrefKeys.DOCK_ENABLED, safe.dockEnabled)
        putStringIfChanged(GlassDockPrefKeys.DOCK_PRESET, safe.preset.key)
        putIntIfChanged(GlassDockPrefKeys.DOCK_CORNER_RADIUS_DP, safe.dockCornerRadiusDp)
        putIntIfChanged(GlassDockPrefKeys.DOCK_LIGHT_ALPHA_PERCENT, safe.dockLightAlphaPercent)
        putIntIfChanged(GlassDockPrefKeys.DOCK_DARK_ALPHA_PERCENT, safe.dockDarkAlphaPercent)
        putIntIfChanged(GlassDockPrefKeys.DOCK_HORIZONTAL_MARGIN_DP, safe.dockHorizontalMarginDp)
        putIntIfChanged(GlassDockPrefKeys.DOCK_BOTTOM_MARGIN_DP, safe.dockBottomMarginDp)
        putBoolIfChanged(GlassDockPrefKeys.DOCK_RIM_HIGHLIGHT_ENABLED, safe.dockRimHighlightEnabled)
        putBoolIfChanged(GlassDockPrefKeys.DOCK_ELEVATION_ENABLED, safe.dockElevationEnabled)
        putBoolIfChanged(GlassDockPrefKeys.HIDE_DESKTOP_ICON_LABELS, safe.hideDesktopIconLabels)
        putBoolIfChanged(GlassDockPrefKeys.HIDE_PAGE_INDICATOR, safe.hidePageIndicator)
        putIntIfChanged(GlassDockPrefKeys.DESKTOP_ICON_SCALE_PERCENT, safe.desktopIconScalePercent)
        putBoolIfChanged(GlassDockPrefKeys.SYSTEMUI_ENABLED, safe.systemUiEnabled)
        putIntIfChanged(GlassDockPrefKeys.NOTIFICATION_CARD_ALPHA_PERCENT, safe.notificationCardAlphaPercent)
        putBoolIfChanged(GlassDockPrefKeys.NOTIFICATION_GLASS_BORDER_ENABLED, safe.notificationGlassBorderEnabled)
        putIntIfChanged(GlassDockPrefKeys.SHADE_SCRIM_DIM_PERCENT, safe.shadeScrimDimPercent)

        if (!dirty) return true
        return editor.commit()
    }
}
