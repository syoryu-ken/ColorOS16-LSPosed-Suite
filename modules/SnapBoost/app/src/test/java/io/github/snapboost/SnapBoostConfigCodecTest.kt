package io.github.snapboost

import io.github.snapboost.model.AutoCleanDelay
import io.github.snapboost.model.ShareRuleCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapBoostConfigCodecTest {

    @Test
    fun blacklistJsonRoundTripSanitizesProtectedAndInvalidEntries() {
        val raw = listOf(
            "com.example.shop",
            " android ",
            "com.android.intentresolver",
            "io.github.snapboost",
            "com.example.shop", // duplicate
            "invalid pkg name!",
            "",
            "com.vendor.bloat_app"
        )

        val json = ShareRuleCodec.encodeBlacklist(raw)
        val decoded = ShareRuleCodec.decodeBlacklist(json)

        assertEquals(setOf("com.example.shop", "com.vendor.bloat_app"), decoded)
        assertFalse("android" in decoded)
        assertFalse("com.android.intentresolver" in decoded)
        assertFalse("io.github.snapboost" in decoded)
    }

    @Test
    fun decodeBlacklistStripsProtectedPackagesEvenFromTamperedJson() {
        val tamperedJson = """["android","com.android.systemui","com.google.android.intentresolver","com.spam.tool"]"""
        val decoded = ShareRuleCodec.decodeBlacklist(tamperedJson)
        assertEquals(setOf("com.spam.tool"), decoded)
    }

    @Test
    fun pinnedPackageListPreservesExactOrderAndDeduplicates() {
        val pinned = listOf(
            "org.telegram.messenger",
            "com.tencent.mm",
            "org.telegram.messenger",
            "com.google.android.keep"
        )

        val json = ShareRuleCodec.encodePackageList(pinned)
        val decoded = ShareRuleCodec.decodePackageList(json)

        assertEquals(
            listOf("org.telegram.messenger", "com.tencent.mm", "com.google.android.keep"),
            decoded
        )
    }

    @Test
    fun malformedJsonSafelyDecodesToEmptyCollections() {
        for (bad in listOf(null, "", "   ", "{not_an_array}", "[unclosed", "12345")) {
            assertTrue(ShareRuleCodec.decodePackageList(bad).isEmpty())
            assertTrue(ShareRuleCodec.decodeBlacklist(bad).isEmpty())
        }
    }

    @Test
    fun autoCleanDelayPresetsResolveAndFallbackToOff() {
        assertEquals(AutoCleanDelay.OFF, AutoCleanDelay.fromSeconds(0))
        assertEquals(AutoCleanDelay.SEC_30, AutoCleanDelay.fromSeconds(30))
        assertEquals(AutoCleanDelay.MIN_1, AutoCleanDelay.fromSeconds(60))
        assertEquals(AutoCleanDelay.MIN_5, AutoCleanDelay.fromSeconds(300))
        assertEquals(AutoCleanDelay.MIN_15, AutoCleanDelay.fromSeconds(900))
        assertEquals(AutoCleanDelay.OFF, AutoCleanDelay.fromSeconds(999))
        assertEquals(AutoCleanDelay.OFF, AutoCleanDelay.fromSeconds(-5))
    }
}
