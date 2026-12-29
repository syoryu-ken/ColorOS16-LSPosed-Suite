package io.github.snapboost

import io.github.snapboost.model.ShareSheetFilterLogic
import io.github.snapboost.model.SnapBoostConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareSheetFilterLogicTest {

    private data class FakeTarget(
        val pkg: String,
        val activity: String = "$pkg.ShareActivity"
    )

    @Test
    fun shouldFilterIntentMatchesOnlyImplicitShareIntentsForNonSelfCallers() {
        val activeCfg = SnapBoostConfig(
            enabled = true,
            shareFilterEnabled = true,
            shareBlacklist = setOf("com.spam.app")
        )

        // Implicit ACTION_SEND & ACTION_SEND_MULTIPLE must be filtered
        assertTrue(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND,
                explicitPackage = null,
                hasExplicitComponent = false,
                callerIsSelf = false,
                config = activeCfg
            )
        )
        assertTrue(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND_MULTIPLE,
                explicitPackage = null,
                hasExplicitComponent = false,
                callerIsSelf = false,
                config = activeCfg
            )
        )

        // Normal non-share intents must NEVER be touched
        for (nonShareAction in listOf(
            "android.intent.action.VIEW",
            "android.intent.action.MAIN",
            "android.intent.action.CHOOSER",
            "android.intent.action.EDIT",
            null
        )) {
            assertFalse(
                "Action $nonShareAction should not be filtered",
                ShareSheetFilterLogic.shouldFilterIntent(
                    action = nonShareAction,
                    explicitPackage = null,
                    hasExplicitComponent = false,
                    callerIsSelf = false,
                    config = activeCfg
                )
            )
        }

        // Explicit package or explicit component intents must NEVER be filtered
        assertFalse(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND,
                explicitPackage = "com.spam.app",
                hasExplicitComponent = false,
                callerIsSelf = false,
                config = activeCfg
            )
        )
        assertFalse(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND,
                explicitPackage = null,
                hasExplicitComponent = true,
                callerIsSelf = false,
                config = activeCfg
            )
        )

        // SnapBoost's own ShareManagerActivity query must NEVER be filtered
        assertFalse(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND,
                explicitPackage = null,
                hasExplicitComponent = false,
                callerIsSelf = true,
                config = activeCfg
            )
        )

        // Disabled flags or empty rules short-circuit
        assertFalse(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND,
                explicitPackage = null,
                hasExplicitComponent = false,
                callerIsSelf = false,
                config = activeCfg.copy(enabled = false)
            )
        )
        assertFalse(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND,
                explicitPackage = null,
                hasExplicitComponent = false,
                callerIsSelf = false,
                config = activeCfg.copy(shareFilterEnabled = false)
            )
        )
        assertFalse(
            ShareSheetFilterLogic.shouldFilterIntent(
                action = ShareSheetFilterLogic.ACTION_SEND,
                explicitPackage = null,
                hasExplicitComponent = false,
                callerIsSelf = false,
                config = activeCfg.copy(shareBlacklist = emptySet(), sharePinned = emptyList())
            )
        )
    }

    @Test
    fun filterAndOrderTargetsRemovesBlacklistedAndPromotesPinnedInOrder() {
        val targets = listOf(
            FakeTarget("com.alpha.notes"),
            FakeTarget("com.spam.ads"),
            FakeTarget("com.chat.telegram", "com.chat.telegram.SendDirect"),
            FakeTarget("com.chat.wechat"),
            FakeTarget("com.chat.telegram", "com.chat.telegram.SendStory"),
            FakeTarget("com.bloat.browser")
        )

        val cfg = SnapBoostConfig(
            shareBlacklist = setOf("com.spam.ads", "com.bloat.browser", "com.chat.wechat"),
            sharePinned = listOf("com.chat.wechat", "com.chat.telegram")
        )

        val outcome = ShareSheetFilterLogic.filterAndOrderTargets(
            items = targets,
            config = cfg,
            packageExtractor = { it.pkg },
            activityExtractor = { it.activity }
        )

        assertTrue(outcome.changed)
        assertEquals(2, outcome.hiddenCount) // wechat is pinned so pin overrides blacklist
        assertEquals(3, outcome.pinnedItemCount)
        assertEquals(
            listOf(
                "com.chat.wechat",
                "com.chat.telegram",
                "com.chat.telegram",
                "com.alpha.notes"
            ),
            outcome.result.map { it.pkg }
        )
        assertEquals(
            listOf("com.chat.telegram.SendDirect", "com.chat.telegram.SendStory"),
            outcome.result.filter { it.pkg == "com.chat.telegram" }.map { it.activity }
        )
    }

    @Test
    fun systemPickersAndResolverActivitiesAreNeverFilteredEvenWhenBlacklisted() {
        val pickerTargets = listOf(
            FakeTarget("android", "com.android.internal.app.ChooserActivity"),
            FakeTarget("com.android.intentresolver", "com.android.intentresolver.ChooserActivity"),
            FakeTarget("com.google.android.intentresolver", "com.google.android.intentresolver.ChooserActivity"),
            FakeTarget("com.android.systemui", "com.android.systemui.SystemUIShare"),
            FakeTarget("com.oplus.resolver", "com.oplus.resolver.OplusResolverActivity"),
            FakeTarget("com.coloros.resolver", "com.coloros.resolver.OplusChooserActivity"),
            FakeTarget("io.github.snapboost", "io.github.snapboost.ui.MainActivity"),
            FakeTarget("com.oem.custompicker", "com.oem.custompicker.ResolverActivity"),
            FakeTarget("com.spam.shopping", "com.spam.shopping.ShareReceiver")
        )

        // Maliciously attempt to blacklist every single package including all protected pickers
        val adversarialConfig = SnapBoostConfig(
            shareBlacklist = pickerTargets.map { it.pkg }.toSet()
        )

        val outcome = ShareSheetFilterLogic.filterAndOrderTargets(
            items = pickerTargets,
            config = adversarialConfig,
            packageExtractor = { it.pkg },
            activityExtractor = { it.activity }
        )

        assertTrue(outcome.changed)
        assertEquals(1, outcome.hiddenCount)
        assertFalse(outcome.result.any { it.pkg == "com.spam.shopping" })
        assertEquals(8, outcome.result.size)
        assertTrue(outcome.result.any { it.pkg == "android" })
        assertTrue(outcome.result.any { it.pkg == "com.android.intentresolver" })
        assertTrue(outcome.result.any { it.pkg == "com.google.android.intentresolver" })
        assertTrue(outcome.result.any { it.pkg == "com.android.systemui" })
        assertTrue(outcome.result.any { it.pkg == "com.oplus.resolver" })
        assertTrue(outcome.result.any { it.pkg == "com.coloros.resolver" })
        assertTrue(outcome.result.any { it.pkg == "io.github.snapboost" })
        assertTrue(outcome.result.any { it.pkg == "com.oem.custompicker" })
    }

    @Test
    fun unchangedListReturnsOriginalReferenceWithChangedFalse() {
        val targets = listOf(FakeTarget("com.a.app"), FakeTarget("com.b.app"))
        val cfg = SnapBoostConfig(shareBlacklist = setOf("com.not.present"))

        val outcome = ShareSheetFilterLogic.filterAndOrderTargets(
            items = targets,
            config = cfg,
            packageExtractor = { it.pkg },
            activityExtractor = { it.activity }
        )

        assertFalse(outcome.changed)
        assertEquals(0, outcome.hiddenCount)
        assertSame(targets, outcome.result)
    }
}
