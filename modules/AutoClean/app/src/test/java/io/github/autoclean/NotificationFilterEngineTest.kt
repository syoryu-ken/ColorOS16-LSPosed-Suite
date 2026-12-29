package io.github.autoclean

import io.github.autoclean.model.AutoCleanConfig
import io.github.autoclean.model.CustomFilterRule
import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.MatchMode
import io.github.autoclean.model.NotificationFilterEngine
import io.github.autoclean.model.NotificationPayload
import io.github.autoclean.model.SystemNagType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFilterEngineTest {

    private val allNagsOffConfig = AutoCleanConfig(
        masterEnabled = true,
        hideUsbDebugging = false,
        hideImeSwitcher = false,
        hideVpnActive = false,
        hideBackgroundOverlay = false,
        hideSystemUpdate = false,
        customRules = emptyList()
    )

    @Test
    fun keywordMatching_caseInsensitiveAndSearchesAllTextFields() {
        val rule = CustomFilterRule(
            id = "kw_1",
            name = "Flash Sale",
            pattern = "flash sale",
            matchMode = MatchMode.KEYWORD,
            action = FilterAction.MUTE
        )
        val config = allNagsOffConfig.copy(customRules = listOf(rule))

        val payload = NotificationPayload(
            packageName = "com.shop.app",
            title = "Weekend Offer",
            text = "Open now",
            bigText = "Exclusive FLASH SALE starts at 8 PM!"
        )
        val decision = NotificationFilterEngine.evaluate(payload, config)

        assertTrue(decision.isFiltered)
        assertEquals(FilterAction.MUTE, decision.action)
        assertEquals("kw_1", decision.matchedRuleId)
        assertEquals("Flash Sale", decision.matchedRuleName)
    }

    @Test
    fun regexMatching_supportsAlternationUnicodeAndMultiline() {
        val rule = CustomFilterRule(
            id = "rx_1",
            name = "Loan Promo",
            packageFilter = "com.finance.*",
            pattern = "专属额度.*?(放款|免息)",
            matchMode = MatchMode.REGEX,
            action = FilterAction.DROP
        )
        val config = allNagsOffConfig.copy(customRules = listOf(rule))

        val matching = NotificationPayload(
            packageName = "com.finance.wallet",
            title = "您的专属额度已审批",
            text = "点击查看，极速放款秒到账"
        )
        val decision = NotificationFilterEngine.evaluate(matching, config)
        assertEquals(FilterAction.DROP, decision.action)
        assertEquals("rx_1", decision.matchedRuleId)

        val nonMatchingPkg = matching.copy(packageName = "com.tencent.mm")
        assertFalse(NotificationFilterEngine.evaluate(nonMatchingPkg, config).isFiltered)
    }

    @Test
    fun packageFilter_supportsMultipleTokensAndWildcards() {
        assertTrue(NotificationFilterEngine.matchesPackageFilter("com.any.app", ""))
        assertTrue(NotificationFilterEngine.matchesPackageFilter("com.any.app", "*"))
        assertTrue(NotificationFilterEngine.matchesPackageFilter("com.ss.android.ugc.aweme", "com.ss.android.*"))
        assertTrue(
            NotificationFilterEngine.matchesPackageFilter(
                "com.taobao.taobao",
                "com.jd.app, com.taobao.taobao; com.pdd.*"
            )
        )
        assertFalse(
            NotificationFilterEngine.matchesPackageFilter(
                "com.tencent.mm",
                "com.jd.app, com.taobao.taobao"
            )
        )
        assertFalse(NotificationFilterEngine.matchesPackageFilter("", "com.taobao.taobao"))
    }

    @Test
    fun malformedRegex_neverThrowsAndFallsThroughToNextValidRule() {
        assertNotNull(NotificationFilterEngine.validateRegex(""))
        assertNotNull(NotificationFilterEngine.validateRegex("   "))
        assertNotNull(NotificationFilterEngine.validateRegex("([unclosed"))
        assertNotNull(NotificationFilterEngine.validateRegex("*invalidQuantifier"))
        assertNotNull(NotificationFilterEngine.validateRegex("a".repeat(600)))
        assertNull(NotificationFilterEngine.validateRegex("(满减|优惠券)"))

        assertNull(NotificationFilterEngine.compileRegexSafely("([unclosed"))
        assertNotNull(NotificationFilterEngine.compileRegexSafely("(满减|优惠券)"))

        val brokenRule = CustomFilterRule(
            id = "broken",
            name = "Broken Regex",
            pattern = "([unclosed+*",
            matchMode = MatchMode.REGEX,
            action = FilterAction.DROP
        )
        val fallbackRule = CustomFilterRule(
            id = "valid",
            name = "Valid Fallback",
            pattern = "优惠券",
            matchMode = MatchMode.KEYWORD,
            action = FilterAction.MUTE
        )
        val config = allNagsOffConfig.copy(customRules = listOf(brokenRule, fallbackRule))

        val payload = NotificationPayload(
            packageName = "com.shop.app",
            title = "领优惠券",
            text = "立减 20 元"
        )
        val decision = NotificationFilterEngine.evaluate(payload, config)

        assertTrue(decision.isFiltered)
        assertEquals(FilterAction.MUTE, decision.action)
        assertEquals("valid", decision.matchedRuleId)
    }

    @Test
    fun masterSwitchOffAndSelfPackage_alwaysAllow() {
        val catchAllRule = CustomFilterRule(
            id = "all",
            name = "Block Everything",
            pattern = ".*",
            matchMode = MatchMode.REGEX,
            action = FilterAction.DROP
        )

        val disabledMasterConfig = AutoCleanConfig(
            masterEnabled = false,
            hideUsbDebugging = true,
            customRules = listOf(catchAllRule)
        )
        val usbPayload = NotificationPayload(
            packageName = "android",
            id = 26,
            title = "正在通过 USB 调试"
        )
        assertFalse(NotificationFilterEngine.evaluate(usbPayload, disabledMasterConfig).isFiltered)

        val selfConfig = allNagsOffConfig.copy(customRules = listOf(catchAllRule))
        val selfPayload = NotificationPayload(
            packageName = "io.github.autoclean",
            title = "AutoClean",
            text = "Status notification"
        )
        assertFalse(NotificationFilterEngine.evaluate(selfPayload, selfConfig).isFiltered)
    }

    @Test
    fun disabledCustomRule_isIgnored() {
        val rule = CustomFilterRule(
            id = "disabled_rule",
            name = "Disabled",
            pattern = "秒杀",
            matchMode = MatchMode.KEYWORD,
            action = FilterAction.DROP,
            enabled = false
        )
        val config = allNagsOffConfig.copy(customRules = listOf(rule))
        val payload = NotificationPayload(packageName = "com.shop", title = "限时秒杀")
        assertFalse(NotificationFilterEngine.evaluate(payload, config).isFiltered)
    }

    @Test
    fun systemNagDetection_usbDebugging() {
        val config = allNagsOffConfig.copy(hideUsbDebugging = true)

        val byId = NotificationPayload(packageName = "android", id = 26, title = "Developer")
        val d1 = NotificationFilterEngine.evaluate(byId, config)
        assertEquals(FilterAction.DROP, d1.action)
        assertEquals(SystemNagType.USB_DEBUGGING, d1.matchedNag)

        val byWifiId = NotificationPayload(packageName = "com.android.systemui", id = 62)
        assertEquals(SystemNagType.USB_DEBUGGING, NotificationFilterEngine.evaluate(byWifiId, config).matchedNag)

        val byText = NotificationPayload(
            packageName = "com.oplus.usb",
            title = "正在通过 USB 调试",
            text = "点按即可关闭"
        )
        assertEquals(SystemNagType.USB_DEBUGGING, NotificationFilterEngine.evaluate(byText, config).matchedNag)

        // Third-party chat mentioning USB debugging must NOT trigger system nag
        val thirdParty = NotificationPayload(
            packageName = "com.tencent.mm",
            title = "朋友",
            text = "手机显示正在通过 USB 调试怎么办？"
        )
        assertFalse(NotificationFilterEngine.evaluate(thirdParty, config).isFiltered)
    }

    @Test
    fun systemNagDetection_imeSwitcher() {
        val config = allNagsOffConfig.copy(hideImeSwitcher = true)

        val byChannel = NotificationPayload(packageName = "android", channelId = "VIRTUAL_KEYBOARD")
        assertEquals(SystemNagType.IME_SWITCHER, NotificationFilterEngine.evaluate(byChannel, config).matchedNag)

        val byText = NotificationPayload(
            packageName = "com.android.systemui",
            title = "选择输入法",
            text = "Gboard"
        )
        assertEquals(SystemNagType.IME_SWITCHER, NotificationFilterEngine.evaluate(byText, config).matchedNag)

        val thirdParty = NotificationPayload(packageName = "com.foo.bar", title = "选择输入法")
        assertFalse(NotificationFilterEngine.evaluate(thirdParty, config).isFiltered)
    }

    @Test
    fun systemNagDetection_vpnActiveRespectsToggle() {
        val vpnPayload = NotificationPayload(
            packageName = "com.android.systemui",
            channelId = "vpn",
            title = "VPN 已激活",
            text = "已连接到 Clash"
        )

        val offConfig = allNagsOffConfig.copy(hideVpnActive = false)
        assertFalse(NotificationFilterEngine.evaluate(vpnPayload, offConfig).isFiltered)

        val onConfig = allNagsOffConfig.copy(hideVpnActive = true)
        val decision = NotificationFilterEngine.evaluate(vpnPayload, onConfig)
        assertEquals(FilterAction.DROP, decision.action)
        assertEquals(SystemNagType.VPN_ACTIVE, decision.matchedNag)
    }

    @Test
    fun systemNagDetection_backgroundAndOverlay() {
        val config = allNagsOffConfig.copy(hideBackgroundOverlay = true)

        val overlay = NotificationPayload(
            packageName = "android",
            channelId = "SYSTEM_ALERT_WINDOW",
            title = "某应用正在其他应用上层显示"
        )
        assertEquals(
            SystemNagType.BACKGROUND_OVERLAY,
            NotificationFilterEngine.evaluate(overlay, config).matchedNag
        )

        val colorOsBattery = NotificationPayload(
            packageName = "com.oplus.battery",
            title = "高耗电应用提醒",
            text = "应用正在后台耗电"
        )
        assertEquals(
            SystemNagType.BACKGROUND_OVERLAY,
            NotificationFilterEngine.evaluate(colorOsBattery, config).matchedNag
        )
    }

    @Test
    fun systemNagDetection_systemUpdateOta() {
        val config = allNagsOffConfig.copy(hideSystemUpdate = true)

        val colorOsOta = NotificationPayload(
            packageName = "com.oplus.ota",
            title = "发现新版本",
            text = "ColorOS 16.0.1 系统更新已就绪"
        )
        assertEquals(SystemNagType.SYSTEM_UPDATE, NotificationFilterEngine.evaluate(colorOsOta, config).matchedNag)

        val gmsOta = NotificationPayload(
            packageName = "com.google.android.gms",
            title = "System update available",
            text = "Restart to finish installing"
        )
        assertEquals(SystemNagType.SYSTEM_UPDATE, NotificationFilterEngine.evaluate(gmsOta, config).matchedNag)

        // Regular GMS / Settings notifications must NOT be blocked
        val normalSettings = NotificationPayload(
            packageName = "com.android.settings",
            title = "Wi-Fi 已连接",
            text = "Office_5G"
        )
        assertFalse(NotificationFilterEngine.evaluate(normalSettings, config).isFiltered)
    }

    @Test
    fun presetTemplates_matchExpectedPromosAndAllowNormalChat() {
        val config = allNagsOffConfig.copy(customRules = CustomFilterRule.presetTemplates())

        val promo = NotificationPayload(
            packageName = "com.taobao.taobao",
            title = "大促狂欢",
            text = "限时秒杀，领券立减 100 元"
        )
        assertEquals(FilterAction.MUTE, NotificationFilterEngine.evaluate(promo, config).action)

        val loan = NotificationPayload(
            packageName = "com.eg.android.AlipayGphone",
            title = "专属额度",
            text = "日息低至 0.02% 极速放款"
        )
        assertEquals(FilterAction.DROP, NotificationFilterEngine.evaluate(loan, config).action)

        val live = NotificationPayload(
            packageName = "com.ss.android.ugc.aweme",
            title = "主播开播啦",
            text = "进入直播间领福利"
        )
        assertEquals(FilterAction.MUTE, NotificationFilterEngine.evaluate(live, config).action)

        val chat = NotificationPayload(
            packageName = "com.tencent.mm",
            title = "同事",
            text = "下午三点开评审会，别忘了带上测试机。"
        )
        assertFalse(NotificationFilterEngine.evaluate(chat, config).isFiltered)
    }
}
