package io.github.quickflow

import io.github.quickflow.model.CaffeineMode
import io.github.quickflow.model.CaffeineStateMachine
import io.github.quickflow.model.FlagSecureMode
import io.github.quickflow.model.NotificationFilterEngine
import io.github.quickflow.model.NotificationFilterEngine.NotificationMeta
import io.github.quickflow.model.PackageFilterRules
import io.github.quickflow.model.QuickFlowSettings
import io.github.quickflow.model.StatusBarGestureRecognizer
import io.github.quickflow.model.StatusBarGestureRecognizer.Event
import io.github.quickflow.model.StatusBarLongPressAction
import io.github.quickflow.model.TorchKeyChoice
import io.github.quickflow.model.VolumeKeyStateMachine
import io.github.quickflow.model.VolumeKeyStateMachine.Action
import io.github.quickflow.model.VolumeKeyStateMachine.VolumeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive edge-case test suite covering:
 *  - Volume key bursts, overlapping chords, orphan key-repeats, call interference & mid-hold state drift
 *  - Status bar gesture exact boundary thresholds (double-tap window/distance, slide dominance, vertical yield, NaN guards)
 *  - FLAG_SECURE global/whitelist/blacklist parsing & wildcard boundary rules
 *  - Notification filter regex delimiters, malformed patterns, system-nag package scoping & protected categories
 *  - Caffeine tile cycle resets, countdown boundaries, clock skew & formatting edge cases
 */
class QuickFlowEdgeCasesTest {

    private val density = 3f // 24dp = 72px, 28dp = 84px, 36dp = 108px
    private val barWidth = 1080f

    // =========================================================================
    // 1. Volume Key Bursts & Edge Cases
    // =========================================================================

    @Test
    fun volumeBurst_rapidShortPressesEmitVolumeStepsAndIgnoreStaleTokens() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(volLongPressMs = 400)
        val tokens = mutableListOf<Long>()

        val sequence = listOf(VolumeKey.UP, VolumeKey.UP, VolumeKey.DOWN, VolumeKey.UP, VolumeKey.DOWN)
        for (key in sequence) {
            val down = sm.onKeyDown(key, repeatCount = 0, isScreenOff = true, isMusicActive = true, settings = settings)
            assertTrue("Expected ScheduleLongPress for $key", down is Action.ScheduleLongPress)
            tokens.add((down as Action.ScheduleLongPress).token)

            val up = sm.onKeyUp(key, isScreenOff = true, settings = settings)
            assertEquals(Action.ShortPressAdjustVolume(key), up)
        }

        // Every stale timer token from the burst must be ignored silently
        for (staleToken in tokens) {
            assertEquals(
                Action.ConsumeSilent,
                sm.onLongPressTimeout(staleToken, isScreenOff = true, isMusicActive = true, settings = settings)
            )
        }
    }

    @Test
    fun volumeBurst_overlappingChordHandsOffCleanlyToLatestKey() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(volSwapDirection = false, volHapticEnabled = true)

        val downUp = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        // Press DOWN while UP is still held
        val downDn = sm.onKeyDown(VolumeKey.DOWN, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress

        // Stale UP token must not fire
        assertEquals(
            Action.ConsumeSilent,
            sm.onLongPressTimeout(downUp.token, isScreenOff = true, isMusicActive = true, settings = settings)
        )
        // Releasing UP while DOWN is active must not cancel DOWN
        assertEquals(
            Action.PassthroughSystem,
            sm.onKeyUp(VolumeKey.UP, isScreenOff = true, settings = settings)
        )
        // DOWN timeout fires PREVIOUS track cleanly
        assertEquals(
            Action.TriggerMediaSkip(nextTrack = false, haptic = true),
            sm.onLongPressTimeout(downDn.token, isScreenOff = true, isMusicActive = true, settings = settings)
        )
        // Releasing DOWN after firing is swallowed silently
        assertEquals(
            Action.ConsumeSilent,
            sm.onKeyUp(VolumeKey.DOWN, isScreenOff = true, settings = settings)
        )
    }

    @Test
    fun volumeEdge_orphanKeyRepeatNeverStartsPhantomLongPress() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings()

        // Screen was ON when key was initially pressed (so state machine stayed idle),
        // then screen turned off and an OS repeat arrives -> must pass through untouched
        val orphanRepeat = sm.onKeyDown(
            key = VolumeKey.UP,
            repeatCount = 2,
            isScreenOff = true,
            isMusicActive = true,
            settings = settings
        )
        assertEquals(Action.PassthroughSystem, orphanRepeat)

        // While tracking UP, an orphan repeat for DOWN also passes through without hijacking UP
        val downUp = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        assertEquals(
            Action.PassthroughSystem,
            sm.onKeyDown(VolumeKey.DOWN, 1, isScreenOff = true, isMusicActive = true, settings = settings)
        )
        // Original UP hold still completes cleanly
        assertEquals(
            Action.TriggerMediaSkip(nextTrack = true, haptic = true),
            sm.onLongPressTimeout(downUp.token, isScreenOff = true, isMusicActive = true, settings = settings)
        )
    }

    @Test
    fun volumeEdge_activeCallAndMidHoldDriftYieldSafely() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(volMusicSkipEnabled = true, volTorchEnabled = false)

        // Incoming or active phone call -> pass through on key down
        assertEquals(
            Action.PassthroughSystem,
            sm.onKeyDown(VolumeKey.DOWN, 0, isScreenOff = true, isMusicActive = true, settings = settings, isCallActive = true)
        )

        // Call arrives mid-hold -> timeout cancels cleanly without firing skip/torch
        val down1 = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        assertEquals(
            Action.ConsumeSilent,
            sm.onLongPressTimeout(down1.token, isScreenOff = true, isMusicActive = true, settings = settings, isCallActive = true)
        )

        // Music stops mid-hold while torch is disabled -> timeout falls back to ShortPressAdjustVolume
        val down2 = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        assertEquals(
            Action.ShortPressAdjustVolume(VolumeKey.UP),
            sm.onLongPressTimeout(down2.token, isScreenOff = true, isMusicActive = false, settings = settings)
        )
        // Subsequent release after fallback must not double-adjust volume
        assertEquals(Action.ConsumeSilent, sm.onKeyUp(VolumeKey.UP, isScreenOff = true, settings = settings))

        // Screen wakes mid-hold -> timeout resets silently
        val down3 = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        assertEquals(
            Action.ConsumeSilent,
            sm.onLongPressTimeout(down3.token, isScreenOff = false, isMusicActive = true, settings = settings)
        )
    }

    @Test
    fun volumeEdge_torchKeyChoicesVolumeDownAndBoth() {
        val sm = VolumeKeyStateMachine()
        val downOnly = QuickFlowSettings(volMusicSkipEnabled = false, volTorchEnabled = true, volTorchKey = TorchKeyChoice.VOLUME_DOWN)
        assertEquals(
            Action.PassthroughSystem,
            sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = false, settings = downOnly)
        )
        val dnPress = sm.onKeyDown(VolumeKey.DOWN, 0, isScreenOff = true, isMusicActive = false, settings = downOnly)
            as Action.ScheduleLongPress
        assertEquals(
            Action.TriggerTorchToggle(haptic = true),
            sm.onLongPressTimeout(dnPress.token, isScreenOff = true, isMusicActive = false, settings = downOnly)
        )
        sm.onKeyUp(VolumeKey.DOWN, isScreenOff = true, settings = downOnly)

        val both = downOnly.copy(volTorchKey = TorchKeyChoice.BOTH, volHapticEnabled = false)
        for (k in listOf(VolumeKey.UP, VolumeKey.DOWN)) {
            val press = sm.onKeyDown(k, 0, isScreenOff = true, isMusicActive = false, settings = both)
                as Action.ScheduleLongPress
            assertEquals(
                Action.TriggerTorchToggle(haptic = false),
                sm.onLongPressTimeout(press.token, isScreenOff = true, isMusicActive = false, settings = both)
            )
            assertEquals(Action.ConsumeSilent, sm.onKeyUp(k, isScreenOff = true, settings = both))
        }
    }

    // =========================================================================
    // 2. Status Bar Gesture Boundary Thresholds
    // =========================================================================

    @Test
    fun statusBarBoundary_exactDoubleTapWindowAndDistanceLimits() {
        val settings = QuickFlowSettings(
            sbDoubleTapSleepEnabled = true,
            sbDoubleTapWindowMs = 300,
            sbLongPressAction = StatusBarLongPressAction.NONE
        )

        // Exact window boundary (dt == 300ms) and exact max distance (36dp = 108px) -> triggers sleep
        val recExact = StatusBarGestureRecognizer()
        recExact.onTouchDown(400f, 20f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        recExact.onTouchUp(400f, 20f, eventTimeMs = 1050L, barWidthPx = barWidth, density = density, settings = settings)
        recExact.onTouchDown(508f, 20f, eventTimeMs = 1300L, currentBrightness01 = 0.5f, settings = settings)
        val exactUp = recExact.onTouchUp(508f, 20f, eventTimeMs = 1350L, barWidthPx = barWidth, density = density, settings = settings)
        assertEquals(Event.DoubleTapSleep, exactUp)

        // 1ms past window (dt == 301ms) -> does NOT trigger sleep
        val recLate = StatusBarGestureRecognizer()
        recLate.onTouchDown(400f, 20f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        recLate.onTouchUp(400f, 20f, eventTimeMs = 1050L, barWidthPx = barWidth, density = density, settings = settings)
        recLate.onTouchDown(400f, 20f, eventTimeMs = 1301L, currentBrightness01 = 0.5f, settings = settings)
        val lateUp = recLate.onTouchUp(400f, 20f, eventTimeMs = 1351L, barWidthPx = barWidth, density = density, settings = settings)
        assertFalse(lateUp is Event.DoubleTapSleep)

        // Beyond 36dp distance (109px) -> tap 2 doesn't trigger sleep, but becomes anchor for tap 3!
        val recFar = StatusBarGestureRecognizer()
        recFar.onTouchDown(200f, 20f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        recFar.onTouchUp(200f, 20f, eventTimeMs = 1040L, barWidthPx = barWidth, density = density, settings = settings)
        recFar.onTouchDown(309f, 20f, eventTimeMs = 1150L, currentBrightness01 = 0.5f, settings = settings)
        val farUp = recFar.onTouchUp(309f, 20f, eventTimeMs = 1190L, barWidthPx = barWidth, density = density, settings = settings)
        assertFalse(farUp is Event.DoubleTapSleep)
        // Third tap right next to tap 2 within 300ms triggers sleep cleanly
        recFar.onTouchDown(312f, 22f, eventTimeMs = 1300L, currentBrightness01 = 0.5f, settings = settings)
        val thirdUp = recFar.onTouchUp(312f, 22f, eventTimeMs = 1340L, barWidthPx = barWidth, density = density, settings = settings)
        assertEquals(Event.DoubleTapSleep, thirdUp)
    }

    @Test
    fun statusBarBoundary_horizontalDominanceAndVerticalYieldThresholds() {
        val settings = QuickFlowSettings(
            sbSlideBrightnessEnabled = true,
            sbLongPressAction = StatusBarLongPressAction.TORCH
        )

        // Exactly at tap slop (24dp = 72px) -> does NOT enter brightness slide yet
        val rec = StatusBarGestureRecognizer()
        val down = rec.onTouchDown(300f, 20f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
            as Event.ScheduleLongPress
        assertEquals(Event.None, rec.onTouchMove(372f, 20f, barWidthPx = barWidth, density = density, settings = settings))
        assertFalse(rec.isSlidingBrightness())

        // Diagonal drag past 24dp where |dx| <= |dy| * 1.35 (dx=80, dy=65 -> 80 <= 87.75):
        // cancels long-press without entering brightness slide
        val diagEv = rec.onTouchMove(380f, 85f, barWidthPx = barWidth, density = density, settings = settings)
        assertEquals(Event.CancelLongPress, diagEv)
        assertFalse(rec.isSlidingBrightness())
        // Stale long-press token must not fire after cancellation
        assertEquals(Event.None, rec.onLongPressTimeout(down.token, settings))

        // Vertical pull just past 28dp (85px down, 10px right) yields permanently for that pointer
        val recVert = StatusBarGestureRecognizer()
        val downV = recVert.onTouchDown(500f, 10f, eventTimeMs = 2000L, currentBrightness01 = 0.5f, settings = settings)
            as Event.ScheduleLongPress
        assertEquals(
            Event.CancelLongPress,
            recVert.onTouchMove(510f, 95f, barWidthPx = barWidth, density = density, settings = settings)
        )
        assertEquals(Event.None, recVert.onLongPressTimeout(downV.token, settings))
        assertEquals(
            Event.None,
            recVert.onTouchMove(900f, 95f, barWidthPx = barWidth, density = density, settings = settings)
        )
        assertFalse(recVert.isSlidingBrightness())
    }

    @Test
    fun statusBarBoundary_touchCancelAndNonFiniteBrightnessAndHapticToggle() {
        val settingsNoHaptic = QuickFlowSettings(
            sbSlideBrightnessEnabled = true,
            sbSlideHapticTicks = false,
            sbLongPressAction = StatusBarLongPressAction.TORCH
        )

        val rec = StatusBarGestureRecognizer()
        val down = rec.onTouchDown(400f, 20f, eventTimeMs = 1000L, currentBrightness01 = Float.NaN, settings = settingsNoHaptic)
            as Event.ScheduleLongPress
        // NaN initial brightness falls back safely to 0.5f (50%)
        val start = rec.onTouchMove(480f, 20f, barWidthPx = barWidth, density = density, settings = settingsNoHaptic)
            as Event.BrightnessUpdate
        assertEquals(50, start.percent)
        // Crossing 100% with haptic ticks disabled emits null milestone
        val toMax = rec.onTouchMove(1080f, 20f, barWidthPx = barWidth, density = density, settings = settingsNoHaptic)
            as Event.BrightnessUpdate
        assertEquals(100, toMax.percent)
        assertNull(toMax.hapticMilestone)

        // Cancel mid-slide resets cleanly and rejects stale long-press token
        rec.onTouchCancel()
        assertFalse(rec.isSlidingBrightness())
        assertEquals(Event.None, rec.onLongPressTimeout(down.token, settingsNoHaptic))

        // Non-finite & zero-width math safety
        assertEquals(0.5f, StatusBarGestureRecognizer.computeBrightness(Float.NaN, 0f, 1080f, 1.0f), 0.001f)
        assertEquals(0.6f, StatusBarGestureRecognizer.computeBrightness(Float.NaN, 108f, 1080f, 1.0f), 0.001f)
        assertEquals(0.4f, StatusBarGestureRecognizer.computeBrightness(0.4f, Float.POSITIVE_INFINITY, 1080f, 1.0f), 0.001f)
        assertEquals(0.4f, StatusBarGestureRecognizer.computeBrightness(0.4f, 100f, 0f, 1.0f), 0.001f)
        assertEquals(50, StatusBarGestureRecognizer.brightnessToPercent(Float.NaN))
        assertEquals(0, StatusBarGestureRecognizer.brightnessToPercent(StatusBarGestureRecognizer.MIN_BRIGHTNESS_FLOAT))
        assertEquals(255, StatusBarGestureRecognizer.brightnessTo255(1.0f))
        assertEquals(128, StatusBarGestureRecognizer.brightnessTo255(Float.NaN))
        // Leaving 50% must not re-fire milestone 50
        assertNull(StatusBarGestureRecognizer.detectHapticMilestone(50, 51))
        assertNull(StatusBarGestureRecognizer.detectHapticMilestone(50, 49))
    }

    // =========================================================================
    // 3. FLAG_SECURE Whitelist / Blacklist / Wildcard Rules
    // =========================================================================

    @Test
    fun flagSecureRules_edgeCasesForEmptyNullWildcardsChineseSeparatorsAndInvalidTokens() {
        val raw = """
            # Full-line comment
            com.bank.*，com.pay.app；com.vault.safe
            *  com.invalid!pkg  com.bad/path
            com.bank.* # duplicate & inline comment
        """.trimIndent()

        val parsed = PackageFilterRules.parsePackageSet(raw)
        assertEquals(setOf("com.bank.*", "com.pay.app", "com.vault.safe", "*"), parsed)

        // Bare "*" must NOT match arbitrary packages
        assertFalse(PackageFilterRules.matchesPackage("com.random.app", setOf("*")))

        // Prefix wildcard "com.bank.*" matches children, NOT bare "com.bank" or "com.banking"
        assertTrue(PackageFilterRules.matchesPackage("com.bank.mobile", parsed))
        assertTrue(PackageFilterRules.matchesPackage("com.bank.sub.pay", parsed))
        assertFalse(PackageFilterRules.matchesPackage("com.bank", parsed))
        assertFalse(PackageFilterRules.matchesPackage("com.banking.app", parsed))

        // Null / blank package name behavior across modes
        assertTrue(PackageFilterRules.shouldBypassFlagSecure(true, true, FlagSecureMode.GLOBAL, null, parsed))
        assertFalse(PackageFilterRules.shouldBypassFlagSecure(true, true, FlagSecureMode.WHITELIST, null, parsed))
        assertFalse(PackageFilterRules.shouldBypassFlagSecure(true, true, FlagSecureMode.WHITELIST, "", parsed))
        assertTrue(PackageFilterRules.shouldBypassFlagSecure(true, true, FlagSecureMode.BLACKLIST, null, parsed))

        // Empty rule set: WHITELIST bypasses nothing, BLACKLIST bypasses everything
        assertFalse(PackageFilterRules.shouldBypassFlagSecure(true, true, FlagSecureMode.WHITELIST, "com.any.app", emptySet()))
        assertTrue(PackageFilterRules.shouldBypassFlagSecure(true, true, FlagSecureMode.BLACKLIST, "com.any.app", emptySet()))

        // Master off or bypass off always returns false regardless of mode
        for (mode in FlagSecureMode.entries) {
            assertFalse(PackageFilterRules.shouldBypassFlagSecure(false, true, mode, "com.pay.app", parsed))
            assertFalse(PackageFilterRules.shouldBypassFlagSecure(true, false, mode, "com.pay.app", parsed))
        }
    }

    // =========================================================================
    // 4. Notification Filter Rules Edge Cases
    // =========================================================================

    @Test
    fun notificationFilter_regexWithCommasEscapedSlashesAndMalformedPatterns() {
        val rules = """
            # Ignore comments
            /\d{1,3}元无门槛/, /[unclosed/, /https?:\/\/ad\.promo/；限时秒杀
            //
        """.trimIndent()

        val compiled = NotificationFilterEngine.compileKeywordRules(rules)
        // Malformed /[unclosed/ is safely skipped; valid regexes + literal + "//" survive
        assertEquals(4, compiled.size)

        val settings = QuickFlowSettings(
            notifHideAdbEnabled = false,
            notifHideImeEnabled = false,
            notifHideBgOverlayEnabled = false,
            notifKeywordFilterEnabled = true,
            notifKeywordRules = rules
        )

        val coupon = NotificationMeta(packageName = "com.shop.mall", title = "福利", text = "送您 50元无门槛 礼券")
        val adLink = NotificationMeta(packageName = "com.browser.app", subText = "https://ad.promo/click")
        val normal = NotificationMeta(packageName = "com.mail.app", title = "会议纪要", text = "明天上午十点开会")

        val d1 = NotificationFilterEngine.evaluate(coupon, settings)
        assertTrue(d1.blocked)
        assertTrue(d1.reason.startsWith("正则:"))

        val d2 = NotificationFilterEngine.evaluate(adLink, settings)
        assertTrue(d2.blocked)

        assertFalse(NotificationFilterEngine.evaluate(normal, settings).blocked)
    }

    @Test
    fun notificationFilter_systemNagRulesScopedToSystemPackagesAndProtectCriticalCategories() {
        val settings = QuickFlowSettings(
            notifHideAdbEnabled = true,
            notifHideImeEnabled = true,
            notifHideBgOverlayEnabled = true,
            notifKeywordFilterEnabled = true,
            notifKeywordRules = "未接来电, /紧急/"
        )

        // Regular chat app mentioning USB debugging, IME selection, or background running must NOT be blocked
        val chatAdb = NotificationMeta(
            packageName = "com.tencent.mm",
            title = "开发群",
            text = "请先开启 USB 调试 并检查选择输入法与正在后台运行权限"
        )
        assertFalse(NotificationFilterEngine.evaluate(chatAdb, settings).blocked)

        // ColorOS / Oplus notification manager posting wireless debugging nag IS blocked
        val oplusWirelessAdb = NotificationMeta(
            packageName = "com.oplus.notificationmanager",
            title = "已连接无线调试",
            text = "点按关闭"
        )
        assertTrue(NotificationFilterEngine.evaluate(oplusWirelessAdb, settings).blocked)

        // Missed call (case-insensitive category) is protected even if keyword matches
        val missedCall = NotificationMeta(
            packageName = "com.android.dialer",
            category = "MISSED_CALL",
            title = "未接来电",
            text = "紧急联系人"
        )
        assertFalse(NotificationFilterEngine.evaluate(missedCall, settings).blocked)

        // Master disabled allows everything including ADB nag
        val masterOff = settings.copy(masterEnabled = false)
        assertFalse(NotificationFilterEngine.evaluate(oplusWirelessAdb, masterOff).blocked)

        // Regex input length cap (512 chars): match past 512 chars is safely skipped by regex, while earlier match succeeds
        val longPrefix = "a".repeat(600)
        val tailOnlyRegex = NotificationMeta(
            packageName = "com.news.app",
            title = "长通知",
            text = "$longPrefix 紧急"
        )
        assertFalse(NotificationFilterEngine.evaluate(tailOnlyRegex, settings).blocked)
    }

    // =========================================================================
    // 5. Caffeine Tile Cycle Resets & Countdown Boundaries
    // =========================================================================

    @Test
    fun caffeineCycle_multiWraparoundAndMidTimerResetSemantics() {
        // Two full cycles confirm clean wraparound OFF -> 5m -> 15m -> 30m -> INFINITE -> OFF
        var mode = CaffeineMode.OFF
        val visited = mutableListOf<CaffeineMode>()
        repeat(10) {
            mode = CaffeineStateMachine.next(mode)
            visited.add(mode)
        }
        assertEquals(
            listOf(
                CaffeineMode.MIN_5, CaffeineMode.MIN_15, CaffeineMode.MIN_30, CaffeineMode.INFINITE, CaffeineMode.OFF,
                CaffeineMode.MIN_5, CaffeineMode.MIN_15, CaffeineMode.MIN_30, CaffeineMode.INFINITE, CaffeineMode.OFF
            ),
            visited
        )

        // Mid-countdown mode switch resets timer cleanly from the new activation timestamp
        val t0 = 50_000L
        val tSwitch = t0 + 240_000L // 4 minutes elapsed in 5m mode (1 minute left)
        assertEquals(60_000L, CaffeineStateMachine.remainingMillis(CaffeineMode.MIN_5, t0, tSwitch))

        val nextMode = CaffeineStateMachine.next(CaffeineMode.MIN_5)
        assertEquals(CaffeineMode.MIN_15, nextMode)
        assertEquals(900_000L, CaffeineStateMachine.remainingMillis(nextMode, tSwitch, tSwitch))
        assertEquals("15:00", CaffeineStateMachine.formatRemaining(nextMode, 900_000L))

        // Resetting to OFF always reports 0ms remaining, not expired, and "已关闭"
        assertFalse(CaffeineMode.OFF.isActive)
        assertEquals(0L, CaffeineStateMachine.remainingMillis(CaffeineMode.OFF, tSwitch, tSwitch + 10_000L))
        assertFalse(CaffeineStateMachine.isExpired(CaffeineMode.OFF, tSwitch, tSwitch + 10_000L))
        assertEquals("已关闭", CaffeineStateMachine.formatRemaining(CaffeineMode.OFF, 0L))
    }

    @Test
    fun caffeineEdge_clockSkewAndSubSecondExpirationFormatting() {
        val start = 100_000L
        val mode = CaffeineMode.MIN_5 // 300_000ms

        // Backward clock skew (nowMs < activatedAtMs) clamps elapsed to 0 instead of exceeding duration
        assertEquals(300_000L, CaffeineStateMachine.remainingMillis(mode, start, start - 50_000L))
        assertFalse(CaffeineStateMachine.isExpired(mode, start, start - 50_000L))

        // 1ms before expiration -> still active, rounds up cleanly to "1秒"
        val rem1Ms = CaffeineStateMachine.remainingMillis(mode, start, start + 299_999L)
        assertEquals(1L, rem1Ms)
        assertFalse(CaffeineStateMachine.isExpired(mode, start, start + 299_999L))
        assertEquals("1秒", CaffeineStateMachine.formatRemaining(mode, rem1Ms))

        // Exact expiration & far past expiration -> clamped to 0L and expired
        assertTrue(CaffeineStateMachine.isExpired(mode, start, start + 300_000L))
        assertEquals(0L, CaffeineStateMachine.remainingMillis(mode, start, start + 999_999L))
        assertEquals("0秒", CaffeineStateMachine.formatRemaining(mode, 0L))

        // Minute/second formatting boundaries
        assertEquals("1:01", CaffeineStateMachine.formatRemaining(mode, 60_001L))
        assertEquals("1:00", CaffeineStateMachine.formatRemaining(mode, 60_000L))
        assertEquals("1:00", CaffeineStateMachine.formatRemaining(mode, 59_001L))
        assertEquals("59秒", CaffeineStateMachine.formatRemaining(mode, 59_000L))
    }
}
