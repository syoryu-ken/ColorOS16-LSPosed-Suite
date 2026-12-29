package io.github.appvault

import io.github.appvault.data.AppVaultRepository
import io.github.appvault.model.AppRule
import io.github.appvault.model.AppVaultConfig
import io.github.appvault.model.ConfigPreferencesCodec
import io.github.appvault.model.PrefKeys
import io.github.appvault.model.PresetLibrary
import io.github.appvault.model.RecentsPrivacyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RulePersistenceTest {

    @Test
    fun `AppRule normalization clamps Hz and clears Hz when highRefresh disabled`() {
        val clampedHigh = AppRule(
            packageName = "  com.tencent.mm  ",
            highRefreshRate = true,
            preferredHz = 240
        ).normalized()
        assertEquals("com.tencent.mm", clampedHigh.packageName)
        assertEquals(144, clampedHigh.preferredHz)

        val clampedLow = AppRule(
            packageName = "com.example.app",
            highRefreshRate = true,
            preferredHz = 30
        ).normalized()
        assertEquals(60, clampedLow.preferredHz)

        val clearedWhenDisabled = AppRule(
            packageName = "com.example.app",
            recentsPrivacy = true,
            highRefreshRate = false,
            preferredHz = 120
        ).normalized()
        assertEquals(0, clearedWhenDisabled.preferredHz)
        assertTrue(clearedWhenDisabled.hasAnyRule)
    }

    @Test
    fun `rules JSON round-trip preserves all fields and prunes empty rules`() {
        val config = AppVaultConfig()
            .withUpdatedRule(
                AppRule(
                    packageName = "com.tencent.mm",
                    recentsPrivacy = true,
                    keepAwake = false,
                    highRefreshRate = true,
                    preferredHz = 120
                )
            )
            .withUpdatedRule(
                AppRule(
                    packageName = "com.tencent.weread",
                    recentsPrivacy = false,
                    keepAwake = true,
                    highRefreshRate = false
                )
            )
            .withUpdatedRule(
                AppRule(packageName = "com.empty.rule")
            )

        assertEquals(2, config.configuredAppCount)
        val json = config.toRulesJson()
        val parsed = AppVaultConfig.parseRulesJson(json)

        assertEquals(2, parsed.size)
        assertEquals(
            AppRule("com.tencent.mm", recentsPrivacy = true, keepAwake = false, highRefreshRate = true, preferredHz = 120),
            parsed["com.tencent.mm"]
        )
        assertEquals(
            AppRule("com.tencent.weread", recentsPrivacy = false, keepAwake = true, highRefreshRate = false, preferredHz = 0),
            parsed["com.tencent.weread"]
        )
        assertFalse(parsed.containsKey("com.empty.rule"))
    }

    @Test
    fun `parseRulesJson tolerates legacy verbose keys and malformed JSON`() {
        val legacyJson = """{"com.eg.android.AlipayGphone":{"recentsPrivacy":true,"keepAwake":true,"highRefreshRate":true,"preferredHz":144}}"""
        val parsed = AppVaultConfig.parseRulesJson(legacyJson)
        assertEquals(1, parsed.size)
        val rule = parsed["com.eg.android.AlipayGphone"]!!
        assertTrue(rule.recentsPrivacy)
        assertTrue(rule.keepAwake)
        assertTrue(rule.highRefreshRate)
        assertEquals(144, rule.preferredHz)

        assertTrue(AppVaultConfig.parseRulesJson(null).isEmpty())
        assertTrue(AppVaultConfig.parseRulesJson("").isEmpty())
        assertTrue(AppVaultConfig.parseRulesJson("{broken-json").isEmpty())
    }

    @Test
    fun `ConfigPreferencesCodec round-trips complete config and increments version`() {
        val prefs = InMemorySharedPreferences()
        assertFalse(ConfigPreferencesCodec.hasPersistedConfig(prefs))

        val original = AppVaultConfig(
            globalEnabled = true,
            recentsPrivacyEnabled = true,
            recentsPrivacyMode = RecentsPrivacyMode.APP_THEME,
            keepAwakeEnabled = false,
            refreshRateEnabled = true,
            global120HzAllApps = true,
            defaultTargetHz = 144,
            verboseLog = true,
            rules = mapOf(
                "com.tencent.mm" to AppRule("com.tencent.mm", recentsPrivacy = true),
                "com.qidian.QDReader" to AppRule("com.qidian.QDReader", keepAwake = true, highRefreshRate = true, preferredHz = 90)
            )
        )

        val v1 = ConfigPreferencesCodec.write(prefs, original, commitSync = true)
        assertEquals(1L, v1)
        assertTrue(ConfigPreferencesCodec.hasPersistedConfig(prefs))

        val restored = ConfigPreferencesCodec.read(prefs)
        assertEquals(original, restored)

        val v2 = ConfigPreferencesCodec.write(prefs, restored.copy(globalEnabled = false))
        assertEquals(2L, v2)
        assertFalse(ConfigPreferencesCodec.read(prefs).globalEnabled)
    }

    @Test
    fun `AppVaultRepository synchronizes local config to empty RemotePreferences on bind`() {
        val localPrefs = InMemorySharedPreferences()
        val uiPrefs = InMemorySharedPreferences()
        val remotePrefs = InMemorySharedPreferences()

        val repo = AppVaultRepository(localPrefs, uiPrefs)
        repo.toggleRecentsPrivacy("com.tencent.mm")
        repo.toggleKeepAwake("com.tencent.weread")
        repo.toggleHighRefreshRate("com.bilibili.app.in")

        val synced = repo.attachRemotePreferences(remotePrefs)
        assertTrue(repo.isRemoteAttached)
        assertEquals(1, synced.recentsProtectedCount)
        assertEquals(1, synced.keepAwakeCount)
        assertEquals(1, synced.highRefreshCount)

        // RemotePreferences must now contain all 3 rules for system_server hooks to read
        val remoteRead = ConfigPreferencesCodec.read(remotePrefs)
        assertEquals(synced, remoteRead)
    }

    @Test
    fun `AppVaultRepository prefers newer RemotePreferences and mirrors to local`() {
        val localPrefs = InMemorySharedPreferences()
        val uiPrefs = InMemorySharedPreferences()
        val remotePrefs = InMemorySharedPreferences()

        // Seed remote with version 2
        val remoteConfig = AppVaultConfig(
            recentsPrivacyMode = RecentsPrivacyMode.DISABLE_SNAPSHOT,
            rules = mapOf("cmb.pb" to AppRule("cmb.pb", recentsPrivacy = true))
        )
        ConfigPreferencesCodec.write(remotePrefs, remoteConfig, commitSync = true)
        ConfigPreferencesCodec.write(remotePrefs, remoteConfig, commitSync = true)

        val repo = AppVaultRepository(localPrefs, uiPrefs)
        repo.toggleKeepAwake("com.local.only") // local version = 1

        val resolved = repo.attachRemotePreferences(remotePrefs)
        assertEquals(RecentsPrivacyMode.DISABLE_SNAPSHOT, resolved.recentsPrivacyMode)
        assertTrue(resolved.ruleFor("cmb.pb").recentsPrivacy)
        assertFalse(resolved.ruleFor("com.local.only").keepAwake)
        assertEquals(resolved, ConfigPreferencesCodec.read(localPrefs))
    }

    @Test
    fun `AppVaultRepository updates propagate live to RemotePreferences listener`() {
        val localPrefs = InMemorySharedPreferences()
        val uiPrefs = InMemorySharedPreferences()
        val remotePrefs = InMemorySharedPreferences()

        val changedKeys = mutableListOf<String?>()
        remotePrefs.registerOnSharedPreferenceChangeListener { _, key ->
            changedKeys.add(key)
        }

        val repo = AppVaultRepository(localPrefs, uiPrefs)
        repo.attachRemotePreferences(remotePrefs)
        changedKeys.clear()

        repo.toggleRecentsPrivacy("com.eg.android.AlipayGphone")
        assertTrue(changedKeys.contains(PrefKeys.KEY_RULES_JSON))
        assertTrue(ConfigPreferencesCodec.read(remotePrefs).ruleFor("com.eg.android.AlipayGphone").recentsPrivacy)

        repo.clearAllRules()
        assertEquals(0, ConfigPreferencesCodec.read(remotePrefs).configuredAppCount)
    }

    @Test
    fun `PresetLibrary applies installed subset or core fallback and toggles global 120Hz`() {
        val localPrefs = InMemorySharedPreferences()
        val uiPrefs = InMemorySharedPreferences()
        val repo = AppVaultRepository(localPrefs, uiPrefs)

        // Installed apps include 2 extended privacy apps
        val installed = setOf("com.tencent.mm", "org.telegram.messenger", "com.random.game")
        val privacyRes = repo.applyPreset(PresetLibrary.PresetType.PRIVACY_COMMON, installed)
        assertEquals(listOf("com.tencent.mm", "org.telegram.messenger"), privacyRes.matchedPackages)
        assertEquals(2, privacyRes.newlyEnabledCount)
        assertTrue(repo.currentConfig.ruleFor("com.tencent.mm").recentsPrivacy)
        assertTrue(repo.currentConfig.ruleFor("org.telegram.messenger").recentsPrivacy)

        // Clean device with no matching reading apps falls back to READING_CORE_PACKAGES
        val readingRes = repo.applyPreset(PresetLibrary.PresetType.READING_KEEP_AWAKE, setOf("com.random.game"))
        assertEquals(PresetLibrary.READING_CORE_PACKAGES, readingRes.matchedPackages)
        assertEquals(PresetLibrary.READING_CORE_PACKAGES.size, readingRes.newlyEnabledCount)

        // Global 120Hz preset toggles on then off
        val onRes = repo.applyPreset(PresetLibrary.PresetType.ALL_APPS_120HZ, installed)
        assertEquals(true, onRes.globalToggleState)
        assertTrue(repo.currentConfig.global120HzAllApps)

        val offRes = repo.applyPreset(PresetLibrary.PresetType.ALL_APPS_120HZ, installed)
        assertEquals(false, offRes.globalToggleState)
        assertFalse(repo.currentConfig.global120HzAllApps)
    }

    @Test
    fun `showSystemApps preference persists independently`() {
        val repo = AppVaultRepository(InMemorySharedPreferences(), InMemorySharedPreferences())
        assertFalse(repo.isShowSystemApps())
        repo.setShowSystemApps(true)
        assertTrue(repo.isShowSystemApps())
    }
}
