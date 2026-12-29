package io.github.volumepro

import io.github.volumepro.model.AppVolumeRule
import io.github.volumepro.model.AppVolumeRuleCodec
import io.github.volumepro.model.VolumeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVolumeRuleCodecTest {

    @Test
    fun roundTrip_preservesRulesWithUnicodeLabelsAndEnabledFlags() {
        val rules = listOf(
            AppVolumeRule("com.ss.android.ugc.aweme", "抖音", 30, enabled = true),
            AppVolumeRule("tv.danmaku.bili", "哔哩哔哩", 45, enabled = true),
            AppVolumeRule("com.tencent.mm", "微信", 0, enabled = false),
            AppVolumeRule("com.netease.cloudmusic", "网易云音乐", 100, enabled = true)
        )

        val json = AppVolumeRuleCodec.toJson(rules)
        val decoded = AppVolumeRuleCodec.fromJson(json)
        assertEquals(rules, decoded)
    }

    @Test
    fun toJson_normalizesClampsDeduplicatesAndDropsBlankPackages() {
        val raw = listOf(
            AppVolumeRule("  com.example.a  ", "  App A  ", -15, enabled = true),
            AppVolumeRule("com.example.a", "", 135, enabled = false),
            AppVolumeRule("   ", "Blank", 50, enabled = true),
            AppVolumeRule("com.example.b", "App B", 42, enabled = true)
        )

        val decoded = AppVolumeRuleCodec.fromJson(AppVolumeRuleCodec.toJson(raw))
        assertEquals(2, decoded.size)

        // Latest duplicate entry wins, empty label falls back to packageName, percent clamped to 100
        assertEquals(
            AppVolumeRule("com.example.a", "com.example.a", 100, enabled = false),
            decoded[0]
        )
        assertEquals(
            AppVolumeRule("com.example.b", "App B", 42, enabled = true),
            decoded[1]
        )
    }

    @Test
    fun fromJson_handlesMalformedNullBlankAndPartialEntriesGracefully() {
        assertTrue(AppVolumeRuleCodec.fromJson(null).isEmpty())
        assertTrue(AppVolumeRuleCodec.fromJson("").isEmpty())
        assertTrue(AppVolumeRuleCodec.fromJson("   ").isEmpty())
        assertTrue(AppVolumeRuleCodec.fromJson("{not-an-array}").isEmpty())

        val partial = """
            [
              "not-an-object",
              {"pkg": "", "label": "Empty"},
              {"pkg": "com.example.defaults"},
              {"pkg": "com.example.clamped", "label": "Clamped", "percent": 999, "enabled": false},
              {"pkg": "com.example.defaults", "label": "Updated", "percent": 25}
            ]
        """.trimIndent()

        val parsed = AppVolumeRuleCodec.fromJson(partial)
        assertEquals(2, parsed.size)
        assertEquals(
            AppVolumeRule("com.example.defaults", "Updated", 25, enabled = true),
            parsed[0]
        )
        assertEquals(
            AppVolumeRule("com.example.clamped", "Clamped", 100, enabled = false),
            parsed[1]
        )
    }

    @Test
    fun volumeConfig_findEnabledRuleRespectsEnabledFlag() {
        val config = VolumeConfig(
            appRules = listOf(
                AppVolumeRule("com.enabled.app", "Enabled", 35, enabled = true),
                AppVolumeRule("com.disabled.app", "Disabled", 20, enabled = false)
            )
        )

        assertEquals(35, config.findEnabledRule("com.enabled.app")?.volumePercent)
        assertNull(config.findEnabledRule("com.disabled.app"))
        assertNull(config.findEnabledRule("com.unknown.app"))
    }
}
