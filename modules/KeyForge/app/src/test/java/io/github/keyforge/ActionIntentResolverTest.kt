package io.github.keyforge

import io.github.keyforge.model.ActionExecutionPlan
import io.github.keyforge.model.ActionIntentResolver
import io.github.keyforge.model.EngineTelemetry
import io.github.keyforge.model.KeyAction
import io.github.keyforge.model.KeyForgeConfig
import io.github.keyforge.model.SystemOperationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionIntentResolverTest {

    @Test
    fun systemDefault_resolvesToPassthrough() {
        val plan = ActionIntentResolver.resolve(KeyAction.SYSTEM_DEFAULT)
        assertEquals(ActionExecutionPlan.Passthrough, plan)
    }

    @Test
    fun systemOperations_resolveToExpectedTypes() {
        assertEquals(
            ActionExecutionPlan.SystemOperation(SystemOperationType.TOGGLE_FLASHLIGHT),
            ActionIntentResolver.resolve(KeyAction.TOGGLE_FLASHLIGHT)
        )
        assertEquals(
            ActionExecutionPlan.SystemOperation(SystemOperationType.TOGGLE_SILENT),
            ActionIntentResolver.resolve(KeyAction.TOGGLE_SILENT)
        )
        assertEquals(
            ActionExecutionPlan.SystemOperation(SystemOperationType.TOGGLE_DARK_MODE),
            ActionIntentResolver.resolve(KeyAction.TOGGLE_DARK_MODE)
        )
        assertEquals(
            ActionExecutionPlan.SystemOperation(SystemOperationType.MEDIA_PLAY_PAUSE),
            ActionIntentResolver.resolve(KeyAction.MEDIA_PLAY_PAUSE)
        )
    }

    @Test
    fun wechatScan_resolvesToLauncherComponentWithScanExtra() {
        val plan = ActionIntentResolver.resolve(KeyAction.WECHAT_SCAN)
        assertTrue(plan is ActionExecutionPlan.LaunchAppIntent)
        val launch = plan as ActionExecutionPlan.LaunchAppIntent
        assertEquals(ActionIntentResolver.ACTION_MAIN, launch.intentAction)
        assertNull(launch.uriString)
        assertEquals(ActionIntentResolver.PKG_WECHAT, launch.packageName)
        assertEquals(ActionIntentResolver.CLASS_WECHAT_LAUNCHER, launch.className)
        assertEquals(true, launch.booleanExtras[ActionIntentResolver.EXTRA_WECHAT_SCAN_SHORTCUT])
        assertEquals(ActionIntentResolver.PKG_WECHAT, launch.fallbackPackageName)
        assertTrue(launch.wakeScreen)
    }

    @Test
    fun alipayActions_resolveToExpectedDeepLinkUris() {
        val payCode = ActionIntentResolver.resolve(KeyAction.ALIPAY_PAY_CODE) as ActionExecutionPlan.LaunchAppIntent
        assertEquals(ActionIntentResolver.ACTION_VIEW, payCode.intentAction)
        assertEquals("alipayqr://platformapi/startapp?saId=20000056", payCode.uriString)
        assertEquals("com.eg.android.AlipayGphone", payCode.packageName)
        assertNull(payCode.className)
        assertTrue(payCode.wakeScreen)

        val scan = ActionIntentResolver.resolve(KeyAction.ALIPAY_SCAN) as ActionExecutionPlan.LaunchAppIntent
        assertEquals(ActionIntentResolver.ACTION_VIEW, scan.intentAction)
        assertEquals("alipayqr://platformapi/startapp?saId=10000007", scan.uriString)
        assertEquals("com.eg.android.AlipayGphone", scan.packageName)
        assertNull(scan.className)
        assertTrue(scan.wakeScreen)
    }

    @Test
    fun customApp_validPackageTrimsAndResolves() {
        val plan = ActionIntentResolver.resolve(
            KeyAction.LAUNCH_CUSTOM_APP,
            "  com.oplus.camera  "
        )
        assertTrue(plan is ActionExecutionPlan.LaunchAppIntent)
        val launch = plan as ActionExecutionPlan.LaunchAppIntent
        assertEquals(ActionIntentResolver.ACTION_MAIN, launch.intentAction)
        assertEquals("com.oplus.camera", launch.packageName)
        assertEquals("com.oplus.camera", launch.fallbackPackageName)
        assertNull(launch.uriString)
        assertNull(launch.className)
    }

    @Test
    fun customApp_invalidOrBlankPackage_returnsInvalidConfig() {
        val invalidInputs = listOf(
            "",
            "   ",
            "singleword",
            "123.invalid.pkg",
            "com.bad..pkg",
            "com.bad/activity",
            "com.has space.app"
        )
        for (raw in invalidInputs) {
            assertFalse("Expected invalid package: '$raw'", ActionIntentResolver.isValidPackageName(raw))
            val plan = ActionIntentResolver.resolve(KeyAction.LAUNCH_CUSTOM_APP, raw)
            assertTrue("Expected InvalidConfig for '$raw'", plan is ActionExecutionPlan.InvalidConfig)
        }
    }

    @Test
    fun configNormalizationAndTelemetrySerialization_workAsExpected() {
        val rawCfg = KeyForgeConfig(
            doublePowerCustomPkg = "  com.tencent.mm ",
            triplePowerCustomPkg = "\torg.mozilla.firefox\n",
            volumeChordCustomPkg = " io.github.keyforge ",
            tapTimeoutMs = 50,
            chordWindowMs = 9999
        ).normalized()

        assertEquals("com.tencent.mm", rawCfg.doublePowerCustomPkg)
        assertEquals("org.mozilla.firefox", rawCfg.triplePowerCustomPkg)
        assertEquals("io.github.keyforge", rawCfg.volumeChordCustomPkg)
        assertEquals(KeyForgeConfig.MIN_TIMEOUT_MS, rawCfg.tapTimeoutMs)
        assertEquals(KeyForgeConfig.MAX_TIMEOUT_MS, rawCfg.chordWindowMs)

        assertEquals(KeyAction.SYSTEM_DEFAULT, KeyAction.fromKey(null))
        assertEquals(KeyAction.SYSTEM_DEFAULT, KeyAction.fromKey("unknown_action"))
        assertEquals(KeyAction.WECHAT_SCAN, KeyAction.fromKey("wechat_scan"))

        val original = EngineTelemetry(
            systemHooks = listOf(
                "PhoneWindowManager.interceptKeyBeforeQueueing",
                "OplusPhoneWindowManager.interceptKeyBeforeQueueing"
            ),
            systemReadyAtMs = 1735432100000L,
            systemUiReadyAtMs = 1735432105000L,
            triggerCount = 42L,
            lastTriggerSummary = "电源键双击 → 开关手电筒 (手电筒已开启, 165ms)",
            lastTriggerAtMs = 1735432200000L
        )
        val parsed = EngineTelemetry.fromJsonString(original.toJsonString())
        assertNotNull(parsed)
        assertEquals(original, parsed)

        assertNull(EngineTelemetry.fromJsonString(""))
        assertNull(EngineTelemetry.fromJsonString("{broken json"))
    }
}
