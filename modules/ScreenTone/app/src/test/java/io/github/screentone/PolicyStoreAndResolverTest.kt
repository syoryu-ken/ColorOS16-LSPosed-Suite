package io.github.screentone

import io.github.screentone.model.AppDisplayPolicy
import io.github.screentone.model.DisplayStateResolver
import io.github.screentone.model.EffectiveModeSource
import io.github.screentone.model.NightScheduleEvaluator
import io.github.screentone.model.PolicyStore
import io.github.screentone.model.ScreenToneConfig
import io.github.screentone.model.ToneFilterMath
import io.github.screentone.model.TonePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyStoreAndResolverTest {

    @Test
    fun perAppPolicyJsonRoundTripAndFiltering() {
        val input = linkedMapOf(
            "com.tencent.weread" to AppDisplayPolicy.PAPER_READING,
            "com.coloros.gallery3d" to AppDisplayPolicy.ORIGINAL_COLOR,
            "com.autonavi.minimap" to AppDisplayPolicy.HIGH_BRIGHTNESS,
            "com.example.defaulted" to AppDisplayPolicy.FOLLOW_GLOBAL,
            "   " to AppDisplayPolicy.ORIGINAL_COLOR,
            " tv.danmaku.bili " to AppDisplayPolicy.ORIGINAL_COLOR
        )

        val json = PolicyStore.toJson(input)
        val parsed = PolicyStore.fromJson(json)

        assertEquals(4, parsed.size)
        assertEquals(AppDisplayPolicy.PAPER_READING, parsed["com.tencent.weread"])
        assertEquals(AppDisplayPolicy.ORIGINAL_COLOR, parsed["com.coloros.gallery3d"])
        assertEquals(AppDisplayPolicy.HIGH_BRIGHTNESS, parsed["com.autonavi.minimap"])
        assertEquals(AppDisplayPolicy.ORIGINAL_COLOR, parsed["tv.danmaku.bili"])
        assertFalse(parsed.containsKey("com.example.defaulted"))
        assertEquals(AppDisplayPolicy.FOLLOW_GLOBAL, PolicyStore.resolvePolicy(parsed, "com.unknown.app"))
    }

    @Test
    fun defaultPoliciesSerializeAndDeserializeLosslessly() {
        val json = PolicyStore.toJson(PolicyStore.DEFAULT_APP_POLICIES)
        val roundTripped = PolicyStore.fromJson(json)
        assertEquals(PolicyStore.DEFAULT_APP_POLICIES, roundTripped)
        assertTrue(roundTripped.size >= 10)
    }

    @Test
    fun malformedOrEmptyJsonReturnsEmptyPoliciesSafely() {
        assertTrue(PolicyStore.fromJson(null).isEmpty())
        assertTrue(PolicyStore.fromJson("").isEmpty())
        assertTrue(PolicyStore.fromJson("   ").isEmpty())
        assertTrue(PolicyStore.fromJson("{not-valid-json").isEmpty())

        val unknownPolicyJson = """{"com.foo.bar":"unknown_mode","com.ok.app":"paper_reading"}"""
        val parsed = PolicyStore.fromJson(unknownPolicyJson)
        assertEquals(1, parsed.size)
        assertEquals(AppDisplayPolicy.PAPER_READING, parsed["com.ok.app"])
    }

    @Test
    fun transientOverlayPackagesAreFilteredOut() {
        assertTrue(PolicyStore.isTransientOverlayPackage(null))
        assertTrue(PolicyStore.isTransientOverlayPackage(""))
        assertTrue(PolicyStore.isTransientOverlayPackage("com.android.systemui"))
        assertTrue(PolicyStore.isTransientOverlayPackage("com.google.android.inputmethod.latin"))
        assertFalse(PolicyStore.isTransientOverlayPackage("com.tencent.weread"))
    }

    @Test
    fun resolverPrioritizesPerAppPoliciesOverManualAndNightSchedule() {
        val config = ScreenToneConfig(
            masterEnabled = true,
            activePreset = TonePreset.AMBER_NIGHT,
            dimIntensity = 50,
            warmthIntensity = 80,
            nightScheduleEnabled = true,
            perAppEnabled = true,
            boostBrightnessFloor = 90
        )
        val nightMinute = NightScheduleEvaluator.toMinuteOfDay(23, 45)

        // 1. Original color exempt app disables overlay completely
        val galleryState = DisplayStateResolver.resolve(config, nightMinute, "com.coloros.gallery3d")
        assertFalse(galleryState.overlayActive)
        assertEquals(0, galleryState.overlayArgb)
        assertEquals(EffectiveModeSource.APP_ORIGINAL_COLOR, galleryState.source)
        assertNull(galleryState.boostBrightnessFloor)

        // 2. High brightness lock app disables overlay and emits brightness floor
        val mapState = DisplayStateResolver.resolve(config, nightMinute, "com.autonavi.minimap")
        assertFalse(mapState.overlayActive)
        assertEquals(0, mapState.overlayArgb)
        assertEquals(EffectiveModeSource.APP_HIGH_BRIGHTNESS, mapState.source)
        assertEquals(90, mapState.boostBrightnessFloor)

        // 3. Paper reading app switches preset to PAPER_WARM with >= 62% warmth and safe cap
        val readerState = DisplayStateResolver.resolve(config, nightMinute, "com.tencent.weread")
        assertTrue(readerState.overlayActive)
        assertEquals(TonePreset.PAPER_WARM, readerState.activePreset)
        assertEquals(EffectiveModeSource.APP_PAPER_READING, readerState.source)
        assertTrue(readerState.effectiveWarmthPercent >= 62)
        assertTrue(((readerState.overlayArgb ushr 24) and 0xFF) <= ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE)
    }

    @Test
    fun resolverHandlesManualNightAndDisabledStatesWhenFollowingGlobal() {
        val baseConfig = ScreenToneConfig(
            masterEnabled = false,
            activePreset = TonePreset.SOFT_SAGE,
            dimIntensity = 25,
            warmthIntensity = 50,
            nightScheduleEnabled = true,
            nightStartMinute = NightScheduleEvaluator.toMinuteOfDay(22, 30),
            nightEndMinute = NightScheduleEvaluator.toMinuteOfDay(6, 30),
            nightPreset = TonePreset.AMBER_NIGHT,
            nightDimIntensity = 70,
            nightWarmthIntensity = 100,
            perAppEnabled = true
        )

        // Daytime with master OFF -> DISABLED
        val dayState = DisplayStateResolver.resolve(
            baseConfig,
            NightScheduleEvaluator.toMinuteOfDay(11, 0),
            "com.example.normalapp"
        )
        assertFalse(dayState.overlayActive)
        assertEquals(EffectiveModeSource.DISABLED, dayState.source)

        // Past midnight (01:15) with master OFF -> NIGHT_SCHEDULE active and safety-capped <= 191
        val nightState = DisplayStateResolver.resolve(
            baseConfig,
            NightScheduleEvaluator.toMinuteOfDay(1, 15),
            "com.example.normalapp"
        )
        assertTrue(nightState.overlayActive)
        assertEquals(EffectiveModeSource.NIGHT_SCHEDULE, nightState.source)
        assertEquals(TonePreset.AMBER_NIGHT, nightState.activePreset)
        assertEquals(ToneFilterMath.MAX_OVERLAY_ALPHA_BYTE, (nightState.overlayArgb ushr 24) and 0xFF)

        // Per-app disabled -> even gallery follows global manual state
        val manualNoPerApp = baseConfig.copy(masterEnabled = true, perAppEnabled = false)
        val ignoredPolicyState = DisplayStateResolver.resolve(
            manualNoPerApp,
            NightScheduleEvaluator.toMinuteOfDay(11, 0),
            "com.coloros.gallery3d"
        )
        assertTrue(ignoredPolicyState.overlayActive)
        assertEquals(EffectiveModeSource.GLOBAL_MANUAL, ignoredPolicyState.source)
        assertEquals(TonePreset.SOFT_SAGE, ignoredPolicyState.activePreset)
    }
}
