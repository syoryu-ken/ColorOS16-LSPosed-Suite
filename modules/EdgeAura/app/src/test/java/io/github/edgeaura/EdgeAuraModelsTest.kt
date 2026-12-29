package io.github.edgeaura

import io.github.edgeaura.model.AppColorResolver
import io.github.edgeaura.model.AuraStyle
import io.github.edgeaura.model.AuraTheme
import io.github.edgeaura.model.ChargeColorMapper
import io.github.edgeaura.model.EdgeAuraConfig
import io.github.edgeaura.model.NotificationBurstFilter
import io.github.edgeaura.model.NotificationFilterRules
import io.github.edgeaura.model.PrefKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeAuraModelsTest {

    @Test
    fun perAppColorsMatchAllCuratedPackages() {
        val expected = mapOf(
            "com.tencent.mm" to 0xFF07C160.toInt(),
            "com.tencent.mobileqq" to 0xFF12B7F5.toInt(),
            "com.tencent.tim" to 0xFF12B7F5.toInt(),
            "tv.danmaku.bili" to 0xFFFB7299.toInt(),
            "com.bilibili.app.in" to 0xFFFB7299.toInt(),
            "com.sina.weibo" to 0xFFFF8200.toInt(),
            "com.eg.android.AlipayGphone" to 0xFF1677FF.toInt(),
            "com.ss.android.ugc.aweme" to 0xFFFE2C55.toInt(),
            "com.taobao.taobao" to 0xFFFF5000.toInt(),
            "com.netease.cloudmusic" to 0xFFE60026.toInt(),
            "org.telegram.messenger" to 0xFF26A5E4.toInt(),
            "tw.nekomimi.nekogram" to 0xFF26A5E4.toInt(),
            "com.discord" to 0xFF5865F2.toInt()
        )

        for ((pkg, color) in expected) {
            assertEquals("Package $pkg color mismatch", color, AppColorResolver.resolveBrandColor(pkg))
            assertNotNull("Package $pkg display name missing", AppColorResolver.resolveAppDisplayName(pkg))
        }

        assertNull(AppColorResolver.resolveBrandColor("com.unknown.random.app"))
        assertNull(AppColorResolver.resolveBrandColor(""))
        assertNull(AppColorResolver.resolveBrandColor(null))
    }

    @Test
    fun perAppPaletteBuildsClosedOpaqueNeonLoopAndRespectsToggle() {
        val wechatPalette = AppColorResolver.buildNeonPalette(AppColorResolver.WECHAT.colorInt)
        assertEquals(5, wechatPalette.size)
        assertEquals(AppColorResolver.WECHAT.colorInt, wechatPalette.first())
        assertEquals(wechatPalette.first(), wechatPalette.last())
        for (c in wechatPalette) {
            assertEquals(0xFF, (c ushr 24) and 0xFF)
        }

        val enabledCfg = EdgeAuraConfig(perAppColorEnabled = true, theme = AuraTheme.WARM_AMBER)
        val resolvedWechat = AppColorResolver.resolveNotificationPalette("com.tencent.mm", enabledCfg)
        assertEquals(AppColorResolver.WECHAT.colorInt, resolvedWechat.first())

        // Unknown package falls back to selected theme palette
        val resolvedUnknown = AppColorResolver.resolveNotificationPalette("com.example.other", enabledCfg)
        assertEquals(AuraTheme.WARM_AMBER.paletteColors()[0], resolvedUnknown[0])

        // Disabled per-app toggle always uses selected theme palette
        val disabledCfg = EdgeAuraConfig(perAppColorEnabled = false, theme = AuraTheme.CYBERPUNK)
        val resolvedDisabled = AppColorResolver.resolveNotificationPalette("com.tencent.mm", disabledCfg)
        assertEquals(AuraTheme.CYBERPUNK.paletteColors()[0], resolvedDisabled[0])
    }

    @Test
    fun burstFilterDeduplicatesWithin600msAndSameKeyCooldown() {
        val filter = NotificationBurstFilter(windowMs = 600L, sameKeyCooldownMs = 1500L)

        // First arrival succeeds
        assertTrue(filter.shouldAllow("com.tencent.mm", "0|com.tencent.mm|1", 10_000L))
        // Rapid burst within 600ms blocked (even from another app/key)
        assertFalse(filter.shouldAllow("tv.danmaku.bili", "0|tv.danmaku.bili|1", 10_200L))
        assertFalse(filter.shouldAllow("com.tencent.mm", "0|com.tencent.mm|2", 10_599L))

        // At exact 600ms boundary, a distinct notification key is allowed
        assertTrue(filter.shouldAllow("tv.danmaku.bili", "0|tv.danmaku.bili|2", 10_600L))

        // Same key re-posted 700ms after its original trigger is still blocked by sameKeyCooldownMs (1500ms)
        assertFalse(filter.shouldAllow("com.tencent.mm", "0|com.tencent.mm|1", 11_300L))

        // Same key allowed once >= 1500ms elapsed AND >= 600ms since last global trigger
        assertTrue(filter.shouldAllow("com.tencent.mm", "0|com.tencent.mm|1", 11_600L))

        // Blank / null packages always rejected
        assertFalse(filter.shouldAllow("", "k", 20_000L))
        assertFalse(filter.shouldAllow(null, "k", 20_000L))
    }

    @Test
    fun burstFilterHandlesClockRollbackAndReset() {
        val filter = NotificationBurstFilter(windowMs = 600L)
        assertTrue(filter.shouldAllow("com.discord", "d1", 50_000L))
        assertFalse(filter.shouldAllow("com.discord", "d2", 50_300L))

        // Clock moves backward -> filter recovers safely instead of deadlocking
        assertTrue(filter.shouldAllow("com.discord", "d3", 1_000L))

        filter.reset()
        assertTrue(filter.shouldAllow("com.discord", "d3", 1_050L))
    }

    @Test
    fun notificationFilterRulesSuppressOngoingSilentAndSystemNoise() {
        // Normal WeChat message allowed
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

        // SystemUI self-notification always ignored
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.android.systemui",
                flags = 0,
                isOngoing = false,
                ignoreSilentOrOngoing = false
            )
        )

        // Group summary always ignored
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.tencent.mm",
                flags = NotificationFilterRules.FLAG_GROUP_SUMMARY,
                isOngoing = false,
                ignoreSilentOrOngoing = false
            )
        )

        // Ongoing & foreground service ignored when toggle is ON, allowed when OFF
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.netease.cloudmusic",
                flags = NotificationFilterRules.FLAG_FOREGROUND_SERVICE,
                isOngoing = true,
                importance = 3,
                ignoreSilentOrOngoing = true
            )
        )
        assertFalse(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.netease.cloudmusic",
                flags = NotificationFilterRules.FLAG_FOREGROUND_SERVICE,
                isOngoing = true,
                importance = 3,
                ignoreSilentOrOngoing = false
            )
        )

        // Low-importance / silent notification ignored when toggle is ON
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.taobao.taobao",
                flags = 0,
                isOngoing = false,
                importance = NotificationFilterRules.IMPORTANCE_LOW,
                ignoreSilentOrOngoing = true
            )
        )
        assertTrue(
            NotificationFilterRules.shouldIgnoreNotification(
                packageName = "com.taobao.taobao",
                flags = 0,
                isOngoing = false,
                importance = 3,
                isAmbientOrSilent = true,
                ignoreSilentOrOngoing = true
            )
        )
    }

    @Test
    fun chargeColorMapperMapsBatteryLevelsAcrossAllTiers() {
        assertEquals(ChargeColorMapper.ChargeTier.LOW, ChargeColorMapper.tierForBatteryLevel(0))
        assertEquals(ChargeColorMapper.ChargeTier.LOW, ChargeColorMapper.tierForBatteryLevel(20))
        assertEquals(ChargeColorMapper.ChargeTier.MEDIUM, ChargeColorMapper.tierForBatteryLevel(21))
        assertEquals(ChargeColorMapper.ChargeTier.MEDIUM, ChargeColorMapper.tierForBatteryLevel(59))
        assertEquals(ChargeColorMapper.ChargeTier.HIGH, ChargeColorMapper.tierForBatteryLevel(60))
        assertEquals(ChargeColorMapper.ChargeTier.HIGH, ChargeColorMapper.tierForBatteryLevel(89))
        assertEquals(ChargeColorMapper.ChargeTier.FULL, ChargeColorMapper.tierForBatteryLevel(90))
        assertEquals(ChargeColorMapper.ChargeTier.FULL, ChargeColorMapper.tierForBatteryLevel(100))

        // Out-of-range resilience
        assertEquals(ChargeColorMapper.ChargeTier.HIGH, ChargeColorMapper.tierForBatteryLevel(-1))
        assertEquals(ChargeColorMapper.ChargeTier.FULL, ChargeColorMapper.tierForBatteryLevel(145))

        // Distinct primary colors across tiers and valid closed 5-stop loops
        val tiers = listOf(10, 45, 75, 98)
        val primaries = tiers.map { ChargeColorMapper.primaryColorForBatteryLevel(it) }.toSet()
        assertEquals(4, primaries.size)

        for (lvl in tiers) {
            val palette = ChargeColorMapper.paletteForBatteryLevel(lvl)
            assertEquals(5, palette.size)
            assertEquals(palette.first(), palette.last())
            for (c in palette) {
                assertEquals(0xFF, (c ushr 24) and 0xFF)
            }
        }
    }

    @Test
    fun configDefaultsAndClampingEnforceSafeBounds() {
        val def = EdgeAuraConfig.DEFAULT
        assertTrue(def.enabled)
        assertTrue(def.notifyEnabled)
        assertTrue(def.chargeEnabled)
        assertTrue(def.perAppColorEnabled)
        assertTrue(def.ignoreSilentOrOngoing)
        assertEquals(AuraStyle.ORBIT_SWEEP, def.style)
        assertEquals(AuraTheme.AURORA, def.theme)
        assertEquals(42f, def.cornerRadiusDp, 0.001f)
        assertEquals(5.5f, def.strokeWidthDp, 0.001f)
        assertEquals(82, def.glowIntensity)
        assertEquals(1.0f, def.speedMultiplier, 0.001f)
        assertEquals(3600, def.durationMs)
        assertEquals(2, def.repeatCount)

        // Extreme low values clamp to minimums
        val low = EdgeAuraConfig(
            strokeWidthDp = -10f,
            glowIntensity = -50,
            cornerRadiusDp = -5f,
            speedMultiplier = 0.01f,
            durationMs = 100,
            repeatCount = 0
        ).clamped()
        assertEquals(EdgeAuraConfig.MIN_STROKE_WIDTH_DP, low.strokeWidthDp, 0.001f)
        assertEquals(EdgeAuraConfig.MIN_GLOW_INTENSITY, low.glowIntensity)
        assertEquals(EdgeAuraConfig.MIN_CORNER_RADIUS_DP, low.cornerRadiusDp, 0.001f)
        assertEquals(EdgeAuraConfig.MIN_SPEED_MULTIPLIER, low.speedMultiplier, 0.001f)
        assertEquals(EdgeAuraConfig.MIN_DURATION_MS, low.durationMs)
        assertEquals(EdgeAuraConfig.MIN_REPEAT_COUNT, low.repeatCount)

        // Extreme high values clamp to maximums
        val high = EdgeAuraConfig(
            strokeWidthDp = 99f,
            glowIntensity = 999,
            cornerRadiusDp = 250f,
            speedMultiplier = 10f,
            durationMs = 60_000,
            repeatCount = 99
        ).clamped()
        assertEquals(EdgeAuraConfig.MAX_STROKE_WIDTH_DP, high.strokeWidthDp, 0.001f)
        assertEquals(EdgeAuraConfig.MAX_GLOW_INTENSITY, high.glowIntensity)
        assertEquals(EdgeAuraConfig.MAX_CORNER_RADIUS_DP, high.cornerRadiusDp, 0.001f)
        assertEquals(EdgeAuraConfig.MAX_SPEED_MULTIPLIER, high.speedMultiplier, 0.001f)
        assertEquals(EdgeAuraConfig.MAX_DURATION_MS, high.durationMs)
        assertEquals(EdgeAuraConfig.MAX_REPEAT_COUNT, high.repeatCount)

        // Non-finite float recovery + unknown key fallback
        val recovered = PrefKeys.readConfigFromValues(
            styleKey = "invalid_style",
            themeKey = "invalid_theme",
            strokeWidthDp = Float.NaN,
            cornerRadiusDp = Float.POSITIVE_INFINITY,
            speedMultiplier = Float.NEGATIVE_INFINITY
        )
        assertEquals(AuraStyle.ORBIT_SWEEP, recovered.style)
        assertEquals(AuraTheme.AURORA, recovered.theme)
        assertEquals(EdgeAuraConfig.DEFAULT_STROKE_WIDTH_DP, recovered.strokeWidthDp, 0.001f)
        assertEquals(EdgeAuraConfig.DEFAULT_CORNER_RADIUS_DP, recovered.cornerRadiusDp, 0.001f)
        assertEquals(EdgeAuraConfig.DEFAULT_SPEED_MULTIPLIER, recovered.speedMultiplier, 0.001f)
    }

    @Test
    fun envelopeAlphaFadesInHoldsPlateauAndFadesOutCleanly() {
        assertEquals(0f, NotificationFilterRules.computeEnvelopeAlpha(0f), 0.001f)
        assertEquals(1f, NotificationFilterRules.computeEnvelopeAlpha(0.5f), 0.001f)
        assertEquals(0f, NotificationFilterRules.computeEnvelopeAlpha(1f), 0.001f)
        assertTrue(NotificationFilterRules.computeEnvelopeAlpha(0.06f) in 0.1f..0.99f)
        assertTrue(NotificationFilterRules.computeEnvelopeAlpha(0.90f) in 0.01f..0.90f)
    }

    @Test
    fun allThemesAndStylesRoundTripByKeyAndHaveClosedPalettes() {
        for (style in AuraStyle.entries) {
            assertEquals(style, AuraStyle.fromKey(style.key))
        }
        for (theme in AuraTheme.entries) {
            assertEquals(theme, AuraTheme.fromKey(theme.key))
            val colors = theme.paletteColors()
            assertTrue(colors.size >= 4)
            assertEquals(colors.first(), colors.last())
        }
    }
}
