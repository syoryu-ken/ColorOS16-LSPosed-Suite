package io.github.colorosnova.model.glassdock

import io.github.colorosnova.core.NovaScopes

object GlassDockPrefKeys {
    const val PREF_GROUP = NovaScopes.PREF_GLASSDOCK

    const val SCOPE_LAUNCHER = NovaScopes.SCOPE_LAUNCHER
    const val SCOPE_SYSTEMUI = NovaScopes.SCOPE_SYSTEMUI
    val REQUIRED_SCOPES = listOf(SCOPE_LAUNCHER, SCOPE_SYSTEMUI)

    const val MASTER_ENABLED = "master_enabled"

    // Dock Glassmorphism
    const val DOCK_ENABLED = "dock_enabled"
    const val DOCK_PRESET = "dock_preset"
    const val DOCK_CORNER_RADIUS_DP = "dock_corner_radius_dp"
    const val DOCK_LIGHT_ALPHA_PERCENT = "dock_light_alpha_percent"
    const val DOCK_DARK_ALPHA_PERCENT = "dock_dark_alpha_percent"
    const val DOCK_HORIZONTAL_MARGIN_DP = "dock_horizontal_margin_dp"
    const val DOCK_BOTTOM_MARGIN_DP = "dock_bottom_margin_dp"
    const val DOCK_RIM_HIGHLIGHT_ENABLED = "dock_rim_highlight_enabled"
    const val DOCK_ELEVATION_ENABLED = "dock_elevation_enabled"

    // Launcher Clean Desktop Tweaks
    const val HIDE_DESKTOP_ICON_LABELS = "hide_desktop_icon_labels"
    const val HIDE_PAGE_INDICATOR = "hide_page_indicator"
    const val DESKTOP_ICON_SCALE_PERCENT = "desktop_icon_scale_percent"

    // SystemUI Glass & Card Aesthetics
    const val SYSTEMUI_ENABLED = "systemui_enabled"
    const val NOTIFICATION_CARD_ALPHA_PERCENT = "notification_card_alpha_percent"
    const val NOTIFICATION_GLASS_BORDER_ENABLED = "notification_glass_border_enabled"
    const val SHADE_SCRIM_DIM_PERCENT = "shade_scrim_dim_percent"
}

enum class GlassPreset(
    val key: String,
    val displayName: String,
    val subtitle: String,
    val lightFillRgb: Int,
    val darkFillRgb: Int,
    val lightRimRgb: Int,
    val darkRimRgb: Int,
    val lightRimAlphaPercent: Int,
    val darkRimAlphaPercent: Int,
    val defaultLightAlphaPercent: Int,
    val defaultDarkAlphaPercent: Int,
    val defaultCornerRadiusDp: Int,
    val defaultHorizontalMarginDp: Int,
    val defaultBottomMarginDp: Int,
    val defaultRimEnabled: Boolean,
    val defaultElevationEnabled: Boolean
) {
    IOS_FROST(
        key = "ios_frost",
        displayName = "iOS 灵动白雾",
        subtitle = "经典清透白雾 · 暗色烟熏玻璃",
        lightFillRgb = 0xF8FAFC,
        darkFillRgb = 0x1D222D,
        lightRimRgb = 0xFFFFFF,
        darkRimRgb = 0xFFFFFF,
        lightRimAlphaPercent = 72,
        darkRimAlphaPercent = 24,
        defaultLightAlphaPercent = 52,
        defaultDarkAlphaPercent = 48,
        defaultCornerRadiusDp = 26,
        defaultHorizontalMarginDp = 14,
        defaultBottomMarginDp = 10,
        defaultRimEnabled = true,
        defaultElevationEnabled = true
    ),
    COLOROS_AURORA(
        key = "coloros_aurora",
        displayName = "ColorOS 极光透玻",
        subtitle = "冰蓝清透高光 · 暗色深空蓝玻",
        lightFillRgb = 0xEBF5FF,
        darkFillRgb = 0x152338,
        lightRimRgb = 0xFFFFFF,
        darkRimRgb = 0x93C5FD,
        lightRimAlphaPercent = 76,
        darkRimAlphaPercent = 30,
        defaultLightAlphaPercent = 44,
        defaultDarkAlphaPercent = 52,
        defaultCornerRadiusDp = 28,
        defaultHorizontalMarginDp = 16,
        defaultBottomMarginDp = 10,
        defaultRimEnabled = true,
        defaultElevationEnabled = true
    ),
    MIDNIGHT_OBSIDIAN(
        key = "midnight_obsidian",
        displayName = "暗夜黑曜",
        subtitle = "深邃烟熏质感 · 高对比护眼玻璃",
        lightFillRgb = 0x1F2430,
        darkFillRgb = 0x0B0E14,
        lightRimRgb = 0xFFFFFF,
        darkRimRgb = 0xCBD5E1,
        lightRimAlphaPercent = 34,
        darkRimAlphaPercent = 20,
        defaultLightAlphaPercent = 38,
        defaultDarkAlphaPercent = 64,
        defaultCornerRadiusDp = 24,
        defaultHorizontalMarginDp = 14,
        defaultBottomMarginDp = 10,
        defaultRimEnabled = true,
        defaultElevationEnabled = true
    ),
    MINIMAL_OUTLINE(
        key = "minimal_outline",
        displayName = "极简细框",
        subtitle = "轻若无物透玻 · 1dp 晶莹边框",
        lightFillRgb = 0xFFFFFF,
        darkFillRgb = 0x111827,
        lightRimRgb = 0xFFFFFF,
        darkRimRgb = 0xE2E8F0,
        lightRimAlphaPercent = 82,
        darkRimAlphaPercent = 36,
        defaultLightAlphaPercent = 18,
        defaultDarkAlphaPercent = 22,
        defaultCornerRadiusDp = 28,
        defaultHorizontalMarginDp = 16,
        defaultBottomMarginDp = 10,
        defaultRimEnabled = true,
        defaultElevationEnabled = false
    );

    companion object {
        fun fromKey(key: String?): GlassPreset =
            entries.firstOrNull { it.key == key } ?: IOS_FROST
    }
}

data class GlassConfig(
    val masterEnabled: Boolean = true,
    val dockEnabled: Boolean = true,
    val preset: GlassPreset = GlassPreset.IOS_FROST,
    val dockCornerRadiusDp: Int = GlassPreset.IOS_FROST.defaultCornerRadiusDp,
    val dockLightAlphaPercent: Int = GlassPreset.IOS_FROST.defaultLightAlphaPercent,
    val dockDarkAlphaPercent: Int = GlassPreset.IOS_FROST.defaultDarkAlphaPercent,
    val dockHorizontalMarginDp: Int = GlassPreset.IOS_FROST.defaultHorizontalMarginDp,
    val dockBottomMarginDp: Int = GlassPreset.IOS_FROST.defaultBottomMarginDp,
    val dockRimHighlightEnabled: Boolean = GlassPreset.IOS_FROST.defaultRimEnabled,
    val dockElevationEnabled: Boolean = GlassPreset.IOS_FROST.defaultElevationEnabled,
    val hideDesktopIconLabels: Boolean = false,
    val hidePageIndicator: Boolean = false,
    val desktopIconScalePercent: Int = 100,
    val systemUiEnabled: Boolean = true,
    val notificationCardAlphaPercent: Int = 88,
    val notificationGlassBorderEnabled: Boolean = true,
    val shadeScrimDimPercent: Int = 78
) {
    fun clamped(): GlassConfig = copy(
        dockCornerRadiusDp = GlassStyleCalculator.clampCornerRadiusDp(dockCornerRadiusDp),
        dockLightAlphaPercent = GlassStyleCalculator.clampDockAlphaPercent(dockLightAlphaPercent),
        dockDarkAlphaPercent = GlassStyleCalculator.clampDockAlphaPercent(dockDarkAlphaPercent),
        dockHorizontalMarginDp = GlassStyleCalculator.clampHorizontalMarginDp(dockHorizontalMarginDp),
        dockBottomMarginDp = GlassStyleCalculator.clampBottomMarginDp(dockBottomMarginDp),
        desktopIconScalePercent = GlassStyleCalculator.clampIconScalePercent(desktopIconScalePercent),
        notificationCardAlphaPercent = GlassStyleCalculator.clampNotificationAlphaPercent(notificationCardAlphaPercent),
        shadeScrimDimPercent = GlassStyleCalculator.clampScrimDimPercent(shadeScrimDimPercent)
    )

    fun withPreset(targetPreset: GlassPreset): GlassConfig = copy(
        preset = targetPreset,
        dockCornerRadiusDp = targetPreset.defaultCornerRadiusDp,
        dockLightAlphaPercent = targetPreset.defaultLightAlphaPercent,
        dockDarkAlphaPercent = targetPreset.defaultDarkAlphaPercent,
        dockHorizontalMarginDp = targetPreset.defaultHorizontalMarginDp,
        dockBottomMarginDp = targetPreset.defaultBottomMarginDp,
        dockRimHighlightEnabled = targetPreset.defaultRimEnabled,
        dockElevationEnabled = targetPreset.defaultElevationEnabled
    ).clamped()

    companion object {
        val DEFAULT = GlassConfig()
    }
}
