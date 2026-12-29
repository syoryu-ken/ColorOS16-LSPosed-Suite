package io.github.autoclean

import io.github.autoclean.model.AutoCleanConfig
import io.github.autoclean.model.CustomFilterRule
import io.github.autoclean.model.EngineStatus
import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.MatchMode
import io.github.autoclean.model.NotificationPayload
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCleanModelsTest {

    @Test
    fun customFilterRule_listJsonRoundTripPreservesAllFields() {
        val rules = listOf(
            CustomFilterRule(
                id = "rule_1",
                name = "淘宝促销",
                packageFilter = "com.taobao.taobao",
                pattern = "(满减|秒杀)",
                matchMode = MatchMode.REGEX,
                action = FilterAction.MUTE,
                enabled = true,
                createdAt = 1700000001000L
            ),
            CustomFilterRule(
                id = "rule_2",
                name = "金融广告",
                packageFilter = "com.bank.*, com.loan.app",
                pattern = "专属额度",
                matchMode = MatchMode.KEYWORD,
                action = FilterAction.DROP,
                enabled = false,
                createdAt = 1700000002000L
            )
        )

        val json = CustomFilterRule.listToJson(rules)
        val parsed = CustomFilterRule.listFromJson(json)

        assertEquals(2, parsed.size)
        assertEquals(rules[0], parsed[0])
        assertEquals(rules[1], parsed[1])
    }

    @Test
    fun customFilterRule_fromJsonHandlesDefaultsAndCorruptInput() {
        assertTrue(CustomFilterRule.listFromJson(null).isEmpty())
        assertTrue(CustomFilterRule.listFromJson("").isEmpty())
        assertTrue(CustomFilterRule.listFromJson("{{invalid json").isEmpty())

        // Missing pattern returns null
        assertNull(CustomFilterRule.fromJson(JSONObject().put("name", "NoPattern")))

        // Minimal object with only pattern gets sensible defaults
        val minimal = CustomFilterRule.fromJson(
            JSONObject()
                .put("pattern", "限时优惠")
                .put("matchMode", "unknown_mode")
                .put("action", "unknown_action")
        )
        assertNotNull(minimal)
        assertTrue(minimal!!.id.isNotBlank())
        assertEquals("限时优惠", minimal.name)
        assertEquals("", minimal.packageFilter)
        assertEquals(MatchMode.KEYWORD, minimal.matchMode)
        assertEquals(FilterAction.DROP, minimal.action)
        assertTrue(minimal.enabled)
    }

    @Test
    fun engineStatus_jsonRoundTripAndInvalidFallback() {
        val status = EngineStatus(
            apiVersion = 102,
            frameworkInfo = "LSPosed 1.10.2",
            installedHooks = listOf(
                "NMS.enqueueNotificationInternal(9)",
                "NotificationRecord.calculateImportance"
            ),
            totalProcessed = 420L,
            totalDropped = 85L,
            totalMuted = 34L,
            historyCount = 250,
            lastEventTimeMs = 1735000000000L,
            updatedAtMs = 1735000001200L
        )

        val serialized = status.toJsonString()
        val parsed = EngineStatus.fromJsonString(serialized)
        assertEquals(status, parsed)

        assertNull(EngineStatus.fromJsonString(null))
        assertNull(EngineStatus.fromJsonString(""))
        assertNull(EngineStatus.fromJsonString("{broken"))
    }

    @Test
    fun autoCleanConfig_countsAndPayloadTextHelpers() {
        val config = AutoCleanConfig(
            hideUsbDebugging = true,
            hideImeSwitcher = false,
            hideVpnActive = true,
            hideBackgroundOverlay = true,
            hideSystemUpdate = false,
            customRules = listOf(
                CustomFilterRule(name = "R1", pattern = "a", enabled = true),
                CustomFilterRule(name = "R2", pattern = "b", enabled = false),
                CustomFilterRule(name = "R3", pattern = "c", enabled = true)
            )
        )
        assertEquals(3, config.enabledNagCount())
        assertEquals(2, config.enabledCustomRuleCount())

        val payload = NotificationPayload(
            packageName = "com.demo",
            title = "Order Update",
            text = "Shipped",
            bigText = "Your package has been shipped via express courier.",
            subText = "Express",
            tickerText = "Order Update"
        )
        assertEquals(
            "Your package has been shipped via express courier. · Express",
            payload.bestDisplayText()
        )
        val corpus = payload.searchableCorpus(maxChars = 500)
        assertTrue(corpus.contains("Order Update"))
        assertTrue(corpus.contains("Your package has been shipped"))
        assertFalse(corpus.length > 500)
        assertEquals(10, payload.searchableCorpus(maxChars = 10).length)
    }
}
