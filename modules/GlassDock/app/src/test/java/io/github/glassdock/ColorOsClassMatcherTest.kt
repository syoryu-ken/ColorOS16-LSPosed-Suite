package io.github.glassdock

import io.github.glassdock.model.ColorOsClassMatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorOsClassMatcherTest {

    @Test
    fun hotseatAndDockMatcher_matchesColorOsAndLauncher3Views() {
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.Hotseat"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.OplusHotseat"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.OplusHotseat"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.oppo.launcher.ColorHotseat"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher.DockContainer"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.OplusDockBar"))
        // Resource ID fallback for generic containers
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("android.widget.FrameLayout", "hotseat"))
        assertTrue(ColorOsClassMatcher.isHotseatOrDockClass("android.widget.LinearLayout", "oplus_hotseat"))
    }

    @Test
    fun hotseatAndDockMatcher_rejectsNonDockHelpersAndDialogs() {
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.hybridhotseat.HotseatEduDialog"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.hybridhotseat.HotseatPredictionController"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.HotseatIconView"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.oplus.launcher.HotseatDragHelper"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.android.launcher3.Hotseat\$LayoutParams"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("android.widget.FrameLayout", "content"))
        assertFalse(ColorOsClassMatcher.isHotseatOrDockClass("com.android.systemui.DockManager"))
    }

    @Test
    fun bubbleTextViewMatcher_identifiesIconsAndRejectsHelpers() {
        assertTrue(ColorOsClassMatcher.isBubbleTextViewClass("com.android.launcher3.BubbleTextView"))
        assertTrue(ColorOsClassMatcher.isBubbleTextViewClass("com.oplus.launcher.OplusBubbleTextView"))
        assertTrue(ColorOsClassMatcher.isBubbleTextViewClass("com.android.launcher3.views.OplusBubbleTextView"))
        assertTrue(ColorOsClassMatcher.isBubbleTextViewClass("com.oplus.launcher.DesktopIconView"))
        assertTrue(ColorOsClassMatcher.isFolderIconClass("com.android.launcher3.folder.FolderIcon"))
        assertTrue(ColorOsClassMatcher.isFolderIconClass("com.oplus.launcher.folder.OplusFolderIcon"))

        assertFalse(ColorOsClassMatcher.isBubbleTextViewClass("com.android.launcher3.BubbleTextViewHelper"))
        assertFalse(ColorOsClassMatcher.isBubbleTextViewClass("com.android.launcher3.search.SearchBubbleTextView"))
        assertFalse(ColorOsClassMatcher.isBubbleTextViewClass("com.android.launcher3.popup.DeepShortcutBubbleTextView"))
        assertFalse(ColorOsClassMatcher.isBubbleTextViewClass("android.widget.TextView"))
    }

    @Test
    fun iconContainerAncestors_separateDesktopFromDrawerAndSearch() {
        assertTrue(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.android.launcher3.Workspace"))
        assertTrue(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.oplus.launcher.OplusHotseat"))
        assertTrue(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.android.launcher3.CellLayout"))
        assertTrue(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.android.launcher3.ShortcutAndWidgetContainer"))

        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.android.launcher3.allapps.AllAppsContainerView"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.oplus.launcher.drawer.AppDrawerView"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.oplus.launcher.search.GlobalSearchContainer"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.android.launcher3.folder.FolderPagedView"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("com.android.launcher3.widget.WidgetsFullSheet"))
        assertTrue(ColorOsClassMatcher.isExcludedIconContainerAncestor("android.widget.FrameLayout", "apps_view_allapps"))

        assertFalse(ColorOsClassMatcher.isWorkspaceOrHotseatAncestor("com.android.launcher3.allapps.AllAppsRecyclerView"))
    }

    @Test
    fun pageIndicatorMatcher_matchesWorkspaceDotsAndRejectsFolderOrHelpers() {
        assertTrue(ColorOsClassMatcher.isPageIndicatorClass("com.android.launcher3.pageindicators.PageIndicatorDots"))
        assertTrue(ColorOsClassMatcher.isPageIndicatorClass("com.oplus.launcher.pageindicators.OplusPageIndicator"))
        assertTrue(ColorOsClassMatcher.isPageIndicatorClass("com.android.launcher3.pageindicators.WorkspacePageIndicator"))
        assertTrue(ColorOsClassMatcher.isPageIndicatorClass("android.view.View", "page_indicator"))

        assertFalse(ColorOsClassMatcher.isPageIndicatorClass("com.android.launcher3.folder.FolderPageIndicator"))
        assertFalse(ColorOsClassMatcher.isPageIndicatorClass("com.oplus.launcher.pageindicators.PageIndicatorAnimator"))
        assertFalse(ColorOsClassMatcher.isPageIndicatorClass("com.oplus.launcher.allapps.AllAppsPageIndicator"))
        assertFalse(ColorOsClassMatcher.isPageIndicatorClass("android.view.View", "folder_page_indicator"))
    }

    @Test
    fun systemUiMatchers_andScrimStateGuards() {
        assertTrue(ColorOsClassMatcher.isNotificationRowOrBgClass("com.android.systemui.statusbar.notification.row.ExpandableNotificationRow"))
        assertTrue(ColorOsClassMatcher.isNotificationRowOrBgClass("com.android.systemui.statusbar.notification.row.ActivatableNotificationView"))
        assertTrue(ColorOsClassMatcher.isNotificationRowOrBgClass("com.oplus.systemui.statusbar.notification.row.OplusNotificationBackgroundView"))
        assertTrue(ColorOsClassMatcher.isScrimControllerClass("com.android.systemui.statusbar.phone.ScrimController"))
        assertTrue(ColorOsClassMatcher.isScrimControllerClass("com.android.systemui.shade.NotificationShadeWindowView"))

        assertTrue(ColorOsClassMatcher.isDimAdjustableScrimState("SHADE_LOCKED"))
        assertTrue(ColorOsClassMatcher.isDimAdjustableScrimState("UNLOCKED"))
        assertTrue(ColorOsClassMatcher.isDimAdjustableScrimState("KEYGUARD"))
        assertTrue(ColorOsClassMatcher.isDimAdjustableScrimState("BOUNCER"))

        assertFalse(ColorOsClassMatcher.isDimAdjustableScrimState("OFF"))
        assertFalse(ColorOsClassMatcher.isDimAdjustableScrimState("AOD"))
        assertFalse(ColorOsClassMatcher.isDimAdjustableScrimState("PULSING"))
        assertFalse(ColorOsClassMatcher.isDimAdjustableScrimState("DREAMING"))
    }
}
