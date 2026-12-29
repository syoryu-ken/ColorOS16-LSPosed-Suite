package io.github.colorosnova

import io.github.colorosnova.model.glassdock.ColorOsClassMatcher
import io.github.colorosnova.model.glassdock.GlassConfig
import io.github.colorosnova.model.glassdock.GlassPreset
import io.github.colorosnova.model.glassdock.GlassStyleCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassDockUnitTest {

    @Test
    fun glassPreset_withPreset_applies_all_defaults_and_clamps_bounds() {
        val obsidian = GlassConfig.DEFAULT.withPreset(GlassPreset.MIDNIGHT_OBSIDIAN)
        assertEquals(GlassPreset.MIDNIGHT_OBSIDIAN, obsidian.preset)
        assertEquals(GlassPreset.MIDNIGHT_OBSIDIAN.defaultCornerRadiusDp, obsidian.dockCornerRadiusDp)
        assertEquals(GlassPreset.MIDNIGHT_OBSIDIAN.defaultLightAlphaPercent, obsidian.dockLightAlphaPercent)
        assertEquals(GlassPreset.MIDNIGHT_OBSIDIAN.defaultDarkAlphaPercent, obsidian.dockDarkAlphaPercent)

        val outline = GlassConfig.DEFAULT.withPreset(GlassPreset.MINIMAL_OUTLINE)
        assertFalse(outline.dockElevationEnabled)
        assertTrue(outline.dockRimHighlightEnabled)

        val extreme = GlassConfig(
            dockCornerRadiusDp = 999,
            dockLightAlphaPercent = -5,
            dockDarkAlphaPercent = 200,
            dockHorizontalMarginDp = -10,
            dockBottomMarginDp = 100,
            desktopIconScalePercent = 200,
            notificationCardAlphaPercent = 10,
            shadeScrimDimPercent = 5
        ).clamped()

        assertEquals(GlassStyleCalculator.MAX_CORNER_RADIUS_DP, extreme.dockCornerRadiusDp)
        assertEquals(GlassStyleCalculator.MIN_DOCK_ALPHA_PERCENT, extreme.dockLightAlphaPercent)
        assertEquals(GlassStyleCalculator.MAX_DOCK_ALPHA_PERCENT, extreme.dockDarkAlphaPercent)
        assertEquals(GlassStyleCalculator.MIN_HORIZONTAL_MARGIN_DP, extreme.dockHorizontalMarginDp)
        assertEquals(GlassStyleCalculator.MAX_BOTTOM_MARGIN_DP, extreme.dockBottomMarginDp)
        assertEquals(GlassStyleCalculator.MAX_ICON_SCALE_PERCENT, extreme.desktopIconScalePercent)
        assertEquals(GlassStyleCalculator.MIN_NOTIFICATION_ALPHA_PERCENT, extreme.notificationCardAlphaPercent)
        assertEquals(GlassStyleCalculator.MIN_SCRIM_DIM_PERCENT, extreme.shadeScrimDimPercent)
    }

    @Test
    fun glassStyleCalculator_resolves_light_and_dark_dock_styles_and_rim_shadow_flags() {
        val cfg = GlassConfig.DEFAULT.withPreset(GlassPreset.COLOROS_AURORA)
        val light = GlassStyleCalculator.resolveDockGlass(cfg, isDarkMode = false)
        val dark = GlassStyleCalculator.resolveDockGlass(cfg, isDarkMode = true)

        assertFalse(light.isDarkMode)
        assertTrue(dark.isDarkMode)
        assertEquals(GlassPreset.COLOROS_AURORA.lightFillRgb, GlassStyleCalculator.extractRgb(light.fillColorArgb))
        assertEquals(GlassPreset.COLOROS_AURORA.darkFillRgb, GlassStyleCalculator.extractRgb(dark.fillColorArgb))
        assertTrue(light.strokeAlphaByte > 0)
        assertTrue(dark.elevationDp > 0f)

        val flat = cfg.copy(dockRimHighlightEnabled = false, dockElevationEnabled = false)
        val resolvedFlat = GlassStyleCalculator.resolveDockGlass(flat, isDarkMode = true)
        assertEquals(0, resolvedFlat.strokeColorArgb)
        assertEquals(0, resolvedFlat.specularTopColorArgb)
        assertEquals(0, resolvedFlat.shadowColorArgb)
        assertEquals(0f, resolvedFlat.elevationDp, 0.001f)
    }

    @Test
    fun glassStyleCalculator_resolves_icon_scale_notification_alpha_border_and_scrim() {
        val cfg = GlassConfig(
            masterEnabled = true,
            desktopIconScalePercent = 90,
            systemUiEnabled = true,
            notificationCardAlphaPercent = 80,
            notificationGlassBorderEnabled = true,
            shadeScrimDimPercent = 60
        )
        assertEquals(0.90f, GlassStyleCalculator.resolveIconScaleFactor(cfg), 0.001f)
        assertEquals(0.80f, GlassStyleCalculator.resolveNotificationCardAlpha(cfg), 0.001f)
        assertTrue(GlassStyleCalculator.resolveNotificationBorderArgb(cfg, isDarkMode = true) != 0)
        assertEquals(0.60f, GlassStyleCalculator.resolveScrimScale(cfg), 0.001f)
        assertEquals(0.48f, GlassStyleCalculator.applyScrimScale(0.80f, 0.60f), 0.001f)
        assertEquals(0f, GlassStyleCalculator.applyScrimScale(Float.NaN, 0.60f), 0.001f)

        val disabled = cfg.copy(masterEnabled = false)
        assertEquals(1.0f, GlassStyleCalculator.resolveIconScaleFactor(disabled), 0.001f)
        assertEquals(1.0f, GlassStyleCalculator.resolveNotificationCardAlpha(disabled), 0.001f)
        assertEquals(0, GlassStyleCalculator.resolveNotificationBorderArgb(disabled, isDarkMode = false))
        assertEquals(1.0f, GlassStyleCalculator.resolveScrimScale(disabled), 0.001f)
    }

    @Test
    fun classMatcher_identifies_hotseat_and_rejects_excluded_non_dock_classes() {
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.Hotseat"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.OplusHotseat"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher.DockBar"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("android.widget.FrameLayout", "oplus_hotseat"))

        // Controllers, helpers, educations, icons, and non-launcher classes must NOT match
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.HotseatPredictionController"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.HotseatEduDialog"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.HotseatIconView"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.thirdparty.app.DockView"))
    }

    @Test
    fun classMatcher_identifies_workspace_icons_and_excludes_allapps_and_folders() {
        assertTrue(ColorOsClassMatcher.isBubbleTextViewClass("com.android.launcher3.BubbleTextView"))
        assertTrue(ColorOsClassMatcher.isBubbleTextViewClass("com.oplus.launcher.OplusIconView"))
        assertFalse(ColorOsClassMatcher.isBubbleTextViewClass("com.android.launcher3.BubbleTextViewHelper"))

        assertTrue(ColorOsClassMatcher.isFolderIconClass("com.oplus.launcher.OplusFolderIcon"))
        assertFalse(ColorOsClassMatcher.isFolderIconClass("com.oplus.launcher.FolderIconController"))

        assertTrue(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.android.launcher3.Workspace"))
        assertTrue(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.android.launcher3.CellLayout"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.android.launcher3.allapps.AllAppsRecyclerView"))
        assertFalse(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.oplus.launcher.OplusFolderContent"))
    }

    @Test
    fun classMatcher_identifies_page_indicators_notifications_and_dimmable_scrim_states() {
        assertTrue(ColorOsClassMatcher.isPageIndicatorClass("com.android.launcher3.pageindicators.PageIndicatorDots"))
        assertTrue(ColorOsClassMatcher.isPageIndicatorClass("android.view.View", "workspace_page_indicator"))
        assertFalse(ColorOsClassMatcher.isPageIndicatorClass("com.oplus.launcher.FolderPageIndicator"))

        assertTrue(ColorOsClassMatcher.isNotificationRowOrBgClass("com.android.systemui.statusbar.notification.row.ExpandableNotificationRow"))
        assertTrue(ColorOsClassMatcher.isScrimControllerClass("com.android.systemui.statusbar.phone.ScrimController"))

        // Strict OLED-safe fail-closed allowlist (S-01 / S-02): ONLY UNLOCKED and SHADE_LOCKED allowed!
        assertTrue(ColorOsClassMatcher.isDimAdjustableScrimState("UNLOCKED"))
        assertTrue(ColorOsClassMatcher.isDimAdjustableScrimState("SHADE_LOCKED"))
        for (blockedState in listOf(
            null,
            "",
            "   ",
            "OFF",
            "AOD",
            "PULSING",
            "DREAMING",
            "UNINITIALIZED",
            "KEYGUARD",
            "BOUNCER",
            "BOUNCER_SCRIMMED",
            "AUTH_SCRIMMED",
            "AUTH_SCRIMMED_SHADE",
            "GLANCEABLE_HUB",
            "GLANCEABLE_HUB_OVER_DREAM",
            "BRIGHTNESS_MIRROR",
            "DOZE",
            "OPLUS_AOD"
        )) {
            assertFalse(
                "ScrimState=$blockedState MUST fail closed to false",
                ColorOsClassMatcher.isDimAdjustableScrimState(blockedState)
            )
        }
    }

    @Test
    fun classMatcher_hardened_hotseat_and_folder_widget_menu_exclusions() {
        // Non-desktop docks (edit mode, floating/freeform, recents, drawer, blur mask) MUST be rejected (L-03)
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.HotseatEditDock"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.FloatingDockView"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.RecentsDockBar"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.HotseatBlurMask"))

        // Open folders, LargeFolders, widget pickers, long-press menus, shelf/Breeno MUST be excluded (L-02)
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.android.launcher3.folder.Folder"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.oplus.launcher.LargeFolderLayout"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.oplus.launcher.BigFolderContainer"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.oplus.launcher.OplusIconMenu"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.oplus.launcher.OplusWidgetContainer"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.oplus.launcher.BreenoShelf"))

        // ShortcutAndWidgetContainer must NOT be falsely rejected by singular "widget" rule
        assertFalse(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.android.launcher3.ShortcutAndWidgetContainer"))

        // Strict desktop root requires Workspace or Hotseat, not standalone CellLayout
        assertTrue(ColorOsClassMatcher.isStrictDesktopRootAncestor("com.android.launcher3.Workspace"))
        assertTrue(ColorOsClassMatcher.isStrictDesktopRootAncestor("com.oplus.launcher.OplusHotseat"))
        assertFalse(ColorOsClassMatcher.isStrictDesktopRootAncestor("com.android.launcher3.CellLayout"))
        assertFalse(ColorOsClassMatcher.isStrictDesktopRootAncestor("com.android.launcher3.ShortcutAndWidgetContainer"))
    }
}
