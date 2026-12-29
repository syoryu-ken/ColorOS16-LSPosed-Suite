package io.github.keyforge.model

/**
 * Pure-Kotlin deterministic hardware-key multi-tap & chord state machine.
 *
 * Shared identically by:
 *  - `system_server` (`HardwareKeyHook`) for real physical key interception,
 *  - the in-app Interactive Tester Card (`MainActivity`) for live testing, and
 *  - JVM unit tests (`KeyActionStateMachineTest`).
 */
class KeyActionStateMachine {

    companion object {
        /** Max consecutive tap gap considered part of a rapid Emergency SOS sequence (5-tap SOS). */
        const val SOS_CONSECUTIVE_GAP_MS = 550L

        /** Minimum interval between duplicate non-repeat volume DOWN events to reject switch chatter. */
        const val VOLUME_BOUNCE_THRESHOLD_MS = 40L
    }

    data class TriggerEvent(
        val triggerType: TriggerType,
        val action: KeyAction,
        val customPackage: String = "",
        val intervalMs: Long = 0L,
        val rollbackVolumeKey: Int = 0
    )

    data class KeyDecision(
        val consume: Boolean = false,
        val trigger: TriggerEvent? = null,
        val deferTimeoutMs: Long = 0L,
        val cancelDeferredTimeout: Boolean = false,
        val reason: String = ""
    )

    // Power multi-tap tracking
    private var powerTapCount: Int = 0
    private var lastPowerDownMs: Long = -1L
    private var suppressNextPowerUp: Boolean = false

    // Deferred double-tap state (used only when triple-power is also enabled & bound)
    private var pendingDoubleTap: Boolean = false
    private var pendingDoubleDeadlineMs: Long = 0L
    private var pendingDoubleIntervalMs: Long = 0L

    // Rapid SOS safety tracking (protects 4+/5-tap emergency SOS calls)
    private var sosRapidCount: Int = 0
    private var lastSosPowerDownMs: Long = -1L

    // Volume+ / Volume- chord & anti-mistouch state
    private var volUpDown: Boolean = false
    private var volUpDownMs: Long = 0L
    private var volDownDown: Boolean = false
    private var volDownDownMs: Long = 0L
    private var chordTriggeredWhileHeld: Boolean = false
    private var suppressVolUpUntilUp: Boolean = false
    private var suppressVolDownUntilUp: Boolean = false
    private var lastVolUpProcessedMs: Long = -10_000L
    private var lastVolDownProcessedMs: Long = -10_000L

    fun hasPendingDoubleTap(): Boolean = pendingDoubleTap

    fun reset() {
        resetPowerTapState(clearSos = true)
        resetVolumeState()
    }

    private fun resetPowerTapState(clearSos: Boolean) {
        powerTapCount = 0
        lastPowerDownMs = -1L
        suppressNextPowerUp = false
        pendingDoubleTap = false
        pendingDoubleDeadlineMs = 0L
        pendingDoubleIntervalMs = 0L
        if (clearSos) {
            sosRapidCount = 0
            lastSosPowerDownMs = -1L
        }
    }

    private fun resetVolumeState() {
        volUpDown = false
        volUpDownMs = 0L
        volDownDown = false
        volDownDownMs = 0L
        chordTriggeredWhileHeld = false
        suppressVolUpUntilUp = false
        suppressVolDownUntilUp = false
        lastVolUpProcessedMs = -10_000L
        lastVolDownProcessedMs = -10_000L
    }

    /**
     * Evaluates a single hardware key event at monotonic timestamp [nowMs].
     */
    fun onKeyEvent(
        keyCode: Int,
        isDown: Boolean,
        repeatCount: Int,
        nowMs: Long,
        config: KeyForgeConfig
    ): KeyDecision {
        val cfg = config.normalized()
        if (!cfg.enabled) {
            val hadDeferred = pendingDoubleTap
            reset()
            return KeyDecision(
                consume = false,
                cancelDeferredTimeout = hadDeferred,
                reason = "module_disabled_passthrough"
            )
        }

        return when (keyCode) {
            HardwareKeyCodes.KEYCODE_POWER -> handlePowerKey(isDown, repeatCount, nowMs, cfg)
            HardwareKeyCodes.KEYCODE_VOLUME_UP -> handleVolumeKey(
                isVolumeUp = true,
                isDown = isDown,
                repeatCount = repeatCount,
                nowMs = nowMs,
                cfg = cfg
            )
            HardwareKeyCodes.KEYCODE_VOLUME_DOWN -> handleVolumeKey(
                isVolumeUp = false,
                isDown = isDown,
                repeatCount = repeatCount,
                nowMs = nowMs,
                cfg = cfg
            )
            else -> KeyDecision(consume = false, reason = "unmanaged_key")
        }
    }

    /**
     * Evaluates deferred double-tap expiration when triple-power interception is enabled.
     * Call at `nowMs >= deadline` (scheduled via `KeyDecision.deferTimeoutMs`).
     */
    fun onTimeoutTick(nowMs: Long, config: KeyForgeConfig): TriggerEvent? {
        if (!pendingDoubleTap) return null
        val cfg = config.normalized()
        if (!cfg.enabled) {
            pendingDoubleTap = false
            powerTapCount = 0
            lastPowerDownMs = -1L
            return null
        }
        if (nowMs < pendingDoubleDeadlineMs) {
            return null
        }

        val interval = pendingDoubleIntervalMs
        pendingDoubleTap = false
        pendingDoubleDeadlineMs = 0L
        pendingDoubleIntervalMs = 0L
        powerTapCount = 0
        lastPowerDownMs = -1L

        return if (cfg.isDoublePowerActive()) {
            TriggerEvent(
                triggerType = TriggerType.DOUBLE_POWER,
                action = cfg.doublePowerAction,
                customPackage = cfg.doublePowerCustomPkg,
                intervalMs = interval
            )
        } else {
            null
        }
    }

    private fun handlePowerKey(
        isDown: Boolean,
        repeatCount: Int,
        nowMs: Long,
        cfg: KeyForgeConfig
    ): KeyDecision {
        if (!cfg.isPowerMultiTapActive()) {
            val hadDeferred = pendingDoubleTap
            resetPowerTapState(clearSos = true)
            return KeyDecision(
                consume = false,
                cancelDeferredTimeout = hadDeferred,
                reason = "power_unconfigured_passthrough"
            )
        }

        if (!isDown) {
            return if (suppressNextPowerUp) {
                suppressNextPowerUp = false
                KeyDecision(consume = true, reason = "power_up_consumed_pair")
            } else {
                KeyDecision(consume = false, reason = "power_up_passthrough")
            }
        }

        // Long press repeat must always pass through untouched (power menu / reboot / assistant)
        if (repeatCount > 0) {
            val hadDeferred = pendingDoubleTap
            pendingDoubleTap = false
            powerTapCount = 0
            lastPowerDownMs = -1L
            return KeyDecision(
                consume = false,
                cancelDeferredTimeout = hadDeferred,
                reason = "power_repeat_passthrough"
            )
        }

        // Track rapid emergency SOS sequence (5-tap SOS safety net)
        val sosGap = if (lastSosPowerDownMs >= 0L) nowMs - lastSosPowerDownMs else Long.MAX_VALUE
        sosRapidCount = if (sosGap in 0L..SOS_CONSECUTIVE_GAP_MS) sosRapidCount + 1 else 1
        lastSosPowerDownMs = nowMs

        if (cfg.protectEmergencySos && sosRapidCount >= 4) {
            val hadDeferred = pendingDoubleTap
            resetPowerTapState(clearSos = false)
            return KeyDecision(
                consume = false,
                cancelDeferredTimeout = hadDeferred,
                reason = "emergency_sos_passthrough"
            )
        }

        val windowMs = cfg.tapTimeoutMs.toLong()
        val elapsed = if (lastPowerDownMs >= 0L) nowMs - lastPowerDownMs else Long.MAX_VALUE

        if (powerTapCount == 0 || elapsed !in 0L..windowMs) {
            val hadDeferred = pendingDoubleTap
            pendingDoubleTap = false
            pendingDoubleDeadlineMs = 0L
            pendingDoubleIntervalMs = 0L
            powerTapCount = 1
            lastPowerDownMs = nowMs
            return KeyDecision(
                consume = false,
                cancelDeferredTimeout = hadDeferred,
                reason = "power_tap_1"
            )
        }

        powerTapCount += 1
        lastPowerDownMs = nowMs

        return when (powerTapCount) {
            2 -> {
                if (!cfg.isTriplePowerActive()) {
                    // Only double-tap is active: trigger immediately with zero wait
                    suppressNextPowerUp = true
                    pendingDoubleTap = false
                    powerTapCount = 0
                    lastPowerDownMs = -1L
                    KeyDecision(
                        consume = true,
                        trigger = TriggerEvent(
                            triggerType = TriggerType.DOUBLE_POWER,
                            action = cfg.doublePowerAction,
                            customPackage = cfg.doublePowerCustomPkg,
                            intervalMs = elapsed
                        ),
                        reason = "double_power_immediate"
                    )
                } else if (cfg.isDoublePowerActive()) {
                    // Both double-tap and triple-tap active: defer double-tap until window expires
                    suppressNextPowerUp = true
                    pendingDoubleTap = true
                    pendingDoubleIntervalMs = elapsed
                    pendingDoubleDeadlineMs = nowMs + windowMs
                    KeyDecision(
                        consume = true,
                        deferTimeoutMs = windowMs,
                        reason = "double_power_deferred_for_triple"
                    )
                } else {
                    // Only triple-tap is active (double-tap is SYSTEM_DEFAULT): wait for 3rd tap
                    pendingDoubleTap = false
                    KeyDecision(
                        consume = false,
                        reason = "power_tap_2_waiting_triple"
                    )
                }
            }

            3 -> {
                if (cfg.isTriplePowerActive()) {
                    val hadDeferred = pendingDoubleTap
                    pendingDoubleTap = false
                    pendingDoubleDeadlineMs = 0L
                    pendingDoubleIntervalMs = 0L
                    suppressNextPowerUp = true
                    powerTapCount = 0
                    lastPowerDownMs = -1L
                    KeyDecision(
                        consume = true,
                        trigger = TriggerEvent(
                            triggerType = TriggerType.TRIPLE_POWER,
                            action = cfg.triplePowerAction,
                            customPackage = cfg.triplePowerCustomPkg,
                            intervalMs = elapsed
                        ),
                        cancelDeferredTimeout = hadDeferred,
                        reason = "triple_power_triggered"
                    )
                } else {
                    powerTapCount = 1
                    KeyDecision(consume = false, reason = "power_tap_3_unconfigured")
                }
            }

            else -> {
                val hadDeferred = pendingDoubleTap
                resetPowerTapState(clearSos = false)
                KeyDecision(
                    consume = false,
                    cancelDeferredTimeout = hadDeferred,
                    reason = "power_excess_tap_passthrough"
                )
            }
        }
    }

    private fun handleVolumeKey(
        isVolumeUp: Boolean,
        isDown: Boolean,
        repeatCount: Int,
        nowMs: Long,
        cfg: KeyForgeConfig
    ): KeyDecision {
        if (!cfg.isVolumeChordActive()) {
            resetVolumeState()
            return KeyDecision(consume = false, reason = "volume_chord_disabled_passthrough")
        }

        if (!isDown) {
            if (isVolumeUp) {
                volUpDown = false
                if (!volDownDown) chordTriggeredWhileHeld = false
                if (suppressVolUpUntilUp) {
                    suppressVolUpUntilUp = false
                    return KeyDecision(consume = true, reason = "vol_up_up_suppressed")
                }
                return KeyDecision(consume = false, reason = "vol_up_up_passthrough")
            } else {
                volDownDown = false
                if (!volUpDown) chordTriggeredWhileHeld = false
                if (suppressVolDownUntilUp) {
                    suppressVolDownUntilUp = false
                    return KeyDecision(consume = true, reason = "vol_down_up_suppressed")
                }
                return KeyDecision(consume = false, reason = "vol_down_up_passthrough")
            }
        }

        // Held key repeat handling
        if (repeatCount > 0) {
            val shouldSuppress = chordTriggeredWhileHeld ||
                (if (isVolumeUp) suppressVolUpUntilUp else suppressVolDownUntilUp)
            return KeyDecision(
                consume = shouldSuppress,
                reason = if (shouldSuppress) "vol_repeat_suppressed_after_chord" else "vol_repeat_passthrough"
            )
        }

        // Fresh DOWN event: anti-mistouch micro-bounce guard on identical key
        val lastSameKeyMs = if (isVolumeUp) lastVolUpProcessedMs else lastVolDownProcessedMs
        if (cfg.volumeAntiMistouchEnabled && (nowMs - lastSameKeyMs) in 0L until VOLUME_BOUNCE_THRESHOLD_MS) {
            return KeyDecision(consume = true, reason = "vol_micro_bounce_suppressed")
        }
        if (isVolumeUp) {
            lastVolUpProcessedMs = nowMs
            volUpDown = true
            volUpDownMs = nowMs
        } else {
            lastVolDownProcessedMs = nowMs
            volDownDown = true
            volDownDownMs = nowMs
        }

        // Check simultaneous opposite volume key within chord window
        val oppositeDown = if (isVolumeUp) volDownDown else volUpDown
        val oppositeDownMs = if (isVolumeUp) volDownDownMs else volUpDownMs
        val deltaMs = nowMs - oppositeDownMs

        if (oppositeDown && !chordTriggeredWhileHeld && deltaMs in 0L..cfg.chordWindowMs.toLong()) {
            chordTriggeredWhileHeld = true
            suppressVolUpUntilUp = true
            suppressVolDownUntilUp = true
            val firstPressedKey = if (isVolumeUp) {
                HardwareKeyCodes.KEYCODE_VOLUME_DOWN
            } else {
                HardwareKeyCodes.KEYCODE_VOLUME_UP
            }
            val rollbackKey = if (cfg.volumeAntiMistouchEnabled) firstPressedKey else 0
            return KeyDecision(
                consume = true,
                trigger = TriggerEvent(
                    triggerType = TriggerType.VOLUME_CHORD,
                    action = cfg.volumeChordAction,
                    customPackage = cfg.volumeChordCustomPkg,
                    intervalMs = deltaMs,
                    rollbackVolumeKey = rollbackKey
                ),
                reason = "volume_chord_triggered"
            )
        }

        return KeyDecision(
            consume = false,
            reason = if (isVolumeUp) "vol_up_down_passthrough" else "vol_down_down_passthrough"
        )
    }
}
