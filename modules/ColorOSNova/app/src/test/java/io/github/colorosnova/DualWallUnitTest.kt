package io.github.colorosnova

import io.github.colorosnova.model.dualwall.DualWallArgParser
import io.github.colorosnova.model.dualwall.EngineState
import io.github.colorosnova.model.dualwall.FlagUtils
import io.github.colorosnova.model.dualwall.SlotConfig
import io.github.colorosnova.model.dualwall.SlotResolver
import io.github.colorosnova.model.dualwall.SlotType
import io.github.colorosnova.model.dualwall.ThemeMode
import io.github.colorosnova.model.dualwall.WallpaperSlot
import io.github.colorosnova.model.dualwall.WallpaperTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualWallUnitTest {

    @Test
    fun flagUtils_correctly_decodes_home_lock_and_both_flags() {
        assertTrue(FlagUtils.isHomeFlag(1))
        assertFalse(FlagUtils.isLockFlag(1))

        assertFalse(FlagUtils.isHomeFlag(2))
        assertTrue(FlagUtils.isLockFlag(2))

        assertTrue(FlagUtils.isHomeFlag(3))
        assertTrue(FlagUtils.isLockFlag(3))

        assertFalse(FlagUtils.isHomeFlag(0))
        assertFalse(FlagUtils.isLockFlag(0))
    }

    @Test
    fun wallpaperSlot_mapping_and_roundtrip_keys() {
        assertEquals(WallpaperSlot.LIGHT_HOME, WallpaperSlot.of(ThemeMode.LIGHT, WallpaperTarget.HOME))
        assertEquals(WallpaperSlot.LIGHT_LOCK, WallpaperSlot.of(ThemeMode.LIGHT, WallpaperTarget.LOCK))
        assertEquals(WallpaperSlot.DARK_HOME, WallpaperSlot.of(ThemeMode.DARK, WallpaperTarget.HOME))
        assertEquals(WallpaperSlot.DARK_LOCK, WallpaperSlot.of(ThemeMode.DARK, WallpaperTarget.LOCK))

        assertEquals(ThemeMode.DARK, ThemeMode.LIGHT.opposite())
        assertEquals(ThemeMode.LIGHT, ThemeMode.DARK.opposite())
        assertEquals(ThemeMode.DARK, ThemeMode.fromDark(true))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromDark(false))

        for (slot in WallpaperSlot.entries) {
            assertEquals(slot, WallpaperSlot.fromKey(slot.key))
        }
        assertNull(WallpaperSlot.fromKey("unknown_slot"))
    }

    @Test
    fun slotConfig_isConfigured_validation_for_all_slot_types() {
        assertFalse(SlotConfig.EMPTY.isConfigured())
        assertFalse(SlotConfig(type = SlotType.LIVE, component = "   ").isConfigured())
        assertTrue(SlotConfig(type = SlotType.LIVE, component = "com.oplus.wallpapers/.AuroraService").isConfigured())
        assertTrue(SlotConfig(type = SlotType.STATIC_REMOTE, version = 100L).isConfigured())
        assertTrue(SlotConfig(type = SlotType.STATIC_SYSTEM, version = 200L).isConfigured())
    }

    @Test
    fun slotResolver_prefers_newer_version_and_remote_on_tie() {
        val remoteOld = SlotConfig(type = SlotType.STATIC_REMOTE, version = 100L, label = "remote")
        val capturedNew = SlotConfig(type = SlotType.STATIC_SYSTEM, version = 200L, label = "captured")
        assertEquals(capturedNew, SlotResolver.resolve(remoteOld, capturedNew))

        val remoteNew = SlotConfig(type = SlotType.LIVE, version = 300L, component = "a/.B")
        assertEquals(remoteNew, SlotResolver.resolve(remoteNew, capturedNew))

        // On tie (same version), remote takes precedence
        val remoteTie = SlotConfig(type = SlotType.STATIC_REMOTE, version = 200L, label = "tie-remote")
        assertEquals(remoteTie, SlotResolver.resolve(remoteTie, capturedNew))

        // When both versions are 0, fall back to whichever is configured
        val unversionedCaptured = SlotConfig(type = SlotType.STATIC_SYSTEM, version = 0L, label = "sys")
        assertEquals(unversionedCaptured, SlotResolver.resolve(SlotConfig.EMPTY, unversionedCaptured))
    }

    @Test
    fun engineState_json_roundtrip_preserves_hooks_and_captured_slots() {
        val original = EngineState(
            engineReady = true,
            activeDarkMode = true,
            lastSwitchTime = 1735290000000L,
            lastSwitchReason = "ui_mode_change",
            savedDarkWallpaperDim = 1,
            frameworkInfo = "LSPosed 1.10 (API 102)",
            hooksInstalled = listOf("UiModeManagerService", "WallpaperManagerService"),
            capturedSlots = mapOf(
                WallpaperSlot.DARK_HOME to SlotConfig(
                    type = SlotType.STATIC_SYSTEM,
                    version = 999L,
                    label = "system_capture",
                    sha256 = "abcdef123456",
                    inspirationThemeType = 2
                ),
                WallpaperSlot.LIGHT_LOCK to SlotConfig(
                    type = SlotType.LIVE,
                    version = 888L,
                    component = "com.oplus.wallpapers/.FluxService",
                    colorOsLockUri = "content://oplus/lock"
                )
            )
        )

        val json = original.toJsonString()
        val parsed = EngineState.fromJsonString(json)

        assertEquals(original, parsed)
    }

    @Test
    fun engineState_handles_malformed_or_blank_json_gracefully() {
        assertEquals(EngineState(), EngineState.fromJsonString(null))
        assertEquals(EngineState(), EngineState.fromJsonString("   "))
        assertEquals(EngineState(), EngineState.fromJsonString("{not valid json"))
    }

    @Test
    fun dualWallArgParser_parses_4arg_wms_and_rejects_clone_user10_corruption() {
        // 4-arg AOSP setWallpaperComponentChecked(cn, pkg, userId, which)
        val primaryLock = DualWallArgParser.parseWmsCallArgs(
            "setWallpaperComponentChecked",
            listOf("cn", "com.oplus.wallpapers", 0, WallpaperTarget.LOCK.flag)
        )
        assertTrue(primaryLock.isPrimaryUser)
        assertEquals(0, primaryLock.userId)
        assertEquals(WallpaperTarget.LOCK.flag, primaryLock.which)

        // 3-arg setWallpaperComponentChecked(cn, pkg, userId=10): 10 (0x0A) must NOT be misread as FLAG_LOCK!
        val cloneUser = DualWallArgParser.parseWmsCallArgs(
            "setWallpaperComponentChecked",
            listOf("cn", "com.oplus.wallpapers", 10)
        )
        assertFalse(cloneUser.isPrimaryUser)
        assertEquals(10, cloneUser.userId)
        assertEquals(FlagUtils.FLAG_BOTH, cloneUser.which)

        // setWallpaper(..., int which, callback, int userId)
        val setWallSecondary = DualWallArgParser.parseWmsCallArgs(
            "setWallpaper",
            listOf("name", "pkg", null, false, null, WallpaperTarget.HOME.flag, null, 999)
        )
        assertFalse(setWallSecondary.isPrimaryUser)
        assertEquals(999, setWallSecondary.userId)
        assertEquals(WallpaperTarget.HOME.flag, setWallSecondary.which)

        val setWallPrimary = DualWallArgParser.parseWmsCallArgs(
            "setWallpaper",
            listOf("name", "pkg", null, false, null, WallpaperTarget.LOCK.flag, null, 0)
        )
        assertTrue(setWallPrimary.isPrimaryUser)
        assertEquals(WallpaperTarget.LOCK.flag, setWallPrimary.which)
    }

    @Test
    fun dualWallArgParser_shouldApplyOnBoot_preserves_preboot_dark_mode_delta() {
        // Scheduled sunset/sunrise changed dark mode while powered off -> MUST apply on boot
        assertTrue(
            DualWallArgParser.shouldApplyOnBoot(
                enabled = true,
                applyOnBoot = true,
                hadPersistedStateBeforeBoot = true,
                persistedDarkBeforeBoot = false,
                currentDarkNow = true
            )
        )
        // Dark mode unchanged since last run -> no redundant flash on boot
        assertFalse(
            DualWallArgParser.shouldApplyOnBoot(
                enabled = true,
                applyOnBoot = true,
                hadPersistedStateBeforeBoot = true,
                persistedDarkBeforeBoot = true,
                currentDarkNow = true
            )
        )
        // First boot with no persisted state yet -> apply
        assertTrue(
            DualWallArgParser.shouldApplyOnBoot(
                enabled = true,
                applyOnBoot = true,
                hadPersistedStateBeforeBoot = false,
                persistedDarkBeforeBoot = false,
                currentDarkNow = false
            )
        )
        // Disabled module or disabled applyOnBoot -> never apply
        assertFalse(
            DualWallArgParser.shouldApplyOnBoot(
                enabled = false,
                applyOnBoot = true,
                hadPersistedStateBeforeBoot = true,
                persistedDarkBeforeBoot = false,
                currentDarkNow = true
            )
        )
        assertFalse(
            DualWallArgParser.shouldApplyOnBoot(
                enabled = true,
                applyOnBoot = false,
                hadPersistedStateBeforeBoot = true,
                persistedDarkBeforeBoot = false,
                currentDarkNow = true
            )
        )
    }
}
