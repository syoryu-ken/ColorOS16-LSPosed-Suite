package io.github.keyforge

import io.github.keyforge.model.HardwareKeyCodes
import io.github.keyforge.model.KeyAction
import io.github.keyforge.model.KeyActionStateMachine
import io.github.keyforge.model.KeyForgeConfig
import io.github.keyforge.model.TriggerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class KeyActionStateMachineTest {

    private lateinit var sm: KeyActionStateMachine

    @Before
    fun setUp() {
        sm = KeyActionStateMachine()
    }

    @Test
    fun singlePowerTap_passesThroughWithoutTrigger() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = false
        )

        val down = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, isDown = true, repeatCount = 0, nowMs = 1000L, config = cfg)
        assertFalse(down.consume)
        assertNull(down.trigger)
        assertEquals(0L, down.deferTimeoutMs)

        val up = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, isDown = false, repeatCount = 0, nowMs = 1050L, config = cfg)
        assertFalse(up.consume)
        assertNull(up.trigger)
    }

    @Test
    fun doublePowerTap_onlyDoubleActive_triggersImmediatelyAndConsumesPair() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.ALIPAY_PAY_CODE,
            triplePowerEnabled = false,
            tapTimeoutMs = 320
        )

        val d1 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1000L, cfg)
        assertFalse(d1.consume)
        assertNull(d1.trigger)

        val u1 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false, 0, 1040L, cfg)
        assertFalse(u1.consume)

        val d2 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1220L, cfg)
        assertTrue(d2.consume)
        assertEquals(0L, d2.deferTimeoutMs)
        assertNotNull(d2.trigger)
        assertEquals(TriggerType.DOUBLE_POWER, d2.trigger?.triggerType)
        assertEquals(KeyAction.ALIPAY_PAY_CODE, d2.trigger?.action)
        assertEquals(220L, d2.trigger?.intervalMs)

        val u2 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false, 0, 1260L, cfg)
        assertTrue(u2.consume)
        assertEquals("power_up_consumed_pair", u2.reason)

        // Subsequent UP passes through
        val u3 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false, 0, 1400L, cfg)
        assertFalse(u3.consume)
    }

    @Test
    fun doublePowerTap_exactBoundaryAndOutOfWindowReset() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = false,
            tapTimeoutMs = 300
        )

        // Out of window: 301ms later -> resets to tap 1
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1000L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false, 0, 1040L, cfg)
        val slowSecond = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1301L, cfg)
        assertFalse(slowSecond.consume)
        assertNull(slowSecond.trigger)
        assertEquals("power_tap_1", slowSecond.reason)

        // Exact boundary from the reset tap: +300ms -> triggers!
        val exactBoundary = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1601L, cfg)
        assertTrue(exactBoundary.consume)
        assertEquals(TriggerType.DOUBLE_POWER, exactBoundary.trigger?.triggerType)
        assertEquals(300L, exactBoundary.trigger?.intervalMs)
    }

    @Test
    fun doubleAndTripleActive_doubleDefersThenFiresOnTimeoutTick() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = true,
            triplePowerAction = KeyAction.WECHAT_SCAN,
            tapTimeoutMs = 320
        )

        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 2000L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false, 0, 2030L, cfg)

        val second = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 2180L, cfg)
        assertTrue(second.consume)
        assertNull(second.trigger)
        assertEquals(320L, second.deferTimeoutMs)
        assertTrue(sm.hasPendingDoubleTap())

        // Early tick before deadline (2180 + 320 = 2500) must not fire
        assertNull(sm.onTimeoutTick(2499L, cfg))
        assertTrue(sm.hasPendingDoubleTap())

        // Tick at deadline fires DOUBLE_POWER
        val deferred = sm.onTimeoutTick(2500L, cfg)
        assertNotNull(deferred)
        assertEquals(TriggerType.DOUBLE_POWER, deferred?.triggerType)
        assertEquals(KeyAction.TOGGLE_FLASHLIGHT, deferred?.action)
        assertEquals(180L, deferred?.intervalMs)
        assertFalse(sm.hasPendingDoubleTap())

        // Duplicate tick returns null
        assertNull(sm.onTimeoutTick(2600L, cfg))
    }

    @Test
    fun doubleAndTripleActive_thirdTapCancelsDeferredDoubleAndFiresTriple() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = true,
            triplePowerAction = KeyAction.LAUNCH_CUSTOM_APP,
            triplePowerCustomPkg = "com.example.camera",
            tapTimeoutMs = 320
        )

        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 3000L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false, 0, 3030L, cfg)

        val second = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 3160L, cfg)
        assertEquals(320L, second.deferTimeoutMs)
        assertTrue(sm.hasPendingDoubleTap())
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, false, 0, 3190L, cfg)

        val third = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 3330L, cfg)
        assertTrue(third.consume)
        assertTrue(third.cancelDeferredTimeout)
        assertFalse(sm.hasPendingDoubleTap())
        assertNotNull(third.trigger)
        assertEquals(TriggerType.TRIPLE_POWER, third.trigger?.triggerType)
        assertEquals(KeyAction.LAUNCH_CUSTOM_APP, third.trigger?.action)
        assertEquals("com.example.camera", third.trigger?.customPackage)
        assertEquals(170L, third.trigger?.intervalMs)

        // Late timeout tick must do nothing
        assertNull(sm.onTimeoutTick(3600L, cfg))
    }

    @Test
    fun tripleOnlyActive_waitsThroughTap2AndTriggersOnTap3() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.SYSTEM_DEFAULT,
            triplePowerEnabled = true,
            triplePowerAction = KeyAction.ALIPAY_SCAN,
            tapTimeoutMs = 300
        )

        val t1 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 5000L, cfg)
        assertFalse(t1.consume)
        assertNull(t1.trigger)

        val t2 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 5150L, cfg)
        assertFalse(t2.consume)
        assertNull(t2.trigger)
        assertEquals(0L, t2.deferTimeoutMs)
        assertEquals("power_tap_2_waiting_triple", t2.reason)

        val t3 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 5310L, cfg)
        assertTrue(t3.consume)
        assertEquals(TriggerType.TRIPLE_POWER, t3.trigger?.triggerType)
        assertEquals(KeyAction.ALIPAY_SCAN, t3.trigger?.action)
    }

    @Test
    fun outOfWindowThirdTap_cancelsDeferredDoubleAndResetsToTap1() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = true,
            triplePowerAction = KeyAction.WECHAT_SCAN,
            tapTimeoutMs = 300
        )

        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1000L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1150L, cfg)
        assertTrue(sm.hasPendingDoubleTap())

        // 400ms later (> 300ms) before timeout tick arrived
        val lateTap = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1550L, cfg)
        assertFalse(lateTap.consume)
        assertTrue(lateTap.cancelDeferredTimeout)
        assertFalse(sm.hasPendingDoubleTap())
        assertEquals("power_tap_1", lateTap.reason)
    }

    @Test
    fun powerLongPressRepeat_passesThroughAndCancelsPendingDeferred() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = true,
            triplePowerAction = KeyAction.WECHAT_SCAN,
            tapTimeoutMs = 320
        )

        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1000L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1150L, cfg)
        assertTrue(sm.hasPendingDoubleTap())

        val repeat = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 1, 1300L, cfg)
        assertFalse(repeat.consume)
        assertTrue(repeat.cancelDeferredTimeout)
        assertFalse(sm.hasPendingDoubleTap())
        assertEquals("power_repeat_passthrough", repeat.reason)
    }

    @Test
    fun emergencySosProtection_passesThroughRapidFourAndFiveTaps() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = true,
            triplePowerAction = KeyAction.WECHAT_SCAN,
            protectEmergencySos = true,
            tapTimeoutMs = 320
        )

        // Rapid 5-tap SOS sequence (150ms spacing)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1000L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1150L, cfg)
        val t3 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1300L, cfg)
        assertEquals(TriggerType.TRIPLE_POWER, t3.trigger?.triggerType)

        val t4 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1450L, cfg)
        assertFalse(t4.consume)
        assertNull(t4.trigger)
        assertEquals("emergency_sos_passthrough", t4.reason)

        val t5 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1600L, cfg)
        assertFalse(t5.consume)
        assertNull(t5.trigger)
        assertEquals("emergency_sos_passthrough", t5.reason)
    }

    @Test
    fun volumeChord_volUpThenVolDownWithinWindow_triggersAndSuppressesRepeatsAndUps() {
        val cfg = KeyForgeConfig(
            enabled = true,
            volumeChordEnabled = true,
            volumeChordAction = KeyAction.TOGGLE_DARK_MODE,
            chordWindowMs = 300,
            volumeAntiMistouchEnabled = true
        )

        val upDown = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 4000L, cfg)
        assertFalse(upDown.consume)
        assertNull(upDown.trigger)

        val downDown = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, true, 0, 4120L, cfg)
        assertTrue(downDown.consume)
        assertNotNull(downDown.trigger)
        assertEquals(TriggerType.VOLUME_CHORD, downDown.trigger?.triggerType)
        assertEquals(KeyAction.TOGGLE_DARK_MODE, downDown.trigger?.action)
        assertEquals(120L, downDown.trigger?.intervalMs)
        assertEquals(HardwareKeyCodes.KEYCODE_VOLUME_UP, downDown.trigger?.rollbackVolumeKey)

        // Held key repeat must be suppressed while chord keys remain down
        val repeatUp = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 1, 4350L, cfg)
        assertTrue(repeatUp.consume)
        assertNull(repeatUp.trigger)

        // Releasing both keys consumes their paired UP events and resets chord state
        val upRelease = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, false, 0, 4400L, cfg)
        assertTrue(upRelease.consume)
        val downRelease = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, false, 0, 4420L, cfg)
        assertTrue(downRelease.consume)

        // Next fresh chord works again (reverse order: VOL- then VOL+)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, true, 0, 5000L, cfg)
        val secondChord = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 5090L, cfg)
        assertTrue(secondChord.consume)
        assertEquals(TriggerType.VOLUME_CHORD, secondChord.trigger?.triggerType)
        assertEquals(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, secondChord.trigger?.rollbackVolumeKey)
    }

    @Test
    fun volumeChord_outOfWindowOrNonOverlapping_doesNotTrigger() {
        val cfg = KeyForgeConfig(
            enabled = true,
            volumeChordEnabled = true,
            volumeChordAction = KeyAction.TOGGLE_FLASHLIGHT,
            chordWindowMs = 250
        )

        // Out of window while held (251ms)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 2000L, cfg)
        val tooLate = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, true, 0, 2251L, cfg)
        assertFalse(tooLate.consume)
        assertNull(tooLate.trigger)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, false, 0, 2300L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, false, 0, 2310L, cfg)

        // Non-overlapping quick press: Vol+ down/up, then Vol- down 50ms later
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 3000L, cfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, false, 0, 3030L, cfg)
        val sequential = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, true, 0, 3080L, cfg)
        assertFalse(sequential.consume)
        assertNull(sequential.trigger)
    }

    @Test
    fun volumeAntiMistouch_suppressesMicroBounceAndDisablesRollbackWhenOff() {
        val enabledAnti = KeyForgeConfig(
            enabled = true,
            volumeChordEnabled = true,
            volumeChordAction = KeyAction.MEDIA_PLAY_PAUSE,
            volumeAntiMistouchEnabled = true
        )

        val first = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 6000L, enabledAnti)
        assertFalse(first.consume)
        val bounce = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 6020L, enabledAnti)
        assertTrue(bounce.consume)
        assertEquals("vol_micro_bounce_suppressed", bounce.reason)

        sm.reset()
        val disabledAnti = enabledAnti.copy(volumeAntiMistouchEnabled = false)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 7000L, disabledAnti)
        val chord = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, true, 0, 7080L, disabledAnti)
        assertTrue(chord.consume)
        assertEquals(0, chord.trigger?.rollbackVolumeKey)
    }

    @Test
    fun moduleDisabled_cancelsPendingAndPassesEverythingThrough() {
        val enabledCfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = true,
            triplePowerAction = KeyAction.WECHAT_SCAN,
            volumeChordEnabled = true,
            volumeChordAction = KeyAction.TOGGLE_SILENT
        )
        val disabledCfg = enabledCfg.copy(enabled = false)

        // Prime a pending deferred double tap while enabled
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1000L, enabledCfg)
        sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1150L, enabledCfg)
        assertTrue(sm.hasPendingDoubleTap())

        // Disable module -> next key event resets & cancels deferred timeout and passes through
        val powerWhileDisabled = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 1250L, disabledCfg)
        assertFalse(powerWhileDisabled.consume)
        assertNull(powerWhileDisabled.trigger)
        assertTrue(powerWhileDisabled.cancelDeferredTimeout)
        assertEquals("module_disabled_passthrough", powerWhileDisabled.reason)
        assertFalse(sm.hasPendingDoubleTap())

        // Volume chord also passes through when disabled
        val vUp = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_UP, true, 0, 2000L, disabledCfg)
        val vDown = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_VOLUME_DOWN, true, 0, 2050L, disabledCfg)
        assertFalse(vUp.consume)
        assertFalse(vDown.consume)
        assertNull(vDown.trigger)

        // Timeout tick when disabled returns null
        assertNull(sm.onTimeoutTick(2500L, disabledCfg))
    }

    @Test
    fun zeroTimestampAndUnmanagedKeys_handledSafely() {
        val cfg = KeyForgeConfig(
            enabled = true,
            doublePowerAction = KeyAction.TOGGLE_FLASHLIGHT,
            triplePowerEnabled = false,
            tapTimeoutMs = 300
        )

        val t1 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 0L, cfg)
        assertFalse(t1.consume)
        val t2 = sm.onKeyEvent(HardwareKeyCodes.KEYCODE_POWER, true, 0, 150L, cfg)
        assertTrue(t2.consume)
        assertEquals(TriggerType.DOUBLE_POWER, t2.trigger?.triggerType)
        assertEquals(150L, t2.trigger?.intervalMs)

        val unmanaged = sm.onKeyEvent(3 /* KEYCODE_HOME */, true, 0, 500L, cfg)
        assertFalse(unmanaged.consume)
        assertEquals("unmanaged_key", unmanaged.reason)
    }
}
