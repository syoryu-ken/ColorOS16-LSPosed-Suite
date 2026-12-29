package io.github.quickflow

import io.github.quickflow.model.NotificationFilterEngine
import io.github.quickflow.model.NotificationFilterEngine.NotificationMeta
import io.github.quickflow.model.QuickFlowSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFilterEngineTest {

    @Test
    fun hidesUsbDebuggingSystemNag() {
        val settings = QuickFlowSettings(notifHideAdbEnabled = true)
        val meta = NotificationMeta(
            packageName = "android",
            channelId = "DEVELOPER_IMPORTANT",
            title = "正在通过 USB 调试",
            text = "点按即可停用 USB 调试"
        )
        val decision = NotificationFilterEngine.evaluate(meta, settings)
        assertTrue(decision.blocked)
        assertTrue(decision.reason.contains("USB"))
    }

    @Test
    fun hidesSelectInputMethodPersistentNotification() {
        val settings = QuickFlowSettings(notifHideImeEnabled = true)
        val meta = NotificationMeta(
            packageName = "android",
            channelId = "VIRTUAL_KEYBOARD",
            title = "选择输入法",
            text = "Gboard"
        )
        val decision = NotificationFilterEngine.evaluate(meta, settings)
        assertTrue(decision.blocked)
    }

    @Test
    fun hidesBackgroundAndOverlaySystemNag() {
        val settings = QuickFlowSettings(notifHideBgOverlayEnabled = true)
        val meta = NotificationMeta(
            packageName = "android",
            channelId = "FOREGROUND_SERVICE",
            title = "应用正在后台运行",
            text = "2 个应用正在后台运行"
        )
        assertTrue(NotificationFilterEngine.evaluate(meta, settings).blocked)

        val overlayMeta = NotificationMeta(
            packageName = "android",
            title = "QuickFlow 正在显示在其他应用上层",
            text = "点按了解详情"
        )
        assertTrue(NotificationFilterEngine.evaluate(overlayMeta, settings).blocked)
    }

    @Test
    fun customKeywordFilter_matchesChineseAndCaseInsensitiveEnglish() {
        val settings = QuickFlowSettings(
            notifKeywordFilterEnabled = true,
            notifKeywordRules = "推广，优惠券\nFLASH SALE, 直播中"
        )

        val promo = NotificationMeta(
            packageName = "com.shop.app",
            title = "每日精选推广",
            text = "满 200 减 50"
        )
        val sale = NotificationMeta(
            packageName = "com.shop.app",
            title = "Today's Flash Sale!",
            text = "Limited time"
        )
        val normal = NotificationMeta(
            packageName = "com.tencent.mm",
            title = "张三",
            text = "晚上一起吃饭吗？"
        )

        assertTrue(NotificationFilterEngine.evaluate(promo, settings).blocked)
        assertTrue(NotificationFilterEngine.evaluate(sale, settings).blocked)
        assertFalse(NotificationFilterEngine.evaluate(normal, settings).blocked)
    }

    @Test
    fun neverBlocksIncomingCallsAlarmsOrOwnCaffeineNotification() {
        val settings = QuickFlowSettings(
            notifKeywordFilterEnabled = true,
            notifKeywordRules = "来电, 闹钟, 咖啡因"
        )

        val call = NotificationMeta(
            packageName = "com.android.dialer",
            category = "call",
            title = "来电提醒",
            text = "妈妈"
        )
        val alarm = NotificationMeta(
            packageName = "com.coloros.alarmclock",
            category = "alarm",
            title = "闹钟响铃",
            text = "07:30"
        )
        val own = NotificationMeta(
            packageName = "io.github.quickflow",
            title = "咖啡因常亮",
            text = "剩余 5 分钟"
        )

        assertFalse(NotificationFilterEngine.evaluate(call, settings).blocked)
        assertFalse(NotificationFilterEngine.evaluate(alarm, settings).blocked)
        assertFalse(NotificationFilterEngine.evaluate(own, settings).blocked)
    }
}
