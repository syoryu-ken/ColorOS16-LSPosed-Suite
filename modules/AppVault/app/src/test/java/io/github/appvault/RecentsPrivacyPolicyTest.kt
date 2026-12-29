package io.github.appvault

import io.github.appvault.model.AppRule
import io.github.appvault.model.AppVaultConfig
import io.github.appvault.model.PolicyResolver
import io.github.appvault.model.RecentsPrivacyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentsPrivacyPolicyTest {

    private val baseConfig = AppVaultConfig(
        globalEnabled = true,
        recentsPrivacyEnabled = true,
        recentsPrivacyMode = RecentsPrivacyMode.BLUR_OVERLAY,
        rules = mapOf(
            "com.tencent.mm" to AppRule("com.tencent.mm", recentsPrivacy = true),
            "com.tencent.weread" to AppRule("com.tencent.weread", keepAwake = true),
            "com.android.systemui" to AppRule("com.android.systemui", recentsPrivacy = true)
        )
    )

    @Test
    fun `shouldProtectRecents matches only configured packages when enabled`() {
        assertTrue(PolicyResolver.shouldProtectRecents(baseConfig, "com.tencent.mm"))
        assertTrue(PolicyResolver.shouldProtectRecents(baseConfig, "  com.tencent.mm  "))
        assertFalse(PolicyResolver.shouldProtectRecents(baseConfig, "com.tencent.weread"))
        assertFalse(PolicyResolver.shouldProtectRecents(baseConfig, "com.unknown.app"))
        assertFalse(PolicyResolver.shouldProtectRecents(baseConfig, null))
        assertFalse(PolicyResolver.shouldProtectRecents(baseConfig, "   "))
    }

    @Test
    fun `shouldProtectRecents respects global and feature switches`() {
        val globalOff = baseConfig.copy(globalEnabled = false)
        assertFalse(PolicyResolver.shouldProtectRecents(globalOff, "com.tencent.mm"))

        val privacyOff = baseConfig.copy(recentsPrivacyEnabled = false)
        assertFalse(PolicyResolver.shouldProtectRecents(privacyOff, "com.tencent.mm"))
    }

    @Test
    fun `critical system packages are never blocked in Recents even if misconfigured`() {
        for (neverBlockPkg in listOf("android", "system", "com.android.systemui")) {
            val cfg = baseConfig.withUpdatedRule(AppRule(neverBlockPkg, recentsPrivacy = true))
            assertFalse(PolicyResolver.shouldProtectRecents(cfg, neverBlockPkg))
            assertEquals(
                PolicyResolver.SNAPSHOT_MODE_REAL,
                PolicyResolver.resolveRecentsSnapshotMode(cfg, neverBlockPkg, PolicyResolver.SNAPSHOT_MODE_REAL)
            )
        }
    }

    @Test
    fun `resolveRecentsSnapshotMode maps all privacy modes accurately`() {
        // Unprotected package preserves original mode
        assertEquals(
            PolicyResolver.SNAPSHOT_MODE_REAL,
            PolicyResolver.resolveRecentsSnapshotMode(baseConfig, "com.unprotected.app", PolicyResolver.SNAPSHOT_MODE_REAL)
        )

        // BLUR_OVERLAY -> APP_THEME in system_server (with SystemUI blur backup)
        assertEquals(
            PolicyResolver.SNAPSHOT_MODE_APP_THEME,
            PolicyResolver.resolveRecentsSnapshotMode(
                baseConfig.copy(recentsPrivacyMode = RecentsPrivacyMode.BLUR_OVERLAY),
                "com.tencent.mm",
                PolicyResolver.SNAPSHOT_MODE_REAL
            )
        )

        // APP_THEME -> SNAPSHOT_MODE_APP_THEME
        assertEquals(
            PolicyResolver.SNAPSHOT_MODE_APP_THEME,
            PolicyResolver.resolveRecentsSnapshotMode(
                baseConfig.copy(recentsPrivacyMode = RecentsPrivacyMode.APP_THEME),
                "com.tencent.mm",
                PolicyResolver.SNAPSHOT_MODE_REAL
            )
        )

        // DISABLE_SNAPSHOT -> SNAPSHOT_MODE_NONE
        assertEquals(
            PolicyResolver.SNAPSHOT_MODE_NONE,
            PolicyResolver.resolveRecentsSnapshotMode(
                baseConfig.copy(recentsPrivacyMode = RecentsPrivacyMode.DISABLE_SNAPSHOT),
                "com.tencent.mm",
                PolicyResolver.SNAPSHOT_MODE_REAL
            )
        )
    }

    @Test
    fun `shouldDisableSnapshotCapture only activates for DISABLE_SNAPSHOT mode`() {
        assertFalse(
            PolicyResolver.shouldDisableSnapshotCapture(
                baseConfig.copy(recentsPrivacyMode = RecentsPrivacyMode.BLUR_OVERLAY),
                "com.tencent.mm"
            )
        )
        assertFalse(
            PolicyResolver.shouldDisableSnapshotCapture(
                baseConfig.copy(recentsPrivacyMode = RecentsPrivacyMode.APP_THEME),
                "com.tencent.mm"
            )
        )
        assertTrue(
            PolicyResolver.shouldDisableSnapshotCapture(
                baseConfig.copy(recentsPrivacyMode = RecentsPrivacyMode.DISABLE_SNAPSHOT),
                "com.tencent.mm"
            )
        )
        assertFalse(
            PolicyResolver.shouldDisableSnapshotCapture(
                baseConfig.copy(recentsPrivacyMode = RecentsPrivacyMode.DISABLE_SNAPSHOT),
                "com.unprotected.app"
            )
        )
    }

    @Test
    fun `shouldRedactCachedSnapshot redacts stale real snapshots only for protected apps`() {
        assertTrue(PolicyResolver.shouldRedactCachedSnapshot(baseConfig, "com.tencent.mm", isRealSnapshot = true))
        assertFalse(PolicyResolver.shouldRedactCachedSnapshot(baseConfig, "com.tencent.mm", isRealSnapshot = false))
        assertFalse(PolicyResolver.shouldRedactCachedSnapshot(baseConfig, "com.tencent.weread", isRealSnapshot = true))
    }

    @Test
    fun `extractPackageName handles raw packages, ComponentNames, and invalid inputs`() {
        assertEquals("com.tencent.mm", PolicyResolver.extractPackageName("com.tencent.mm"))
        assertEquals("com.tencent.mm", PolicyResolver.extractPackageName("com.tencent.mm/.ui.LauncherUI"))
        assertEquals("cmb.pb", PolicyResolver.extractPackageName("  cmb.pb/cmb.pb.MainActivity "))
        assertNull(PolicyResolver.extractPackageName(null))
        assertNull(PolicyResolver.extractPackageName(""))
        assertNull(PolicyResolver.extractPackageName("invalid_no_dot"))
    }

    @Test
    fun `RecentsPrivacyMode fromKey parses case-insensitively with BLUR_OVERLAY default`() {
        assertEquals(RecentsPrivacyMode.APP_THEME, RecentsPrivacyMode.fromKey("APP_THEME"))
        assertEquals(RecentsPrivacyMode.DISABLE_SNAPSHOT, RecentsPrivacyMode.fromKey("disable_snapshot"))
        assertEquals(RecentsPrivacyMode.BLUR_OVERLAY, RecentsPrivacyMode.fromKey("unknown_mode"))
        assertEquals(RecentsPrivacyMode.BLUR_OVERLAY, RecentsPrivacyMode.fromKey(null))
    }
}
