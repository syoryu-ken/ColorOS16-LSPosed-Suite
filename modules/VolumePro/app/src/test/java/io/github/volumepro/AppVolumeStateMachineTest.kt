package io.github.volumepro

import io.github.volumepro.model.AppVolumeRule
import io.github.volumepro.model.AppVolumeStateMachine
import io.github.volumepro.model.AppVolumeStateMachine.VolumeAction
import io.github.volumepro.model.VolumeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVolumeStateMachineTest {

    private fun baseConfig(
        masterEnabled: Boolean = true,
        appProfilesEnabled: Boolean = true,
        restoreVolumeOnExit: Boolean = true,
        mediaSteps: Int = 30
    ): VolumeConfig = VolumeConfig(
        masterEnabled = masterEnabled,
        mediaSteps = mediaSteps,
        appProfilesEnabled = appProfilesEnabled,
        restoreVolumeOnExit = restoreVolumeOnExit,
        appRules = listOf(
            AppVolumeRule("com.ss.android.ugc.aweme", "抖音", 30, enabled = true),
            AppVolumeRule("tv.danmaku.bili", "哔哩哔哩", 50, enabled = true),
            AppVolumeRule("com.tencent.mm", "微信", 0, enabled = false)
        )
    )

    @Test
    fun enterRuledApp_stayInSameApp_thenExitRestoresBaseline() {
        val sm = AppVolumeStateMachine()
        val cfg = baseConfig(mediaSteps = 30)

        // Start on launcher (non-ruled)
        assertEquals(
            VolumeAction.NoOp,
            sm.onPackageResumed("com.android.launcher", currentIndex = 21, currentMaxSteps = 30, config = cfg)
        )

        // Enter Douyin (30% -> 9/30), baseline should be captured as 21/30 (70%)
        val apply = sm.onPackageResumed("com.ss.android.ugc.aweme", currentIndex = 21, currentMaxSteps = 30, config = cfg)
        assertTrue(apply is VolumeAction.ApplyRule)
        apply as VolumeAction.ApplyRule
        assertEquals("com.ss.android.ugc.aweme", apply.packageName)
        assertEquals(30, apply.targetPercent)
        assertEquals(9, apply.targetIndex)
        assertFalse(apply.alreadyAtTarget)
        assertEquals(21, sm.savedBaselineIndex)
        assertEquals(30, sm.savedBaselineMaxSteps)

        // User manually raises volume inside Douyin and navigates to another Activity inside Douyin -> NoOp
        assertEquals(
            VolumeAction.NoOp,
            sm.onPackageResumed("com.ss.android.ugc.aweme", currentIndex = 16, currentMaxSteps = 30, config = cfg)
        )

        // Pull down SystemUI shade -> transient package ignored, state intact
        assertEquals(
            VolumeAction.NoOp,
            sm.onPackageResumed("com.android.systemui", currentIndex = 16, currentMaxSteps = 30, config = cfg)
        )
        assertEquals("com.ss.android.ugc.aweme", sm.activeRulePackage)
        assertEquals(21, sm.savedBaselineIndex)

        // Return to launcher -> restores original 21/30 (70%)
        val restore = sm.onPackageResumed("com.android.launcher", currentIndex = 16, currentMaxSteps = 30, config = cfg)
        assertTrue(restore is VolumeAction.RestorePrevious)
        restore as VolumeAction.RestorePrevious
        assertEquals("com.ss.android.ugc.aweme", restore.fromPackage)
        assertEquals("com.android.launcher", restore.toPackage)
        assertEquals(21, restore.targetIndex)
        assertEquals(70, restore.targetPercent)
        assertFalse(restore.alreadyAtTarget)
        assertNull(sm.activeRulePackage)
        assertNull(sm.savedBaselineIndex)
    }

    @Test
    fun switchBetweenTwoRuledApps_preservesOriginalPreRuleBaseline() {
        val sm = AppVolumeStateMachine()
        val cfg = baseConfig(mediaSteps = 30)

        // Baseline at 24/30 (80%) before entering first ruled app
        val first = sm.onPackageResumed("com.ss.android.ugc.aweme", currentIndex = 24, currentMaxSteps = 30, config = cfg)
        assertEquals(9, (first as VolumeAction.ApplyRule).targetIndex)
        assertEquals(24, sm.savedBaselineIndex)

        // Switch directly from Douyin (at 9/30) to Bilibili (50% -> 15/30)
        val second = sm.onPackageResumed("tv.danmaku.bili", currentIndex = 9, currentMaxSteps = 30, config = cfg)
        assertTrue(second is VolumeAction.ApplyRule)
        assertEquals(15, (second as VolumeAction.ApplyRule).targetIndex)
        // Baseline MUST remain 24/30, NOT 9/30
        assertEquals(24, sm.savedBaselineIndex)
        assertEquals("tv.danmaku.bili", sm.activeRulePackage)

        // Exit Bilibili to a non-ruled app -> restores original 24/30 (80%)
        val restore = sm.onPackageResumed("com.android.settings", currentIndex = 15, currentMaxSteps = 30, config = cfg)
        assertTrue(restore is VolumeAction.RestorePrevious)
        restore as VolumeAction.RestorePrevious
        assertEquals(24, restore.targetIndex)
        assertEquals(80, restore.targetPercent)
    }

    @Test
    fun restoreScalesBaselineProportionallyWhenStepCountChanges() {
        val sm = AppVolumeStateMachine()
        val cfg30 = baseConfig(mediaSteps = 30)

        // Enter Douyin while maxSteps=30 and current volume is 15/30 (50%)
        sm.onPackageResumed("com.ss.android.ugc.aweme", currentIndex = 15, currentMaxSteps = 30, config = cfg30)
        assertEquals(15, sm.savedBaselineIndex)
        assertEquals(30, sm.savedBaselineMaxSteps)

        // Suppose media steps changed from 30 -> 60 before user leaves Douyin
        val cfg60 = baseConfig(mediaSteps = 60)
        val restore = sm.onPackageResumed("com.android.launcher", currentIndex = 18, currentMaxSteps = 60, config = cfg60)
        assertTrue(restore is VolumeAction.RestorePrevious)
        restore as VolumeAction.RestorePrevious
        assertEquals(30, restore.targetIndex)
        assertEquals(50, restore.targetPercent)
    }

    @Test
    fun restoreDisabled_orDisabledRule_orMasterDisabled_behavesCorrectly() {
        // 1. restoreVolumeOnExit = false -> no restore action on exit
        val sm1 = AppVolumeStateMachine()
        val noRestoreCfg = baseConfig(restoreVolumeOnExit = false)
        assertTrue(
            sm1.onPackageResumed("com.ss.android.ugc.aweme", 20, 30, noRestoreCfg) is VolumeAction.ApplyRule
        )
        assertEquals(
            VolumeAction.NoOp,
            sm1.onPackageResumed("com.android.launcher", 9, 30, noRestoreCfg)
        )
        assertNull(sm1.activeRulePackage)

        // 2. Disabled rule (WeChat) is treated as non-ruled app and triggers restore when leaving Douyin
        val sm2 = AppVolumeStateMachine()
        val cfg = baseConfig(restoreVolumeOnExit = true)
        assertTrue(sm2.onPackageResumed("com.ss.android.ugc.aweme", 21, 30, cfg) is VolumeAction.ApplyRule)
        val restoredOnWeChat = sm2.onPackageResumed("com.tencent.mm", 9, 30, cfg)
        assertTrue(restoredOnWeChat is VolumeAction.RestorePrevious)
        assertEquals(21, (restoredOnWeChat as VolumeAction.RestorePrevious).targetIndex)

        // 3. Master disabled resets state and returns NoOp
        val sm3 = AppVolumeStateMachine()
        assertTrue(sm3.onPackageResumed("com.ss.android.ugc.aweme", 21, 30, cfg) is VolumeAction.ApplyRule)
        val disabledCfg = baseConfig(masterEnabled = false)
        assertEquals(
            VolumeAction.NoOp,
            sm3.onPackageResumed("com.android.launcher", 9, 30, disabledCfg)
        )
        assertNull(sm3.activeRulePackage)
        assertNull(sm3.savedBaselineIndex)
    }

    @Test
    fun alreadyAtTargetFlag_andTransientPackages() {
        val sm = AppVolumeStateMachine()
        val cfg = baseConfig(mediaSteps = 30)

        assertTrue(sm.isTransientPackage("com.android.systemui"))
        assertTrue(sm.isTransientPackage("com.oplus.exsystemservice"))
        assertTrue(sm.isTransientPackage("   "))
        assertFalse(sm.isTransientPackage("com.ss.android.ugc.aweme"))

        // Already at 9/30 when entering Douyin (30% = 9/30)
        val apply = sm.onPackageResumed("com.ss.android.ugc.aweme", currentIndex = 9, currentMaxSteps = 30, config = cfg)
        assertTrue(apply is VolumeAction.ApplyRule)
        assertTrue((apply as VolumeAction.ApplyRule).alreadyAtTarget)

        // Leaving while still at 9/30 -> restore target is 9/30 -> alreadyAtTarget = true
        val restore = sm.onPackageResumed("com.android.launcher", currentIndex = 9, currentMaxSteps = 30, config = cfg)
        assertTrue(restore is VolumeAction.RestorePrevious)
        assertTrue((restore as VolumeAction.RestorePrevious).alreadyAtTarget)
    }
}
