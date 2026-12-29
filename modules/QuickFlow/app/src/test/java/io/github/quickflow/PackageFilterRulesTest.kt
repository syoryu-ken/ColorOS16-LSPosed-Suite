package io.github.quickflow

import io.github.quickflow.model.FlagSecureMode
import io.github.quickflow.model.PackageFilterRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageFilterRulesTest {

    @Test
    fun parsePackageSet_handlesCommasNewlinesCommentsAndWhitespace() {
        val raw = """
            # Banking apps
            com.tencent.mm, com.eg.android.AlipayGphone
            com.bank.* ; org.telegram.messenger
            
            # Trailing comment
            com.example.app # inline comment
        """.trimIndent()

        val parsed = PackageFilterRules.parsePackageSet(raw)
        assertEquals(
            setOf(
                "com.tencent.mm",
                "com.eg.android.AlipayGphone",
                "com.bank.*",
                "org.telegram.messenger",
                "com.example.app"
            ),
            parsed
        )
    }

    @Test
    fun globalMode_bypassesEveryPackageWhenEnabled() {
        assertTrue(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = true,
                bypassEnabled = true,
                mode = FlagSecureMode.GLOBAL,
                packageName = "com.any.app",
                rawRules = ""
            )
        )
        assertFalse(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = false,
                bypassEnabled = true,
                mode = FlagSecureMode.GLOBAL,
                packageName = "com.any.app",
                rawRules = ""
            )
        )
    }

    @Test
    fun whitelistMode_bypassesOnlyListedAndWildcardPackages() {
        val rules = "com.tencent.mm\ncom.streaming.*"

        assertTrue(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = true,
                bypassEnabled = true,
                mode = FlagSecureMode.WHITELIST,
                packageName = "com.tencent.mm",
                rawRules = rules
            )
        )
        assertTrue(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = true,
                bypassEnabled = true,
                mode = FlagSecureMode.WHITELIST,
                packageName = "com.streaming.netflix",
                rawRules = rules
            )
        )
        assertFalse(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = true,
                bypassEnabled = true,
                mode = FlagSecureMode.WHITELIST,
                packageName = "com.icbc.bank",
                rawRules = rules
            )
        )
    }

    @Test
    fun blacklistMode_bypassesAllExceptListedPackages() {
        val rules = "com.bank.secure, com.auth.*"

        assertFalse(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = true,
                bypassEnabled = true,
                mode = FlagSecureMode.BLACKLIST,
                packageName = "com.bank.secure",
                rawRules = rules
            )
        )
        assertFalse(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = true,
                bypassEnabled = true,
                mode = FlagSecureMode.BLACKLIST,
                packageName = "com.auth.totp",
                rawRules = rules
            )
        )
        assertTrue(
            PackageFilterRules.shouldBypassFlagSecure(
                masterEnabled = true,
                bypassEnabled = true,
                mode = FlagSecureMode.BLACKLIST,
                packageName = "com.tencent.mm",
                rawRules = rules
            )
        )
    }
}
