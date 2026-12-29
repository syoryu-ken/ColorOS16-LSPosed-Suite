package io.github.quickflow.model

/**
 * Pure JVM state machine for Pillar 1: Screen-off Volume Key Blind Control.
 *
 * Guarantees:
 * - Never interferes when screen is interactive (ON) or master switch is disabled.
 * - Swallows initial ACTION_DOWN when a screen-off long-press feature is applicable,
 *   scheduling a timer at the user-configured threshold (250ms–800ms).
 * - If released BEFORE the threshold -> emits ShortPressAdjustVolume so media volume adjusts smoothly.
 * - If held PAST the threshold -> emits TriggerMediaSkip (when music active) or TriggerTorchToggle
 *   (when no music active & torch enabled for that key), and consumes the subsequent ACTION_UP silently
 *   so volume never jumps.
 */
class VolumeKeyStateMachine {

    enum class VolumeKey {
        UP,
        DOWN
    }

    sealed class Action {
        /** Pass event straight through to Android PhoneWindowManager untouched. */
        data object PassthroughSystem : Action()

        /** Swallow event silently (e.g., key repeat while waiting or UP after long-press fired). */
        data object ConsumeSilent : Action()

        /** Swallow DOWN and schedule [onLongPressTimeout] after [delayMs]. */
        data class ScheduleLongPress(val token: Long, val delayMs: Long) : Action()

        /** Cancel pending timer and adjust media volume by one step for short press. */
        data class ShortPressAdjustVolume(val key: VolumeKey) : Action()

        /** Long-press triggered media track skip. */
        data class TriggerMediaSkip(val nextTrack: Boolean, val haptic: Boolean) : Action()

        /** Long-press triggered rear flashlight toggle. */
        data class TriggerTorchToggle(val haptic: Boolean) : Action()
    }

    private var activeKey: VolumeKey? = null
    private var activeToken: Long = 0L
    private var longPressTriggered: Boolean = false
    private var seqCounter: Long = 0L

    @Synchronized
    fun reset() {
        activeKey = null
        activeToken = 0L
        longPressTriggered = false
    }

    @Synchronized
    fun onKeyDown(
        key: VolumeKey,
        repeatCount: Int,
        isScreenOff: Boolean,
        isMusicActive: Boolean,
        settings: QuickFlowSettings,
        isCallActive: Boolean = false
    ): Action {
        if (!settings.masterEnabled || !isScreenOff || isCallActive) {
            reset()
            return Action.PassthroughSystem
        }

        // Handle OS key-repeat events: swallow while tracking this hold, pass through orphan repeats
        if (repeatCount > 0) {
            return if (activeKey == key) Action.ConsumeSilent else Action.PassthroughSystem
        }

        val canSkip = settings.volMusicSkipEnabled && isMusicActive
        val canTorch = settings.volTorchEnabled && !isMusicActive && matchesTorchKey(key, settings.volTorchKey)

        if (!canSkip && !canTorch) {
            // Neither feature applies to this key right now; let Android handle it natively
            // without hijacking any already-active hold on the other key.
            return Action.PassthroughSystem
        }

        // Fresh press
        activeKey = key
        longPressTriggered = false
        val token = ++seqCounter
        activeToken = token
        val thresholdMs = QuickFlowSettings.clampVolLongPressMs(settings.volLongPressMs).toLong()
        return Action.ScheduleLongPress(token = token, delayMs = thresholdMs)
    }

    @Synchronized
    fun onLongPressTimeout(
        token: Long,
        isScreenOff: Boolean,
        isMusicActive: Boolean,
        settings: QuickFlowSettings,
        isCallActive: Boolean = false
    ): Action {
        val key = activeKey ?: return Action.ConsumeSilent
        if (token != activeToken || longPressTriggered) {
            return Action.ConsumeSilent
        }
        if (!settings.masterEnabled || !isScreenOff || isCallActive) {
            reset()
            return Action.ConsumeSilent
        }

        // Music skip takes priority when music is active
        if (settings.volMusicSkipEnabled && isMusicActive) {
            longPressTriggered = true
            val isNext = resolveSkipNext(key, settings.volSwapDirection)
            return Action.TriggerMediaSkip(nextTrack = isNext, haptic = settings.volHapticEnabled)
        }

        // Fallback to torch toggle when no music is playing
        if (settings.volTorchEnabled && !isMusicActive && matchesTorchKey(key, settings.volTorchKey)) {
            longPressTriggered = true
            return Action.TriggerTorchToggle(haptic = settings.volHapticEnabled)
        }

        // Conditions changed mid-press (e.g. music stopped and torch disabled): replay volume step
        longPressTriggered = true
        return Action.ShortPressAdjustVolume(key)
    }

    @Synchronized
    fun onKeyUp(
        key: VolumeKey,
        isScreenOff: Boolean,
        settings: QuickFlowSettings
    ): Action {
        if (activeKey != key) {
            return Action.PassthroughSystem
        }
        val alreadyTriggered = longPressTriggered
        reset()

        if (alreadyTriggered) {
            return Action.ConsumeSilent
        }

        // Short press while screen was off -> adjust volume cleanly
        return if (settings.masterEnabled && isScreenOff) {
            Action.ShortPressAdjustVolume(key)
        } else {
            Action.PassthroughSystem
        }
    }

    companion object {
        fun resolveSkipNext(key: VolumeKey, swapDirection: Boolean): Boolean {
            val defaultNext = (key == VolumeKey.UP)
            return if (swapDirection) !defaultNext else defaultNext
        }

        fun matchesTorchKey(key: VolumeKey, choice: TorchKeyChoice): Boolean = when (choice) {
            TorchKeyChoice.BOTH -> true
            TorchKeyChoice.VOLUME_UP -> key == VolumeKey.UP
            TorchKeyChoice.VOLUME_DOWN -> key == VolumeKey.DOWN
        }
    }
}
