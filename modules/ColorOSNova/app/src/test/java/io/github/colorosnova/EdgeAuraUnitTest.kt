package io.github.colorosnova

import io.github.colorosnova.model.edgeaura.AppColorResolver
import io.github.colorosnova.model.edgeaura.AuraStyle
import io.github.colorosnova.model.edgeaura.AuraTheme
import io.github.colorosnova.model.edgeaura.ChargeColorMapper
import io.github.colorosnova.model.edgeaura.EdgeAuraConfig
import io.github.colorosnova.model.edgeaura.NotificationBurstFilter
import io.github.colorosnova.model.edgeaura.NotificationFilterRules
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeAuraUnitTest {

    @Test
    fun appColorResolver_resolves_curated_brands_aliases_and_neon_palette() {
        assertEquals(10, AppColorResolver.CURATED_APPS.size)
        assertEquals(AppColorResolver.WECHAT.colorInt, AppColorResolver.resolveBrandColor("com.tencent.mm"))
        assertEquals(AppColorResolver.QQ.colorInt, AppColorResolver.resolveBrandColor("com.tencent.tim"))
        assertEquals(AppColorResolver.BILIBILI.colorInt, AppColorResolver.resolveBrandColor("com.bilibili.app.in"))
        assertEquals(AppColorResolver.TELEGRAM.colorInt, AppColorResolver.resolveBrandColor("tw.nekomimi.nekogram"))
        assertNull(AppColorResolver.resolveBrandColor("com.unknown.example"))

        val palette = AppColorResolver.buildNeonPalette(AppColorResolver.WECHAT.colorInt)
        assertEquals(5, palette.size)
        // Closed sweep loop: first and last stop match exactly
        assertEquals(palette.first(), palette.last())
        assertEquals(AppColorResolver.WECHAT.colorInt, palette[0])
    }

    @Test
    fun appColorResolver_respects_perAppColor_toggle_and_theme_fallback() {
        val enabledCfg = EdgeAuraConfig(perAppColorEnabled = true, theme = AuraTheme.CYBERPUNK)
        val wechatPalette = AppColorResolver.resolveNotificationPalette("com.tencent.mm", enabledCfg)
        assertEquals(AppColorResolver.WECHAT.colorInt, wechatPalette[0])

        val unknownPalette = AppColorResolver.resolveNotificationPalette("com.random.app", enabledCfg)
        assertArrayEquals(AuraTheme.CYBERPUNK.paletteColors(), unknownPalette)

        val disabledCfg = enabledCfg.copy(perAppColorEnabled = false)
        val forcedTheme = AppColorResolver.resolveNotificationPalette("com.tencent.mm", disabledCfg)
        assertArrayEquals(AuraTheme.CYBERPUNK.paletteColors(), forcedTheme)
    }

    @Test
    fun chargeColorMapper_maps_battery_tiers_and_clamps_out_of_range() {
        assertEquals(ChargeColorMapper.ChargeTier.LOW, ChargeColorMapper.tierForBatteryLevel(0))
        assertEquals(ChargeColorMapper.ChargeTier.LOW, ChargeColorMapper.tierForBatteryLevel(20))
        assertEquals(ChargeColorMapper.ChargeTier.MEDIUM, ChargeColorMapper.tierForBatteryLevel(21))
        assertEquals(ChargeColorMapper.ChargeTier.MEDIUM, ChargeColorMapper.tierForBatteryLevel(59))
        assertEquals(ChargeColorMapper.ChargeTier.HIGH, ChargeColorMapper.tierForBatteryLevel(60))
        assertEquals(ChargeColorMapper.ChargeTier.HIGH, ChargeColorMapper.tierForBatteryLevel(89))
        assertEquals(ChargeColorMapper.ChargeTier.FULL, ChargeColorMapper.tierForBatteryLevel(90))
        assertEquals(ChargeColorMapper.ChargeTier.FULL, ChargeColorMapper.tierForBatteryLevel(150))
        // Negative unknown level defaults to HIGH
        assertEquals(ChargeColorMapper.ChargeTier.HIGH, ChargeColorMapper.tierForBatteryLevel(-1))

        val fullPalette = ChargeColorMapper.paletteForBatteryLevel(100)
        assertEquals(5, fullPalette.size)
        assertEquals(fullPalette.first(), fullPalette.last())
    }

    @Test
    fun notificationBurstFilter_enforces_global_window_same_key_cooldown_and_clock_rollback() {
        val filter = NotificationBurstFilter(windowMs = 600L, sameKeyCooldownMs = 1500L)

        assertFalse(filter.shouldAllow("", "k1", 1000L))
        assertTrue(filter.shouldAllow("com.tencent.mm", "k1", 1000L))
        // Within global burst window (600ms) -> blocked even for different app/key
        assertFalse(filter.shouldAllow("tv.danmaku.bili", "k2", 1400L))
        // Past global window -> different key allowed
        assertTrue(filter.shouldAllow("tv.danmaku.bili", "k2", 1700L))
        // Same key k1 still within 1500ms cooldown -> blocked at 2400ms
        assertFalse(filter.shouldAllow("com.tencent.mm", "k1", 2400L))
        // Past k1 cooldown (1000 + 1500 = 2500) and past global window (1700 + 600 = 2300) -> allowed
        assertTrue(filter.shouldAllow("com.tencent.mm", "k1", 2600L))
        // Clock rollback resets state cleanly
        assertTrue(filter.shouldAllow("com.tencent.mm", "k1", 500L))
    }

    @Test
    fun notificationFilterRules_filters_system_noise_ongoing_silent_and_computes_envelope() {
        assertTrue(NotificationFilterRules.isInternalSystemNoise("com.android.systemui"))
        assertTrue(NotificationFilterRules.isInternalSystemNoise("android"))
        assertFalse(NotificationFilterRules.isInternalSystemNoise("com.tencent.mm"))

        // Group summary always ignored
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.tencent.mm",
                flags = NotificationFilterRules.FLAG_GROUP_SUMMARY,
                isOngoing = false,
                ignoreSilentOrOngoing = false
            )
        )
        // Ongoing / silent ignored when toggle enabled, allowed when disabled
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.tencent.mm",
                flags = NotificationFilterRules.FLAG_FOREGROUND_SERVICE,
                isOngoing = false,
                ignoreSilentOrOngoing = true
            )
        )
        assertFalse(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.tencent.mm",
                flags = 0,
                isOngoing = false,
                importance = 4,
                isAmbientOrSilent = false,
                ignoreSilentOrOngoing = true
            )
        )

        // Envelope alpha: 0 at start, 1 in plateau, 0 at end
        assertEquals(0f, NotificationFilterRules.computeEnvelopeAlpha(0f), 0.001f)
        assertEquals(1f, NotificationFilterRules.computeEnvelopeAlpha(0.5f), 0.001f)
        assertEquals(0f, NotificationFilterRules.computeEnvelopeAlpha(1f), 0.001f)
    }

    @Test
    fun edgeAuraConfig_clamps_non_finite_and_out_of_range_values() {
        val dirty = EdgeAuraConfig(
            style = AuraStyle.fromKey("invalid_key"),
            theme = AuraTheme.fromKey("invalid_theme"),
            strokeWidthDp = Float.NaN,
            glowIntensity = 999,
            cornerRadiusDp = -10f,
            speedMultiplier = Float.POSITIVE_INFINITY,
            durationMs = 100,
            repeatCount = 99
        ).clamped()

        assertEquals(AuraStyle.ORBIT_SWEEP, dirty.style)
        assertEquals(AuraTheme.AURORA, dirty.theme)
        assertEquals(EdgeAuraConfig.DEFAULT_STROKE_WIDTH_DP, dirty.strokeWidthDp, 0.001f)
        assertEquals(EdgeAuraConfig.MAX_GLOW_INTENSITY, dirty.glowIntensity)
        assertEquals(EdgeAuraConfig.MIN_CORNER_RADIUS_DP, dirty.cornerRadiusDp, 0.001f)
        assertEquals(EdgeAuraConfig.DEFAULT_SPEED_MULTIPLIER, dirty.speedMultiplier, 0.001f)
        assertEquals(EdgeAuraConfig.MIN_DURATION_MS, dirty.durationMs)
        assertEquals(EdgeAuraConfig.MAX_REPEAT_COUNT, dirty.repeatCount)
        assertEquals(5.0f, dirty.effectiveCyclesForOneShot(), 0.001f)
    }

    @Test
    fun notificationBurstFilter_maintains_monotonic_eviction_after_key_retrigger() {
        val filter = NotificationBurstFilter(windowMs = 100L, sameKeyCooldownMs = 500L)
        assertTrue(filter.shouldAllow("com.tencent.mm", "k1", 1_000L))
        assertTrue(filter.shouldAllow("tv.danmaku.bili", "k2", 1_200L))
        // Re-trigger k1 after cooldown so k1 moves to tail while k2 remains older at head
        assertTrue(filter.shouldAllow("com.tencent.mm", "k1", 2_000L))
        // Advance past k2 expiry (threshold = 5000 - 3000 = 2000 -> k2@1200 pruned cleanly)
        assertTrue(filter.shouldAllow("org.telegram.messenger", "k3", 5_000L))
        // k1 was updated at 2000ms -> well past cooldown at 5200ms
        assertTrue(filter.shouldAllow("com.tencent.mm", "k1", 5_200L))
    }

    @Test
    fun notificationFilterRules_blocks_coloros16_noise_stale_replays_dnd_and_suspended() {
        // ColorOS 16 system noise packages (EA-08)
        for (pkg in listOf(
            "com.oplus.battery",
            "com.oplus.powermonitor",
            "com.oplus.notificationmanager",
            "com.oplus.games",
            "com.oplus.screenrecorder",
            "com.oplus.exsystemservice"
        )) {
            assertTrue("Expected $pkg to be ignored", NotificationFilterRules.isInternalSystemNoise(pkg))
        }

        // Stale replay detection (EA-07)
        assertTrue(NotificationFilterRules.isStaleReplay(postTimeMs = 100_000L, nowWallClockMs = 120_000L))
        assertFalse(NotificationFilterRules.isStaleReplay(postTimeMs = 115_000L, nowWallClockMs = 120_000L))
        assertFalse(NotificationFilterRules.isStaleReplay(postTimeMs = 0L, nowWallClockMs = 120_000L))

        // DND interruption filter (matchesInterruptionFilter = false) always ignored even when ignoreSilentOrOngoing = false
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.tencent.mm",
                flags = 0,
                isOngoing = false,
                ignoreSilentOrOngoing = false,
                matchesInterruptionFilter = false
            )
        )
        // Suspended app notification ignored when ignoreSilentOrOngoing = true
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.tencent.mm",
                flags = 0,
                isOngoing = false,
                ignoreSilentOrOngoing = true,
                matchesInterruptionFilter = true,
                isSuspended = true
            )
        )
    }
}
