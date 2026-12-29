package io.github.quickflow

import io.github.quickflow.model.QuickFlowSettings
import io.github.quickflow.model.TorchKeyChoice
import io.github.quickflow.model.VolumeKeyStateMachine
import io.github.quickflow.model.VolumeKeyStateMachine.Action
import io.github.quickflow.model.VolumeKeyStateMachine.VolumeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeKeyStateMachineTest {

    @Test
    fun screenOn_alwaysPassesThroughToSystem() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings()

        val down = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = false, isMusicActive = true, settings = settings)
        val up = sm.onKeyUp(VolumeKey.UP, isScreenOff = false, settings = settings)

        assertEquals(Action.PassthroughSystem, down)
        assertEquals(Action.PassthroughSystem, up)
    }

    @Test
    fun masterDisabled_alwaysPassesThroughToSystem() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(masterEnabled = false)

        val down = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
        assertEquals(Action.PassthroughSystem, down)
    }

    @Test
    fun shortPressWhileScreenOff_adjustsVolumeCleanly() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(volLongPressMs = 420)

        val down = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
        assertTrue(down is Action.ScheduleLongPress)
        assertEquals(420L, (down as Action.ScheduleLongPress).delayMs)

        // Released before timer expires
        val up = sm.onKeyUp(VolumeKey.UP, isScreenOff = true, settings = settings)
        assertEquals(Action.ShortPressAdjustVolume(VolumeKey.UP), up)

        // Stale timer firing after release is ignored
        val stale = sm.onLongPressTimeout(down.token, isScreenOff = true, isMusicActive = true, settings = settings)
        assertEquals(Action.ConsumeSilent, stale)
    }

    @Test
    fun longPressWithMusicActive_skipsTrackAndSwallowsUp() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(volSwapDirection = false, volHapticEnabled = true)

        val down = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        // OS repeat events while holding must be swallowed silently
        val repeat = sm.onKeyDown(VolumeKey.UP, 1, isScreenOff = true, isMusicActive = true, settings = settings)
        assertEquals(Action.ConsumeSilent, repeat)

        // Timer triggers MEDIA_NEXT
        val fired = sm.onLongPressTimeout(down.token, isScreenOff = true, isMusicActive = true, settings = settings)
        assertEquals(Action.TriggerMediaSkip(nextTrack = true, haptic = true), fired)

        // Subsequent UP must NOT adjust volume
        val up = sm.onKeyUp(VolumeKey.UP, isScreenOff = true, settings = settings)
        assertEquals(Action.ConsumeSilent, up)
    }

    @Test
    fun swapDirection_reversesNextAndPrevious() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(volSwapDirection = true, volHapticEnabled = false)

        val downUp = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        val skipFromUp = sm.onLongPressTimeout(downUp.token, isScreenOff = true, isMusicActive = true, settings = settings)
        assertEquals(Action.TriggerMediaSkip(nextTrack = false, haptic = false), skipFromUp)
        sm.onKeyUp(VolumeKey.UP, isScreenOff = true, settings = settings)

        val downDn = sm.onKeyDown(VolumeKey.DOWN, 0, isScreenOff = true, isMusicActive = true, settings = settings)
            as Action.ScheduleLongPress
        val skipFromDown = sm.onLongPressTimeout(downDn.token, isScreenOff = true, isMusicActive = true, settings = settings)
        assertEquals(Action.TriggerMediaSkip(nextTrack = true, haptic = false), skipFromDown)
    }

    @Test
    fun noMusicActive_fallsBackToTorchOnConfiguredKey() {
        val sm = VolumeKeyStateMachine()
        val settings = QuickFlowSettings(
            volMusicSkipEnabled = true,
            volTorchEnabled = true,
            volTorchKey = TorchKeyChoice.VOLUME_UP,
            volHapticEnabled = true
        )

        // Volume Down does NOT match VOLUME_UP torch key -> passes through natively
        val downOther = sm.onKeyDown(VolumeKey.DOWN, 0, isScreenOff = true, isMusicActive = false, settings = settings)
        assertEquals(Action.PassthroughSystem, downOther)

        // Volume Up matches -> triggers torch toggle
        val downTorch = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = false, settings = settings)
            as Action.ScheduleLongPress
        val fired = sm.onLongPressTimeout(downTorch.token, isScreenOff = true, isMusicActive = false, settings = settings)
        assertEquals(Action.TriggerTorchToggle(haptic = true), fired)
        assertEquals(Action.ConsumeSilent, sm.onKeyUp(VolumeKey.UP, isScreenOff = true, settings = settings))
    }

    @Test
    fun thresholdClamping_enforcesBounds250To800() {
        val sm = VolumeKeyStateMachine()
        val tooLow = QuickFlowSettings(volLongPressMs = 50)
        val tooHigh = QuickFlowSettings(volLongPressMs = 2000)

        val lowAct = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = tooLow)
            as Action.ScheduleLongPress
        assertEquals(250L, lowAct.delayMs)
        sm.reset()

        val highAct = sm.onKeyDown(VolumeKey.UP, 0, isScreenOff = true, isMusicActive = true, settings = tooHigh)
            as Action.ScheduleLongPress
        assertEquals(800L, highAct.delayMs)
    }
}
