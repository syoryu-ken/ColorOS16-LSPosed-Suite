package io.github.dualwall

import io.github.dualwall.model.EngineState
import io.github.dualwall.model.FlagUtils
import io.github.dualwall.model.SlotConfig
import io.github.dualwall.model.SlotResolver
import io.github.dualwall.model.SlotType
import io.github.dualwall.model.ThemeMode
import io.github.dualwall.model.WallpaperSlot
import io.github.dualwall.model.WallpaperTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualWallModelsTest {

    @Test
    fun colorOsExtendedFlags_areDecodedCorrectly() {
        // Standard AOSP flags
        assertTrue(FlagUtils.isHomeFlag(1))
        assertFalse(FlagUtils.isLockFlag(1))
        assertFalse(FlagUtils.isHomeFlag(2))
        assertTrue(FlagUtils.isLockFlag(2))
        assertTrue(FlagUtils.isHomeFlag(3))
        assertTrue(FlagUtils.isLockFlag(3))

        // ColorOS 16 com.oplus.wallpapers real dump: setWallpaper which = 0x12 (0x10 | FLAG_LOCK)
        assertFalse(FlagUtils.isHomeFlag(0x12))
        assertTrue(FlagUtils.isLockFlag(0x12))

        // ColorOS home with upper display bit 0x11 and both 0x13
        assertTrue(FlagUtils.isHomeFlag(0x11))
        assertFalse(FlagUtils.isLockFlag(0x11))
        assertTrue(FlagUtils.isHomeFlag(0x13))
        assertTrue(FlagUtils.isLockFlag(0x13))
    }

    @Test
    fun slotResolver_picksNewerTimestampBetweenRemoteAndCaptured() {
        val oldCaptured = SlotConfig(
            type = SlotType.STATIC_SYSTEM,
            version = 1000L,
            label = "系统捕获"
        )
        val newRemote = SlotConfig(
            type = SlotType.STATIC_REMOTE,
            version = 2000L,
            label = "模块相册选图"
        )
        assertEquals(newRemote, SlotResolver.resolve(newRemote, oldCaptured))

        val newerCaptured = SlotConfig(
            type = SlotType.LIVE,
            version = 3000L,
            component = "com.oplus.wallpapers/.LiveService",
            label = "系统原位自动捕获"
        )
        assertEquals(newerCaptured, SlotResolver.resolve(newRemote, newerCaptured))

        // Explicit clear in module UI (NONE with higher version) overrides older captured slot
        val clearCmd = SlotConfig(type = SlotType.NONE, version = 4000L)
        val resolvedClear = SlotResolver.resolve(clearCmd, newerCaptured)
        assertEquals(SlotType.NONE, resolvedClear.type)
        assertFalse(resolvedClear.isConfigured())
    }

    @Test
    fun engineState_jsonRoundTripPreservesAllFields() {
        val original = EngineState(
            engineReady = true,
            activeDarkMode = true,
            lastSwitchTime = 1798298732202L,
            lastSwitchReason = "mode_switch:UiMode.updateLocked",
            savedDarkWallpaperDim = 1,
            frameworkInfo = "LSPosed 2.2.1 (API 102)",
            hooksInstalled = listOf("WMS.setWallpaper", "WMS.connectLocked", "UiMode.updateLocked"),
            capturedSlots = mapOf(
                WallpaperSlot.DARK_LOCK to SlotConfig(
                    type = SlotType.STATIC_SYSTEM,
                    version = 123456L,
                    label = "系统原位自动捕获",
                    sha256 = "abcdef0123456789",
                    colorOsLockUri = "content://com.oplus.wallpapers.fileProvider/theme_path/47/cropped_lockscreen",
                    inspirationThemeType = 0
                ),
                WallpaperSlot.LIGHT_HOME to SlotConfig(
                    type = SlotType.LIVE,
                    version = 654321L,
                    component = "com.oplus.wallpapers/.FluxWallpaperService",
                    label = "灵感主题",
                    inspirationThemeType = 2
                )
            )
        )

        val json = original.toJsonString()
        val parsed = EngineState.fromJsonString(json)

        assertEquals(original, parsed)
    }

    @Test
    fun wallpaperSlotMapping_isComplete() {
        assertEquals(WallpaperSlot.LIGHT_HOME, WallpaperSlot.of(ThemeMode.LIGHT, WallpaperTarget.HOME))
        assertEquals(WallpaperSlot.LIGHT_LOCK, WallpaperSlot.of(ThemeMode.LIGHT, WallpaperTarget.LOCK))
        assertEquals(WallpaperSlot.DARK_HOME, WallpaperSlot.of(ThemeMode.DARK, WallpaperTarget.HOME))
        assertEquals(WallpaperSlot.DARK_LOCK, WallpaperSlot.of(ThemeMode.DARK, WallpaperTarget.LOCK))
    }
}
