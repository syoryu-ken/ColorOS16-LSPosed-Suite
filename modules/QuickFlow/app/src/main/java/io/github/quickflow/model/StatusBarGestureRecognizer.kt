package io.github.quickflow.model

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure JVM touch gesture recognizer for Pillar 2: Status Bar One-Handed Gestures.
 *
 * Shared directly between:
 *  - `StatusBarGestureHook` in `com.android.systemui`
 *  - `StatusBarPracticeView` interactive simulator inside the QuickFlow UI
 *  - JVM unit tests
 *
 * Gesture separation guarantees:
 *  - Vertical downward swipes (pulling down notification shade / ColorOS Control Center)
 *    immediately cancel gesture tracking and yield to the system untouched.
 *  - Horizontal drag > 24dp with horizontal dominance locks into brightness slide mode,
 *    canceling any pending double-tap or long-press.
 *  - Clean double-tap within configured window (220ms–450ms) and <= 24dp slop triggers lock screen.
 *  - Stationary hold >= configured long-press duration (default 550ms) triggers custom shortcut.
 */
class StatusBarGestureRecognizer {

    companion object {
        const val TAP_SLOP_DP = 24f
        const val DOUBLE_TAP_MAX_DIST_DP = 36f
        const val VERTICAL_YIELD_SLOP_DP = 28f
        const val HORIZONTAL_DOMINANCE_RATIO = 1.35f
        const val MIN_BRIGHTNESS_FLOAT = 0.01f
        const val MAX_BRIGHTNESS_FLOAT = 1.0f

        /**
         * Computes updated normalized brightness [0.01f..1.0f] given drag delta, bar width, and sensitivity.
         */
        fun computeBrightness(
            startBrightness: Float,
            deltaXPx: Float,
            barWidthPx: Float,
            sensitivity: Float
        ): Float {
            val safeStart = if (startBrightness.isFinite()) {
                startBrightness.coerceIn(MIN_BRIGHTNESS_FLOAT, MAX_BRIGHTNESS_FLOAT)
            } else {
                0.5f
            }
            if (!barWidthPx.isFinite() || barWidthPx <= 1f || !deltaXPx.isFinite()) return safeStart
            val clampedSens = (if (sensitivity.isFinite()) sensitivity else 1.0f).coerceIn(0.5f, 2.0f)
            // Full bar traversal spans ~100% brightness at 1.0x sensitivity
            val deltaFrac = (deltaXPx / barWidthPx) * clampedSens
            return (safeStart + deltaFrac).coerceIn(MIN_BRIGHTNESS_FLOAT, MAX_BRIGHTNESS_FLOAT)
        }

        fun brightnessToPercent(brightness01: Float): Int {
            if (!brightness01.isFinite()) return 50
            val clamped = brightness01.coerceIn(0f, 1f)
            if (clamped <= MIN_BRIGHTNESS_FLOAT + 0.001f) return 0
            return (clamped * 100f).roundToInt().coerceIn(0, 100)
        }

        fun brightnessTo255(brightness01: Float): Int {
            val safe = if (brightness01.isFinite()) brightness01 else 0.5f
            return (safe.coerceIn(MIN_BRIGHTNESS_FLOAT, 1f) * 255f).roundToInt().coerceIn(1, 255)
        }

        /**
         * Returns the milestone percent (0, 50, or 100) if brightness crossed onto it, else null.
         */
        fun detectHapticMilestone(prevPercent: Int, newPercent: Int): Int? {
            if (prevPercent == newPercent) return null
            if (newPercent == 0 && prevPercent > 0) return 0
            if (newPercent == 100 && prevPercent < 100) return 100
            val crossed50 = (prevPercent < 50 && newPercent >= 50) || (prevPercent > 50 && newPercent <= 50)
            if (crossed50) return 50
            return null
        }
    }

    sealed class Event {
        data object None : Event()
        data class ScheduleLongPress(val token: Long, val delayMs: Long) : Event()
        data object CancelLongPress : Event()
        data object DoubleTapSleep : Event()
        data class BrightnessUpdate(
            val brightness01: Float,
            val percent: Int,
            val hapticMilestone: Int?,
            val isStart: Boolean
        ) : Event()
        data class BrightnessCommit(val brightness01: Float, val percent: Int) : Event()
        data class LongPressTriggered(val action: StatusBarLongPressAction) : Event()
    }

    private var pointerActive = false
    private var yieldedToSystem = false
    private var slidingBrightness = false
    private var longPressFired = false
    private var movedBeyondTapSlop = false

    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var slideOriginX = 0f
    private var slideStartBrightness = 0.5f
    private var lastReportedPercent = -1

    private var lastTapUpTimeMs = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    private var activeLongPressToken = 0L
    private var tokenSeq = 0L

    fun isSlidingBrightness(): Boolean = slidingBrightness

    fun onTouchDown(
        xPx: Float,
        yPx: Float,
        eventTimeMs: Long,
        currentBrightness01: Float,
        settings: QuickFlowSettings
    ): Event {
        if (!settings.masterEnabled) {
            resetPointer()
            invalidatePendingTap()
            return Event.None
        }

        val anyEnabled = settings.sbDoubleTapSleepEnabled ||
            settings.sbSlideBrightnessEnabled ||
            settings.sbLongPressAction != StatusBarLongPressAction.NONE

        if (!anyEnabled) {
            resetPointer()
            invalidatePendingTap()
            return Event.None
        }

        pointerActive = true
        yieldedToSystem = false
        slidingBrightness = false
        longPressFired = false
        movedBeyondTapSlop = false
        downX = xPx
        downY = yPx
        downTimeMs = eventTimeMs
        slideOriginX = xPx
        slideStartBrightness = if (currentBrightness01.isFinite()) {
            currentBrightness01.coerceIn(MIN_BRIGHTNESS_FLOAT, MAX_BRIGHTNESS_FLOAT)
        } else {
            0.5f
        }
        lastReportedPercent = brightnessToPercent(slideStartBrightness)

        return if (settings.sbLongPressAction != StatusBarLongPressAction.NONE) {
            val token = ++tokenSeq
            activeLongPressToken = token
            Event.ScheduleLongPress(
                token = token,
                delayMs = QuickFlowSettings.clampSbLongPressMs(settings.sbLongPressMs).toLong()
            )
        } else {
            activeLongPressToken = 0L
            Event.None
        }
    }

    fun onTouchMove(
        xPx: Float,
        yPx: Float,
        barWidthPx: Float,
        density: Float,
        settings: QuickFlowSettings
    ): Event {
        if (!pointerActive || yieldedToSystem || longPressFired || !settings.masterEnabled) {
            return Event.None
        }

        val dx = xPx - downX
        val dy = yPx - downY
        val tapSlopPx = TAP_SLOP_DP * density
        val verticalYieldPx = VERTICAL_YIELD_SLOP_DP * density

        if (!slidingBrightness) {
            // If user pulls down vertically (notification shade / control center), yield immediately!
            if (abs(dy) > verticalYieldPx && abs(dy) >= abs(dx)) {
                yieldedToSystem = true
                movedBeyondTapSlop = true
                invalidatePendingTap()
                val hadLp = activeLongPressToken != 0L
                activeLongPressToken = 0L
                return if (hadLp) Event.CancelLongPress else Event.None
            }

            // Detect clean horizontal brightness slide
            if (settings.sbSlideBrightnessEnabled &&
                abs(dx) > tapSlopPx &&
                abs(dx) > abs(dy) * HORIZONTAL_DOMINANCE_RATIO
            ) {
                slidingBrightness = true
                movedBeyondTapSlop = true
                slideOriginX = xPx
                activeLongPressToken = 0L
                invalidatePendingTap()
                val pct = brightnessToPercent(slideStartBrightness)
                lastReportedPercent = pct
                return Event.BrightnessUpdate(
                    brightness01 = slideStartBrightness,
                    percent = pct,
                    hapticMilestone = null,
                    isStart = true
                )
            }

            // Moved past tap slop without becoming horizontal slide -> cancel long press and tap
            if (hypot(dx.toDouble(), dy.toDouble()) > tapSlopPx) {
                movedBeyondTapSlop = true
                invalidatePendingTap()
                if (activeLongPressToken != 0L) {
                    activeLongPressToken = 0L
                    return Event.CancelLongPress
                }
            }
            return Event.None
        }

        // Actively sliding brightness
        val slideDx = xPx - slideOriginX
        val newBrightness = computeBrightness(
            startBrightness = slideStartBrightness,
            deltaXPx = slideDx,
            barWidthPx = barWidthPx,
            sensitivity = settings.sbSlideSensitivity
        )
        val newPct = brightnessToPercent(newBrightness)
        val milestone = if (settings.sbSlideHapticTicks) {
            detectHapticMilestone(lastReportedPercent, newPct)
        } else {
            null
        }
        lastReportedPercent = newPct
        return Event.BrightnessUpdate(
            brightness01 = newBrightness,
            percent = newPct,
            hapticMilestone = milestone,
            isStart = false
        )
    }

    fun onLongPressTimeout(token: Long, settings: QuickFlowSettings): Event {
        if (!pointerActive || yieldedToSystem || slidingBrightness || longPressFired) {
            return Event.None
        }
        if (token == 0L || token != activeLongPressToken) {
            return Event.None
        }
        if (!settings.masterEnabled || settings.sbLongPressAction == StatusBarLongPressAction.NONE) {
            return Event.None
        }
        longPressFired = true
        activeLongPressToken = 0L
        invalidatePendingTap()
        return Event.LongPressTriggered(settings.sbLongPressAction)
    }

    fun onTouchUp(
        xPx: Float,
        yPx: Float,
        eventTimeMs: Long,
        barWidthPx: Float,
        density: Float,
        settings: QuickFlowSettings
    ): Event {
        if (!pointerActive) return Event.None

        val wasSliding = slidingBrightness
        val wasYielded = yieldedToSystem
        val wasLongPress = longPressFired
        val hadMovedBeyondSlop = movedBeyondTapSlop
        val startX = downX
        val startY = downY
        val pressDuration = eventTimeMs - downTimeMs
        val hadLpToken = activeLongPressToken != 0L

        val finalSlideDx = xPx - slideOriginX
        val finalStartBri = slideStartBrightness

        resetPointer()

        if (wasSliding) {
            val finalBri = computeBrightness(
                startBrightness = finalStartBri,
                deltaXPx = finalSlideDx,
                barWidthPx = barWidthPx,
                sensitivity = settings.sbSlideSensitivity
            )
            return Event.BrightnessCommit(
                brightness01 = finalBri,
                percent = brightnessToPercent(finalBri)
            )
        }

        if (wasYielded || wasLongPress || !settings.masterEnabled) {
            return if (hadLpToken) Event.CancelLongPress else Event.None
        }

        val tapSlopPx = TAP_SLOP_DP * density
        val distFromDown = hypot((xPx - startX).toDouble(), (yPx - startY).toDouble()).toFloat()
        val isCleanTap = !hadMovedBeyondSlop &&
            distFromDown <= tapSlopPx &&
            pressDuration in 0..QuickFlowSettings.clampSbLongPressMs(settings.sbLongPressMs).toLong()

        if (isCleanTap && settings.sbDoubleTapSleepEnabled) {
            val windowMs = QuickFlowSettings.clampDoubleTapWindowMs(settings.sbDoubleTapWindowMs).toLong()
            val dt = eventTimeMs - lastTapUpTimeMs
            val tapDist = hypot((xPx - lastTapX).toDouble(), (yPx - lastTapY).toDouble()).toFloat()
            if (lastTapUpTimeMs > 0L && dt in 1..windowMs && tapDist <= DOUBLE_TAP_MAX_DIST_DP * density) {
                invalidatePendingTap()
                return Event.DoubleTapSleep
            } else {
                lastTapUpTimeMs = eventTimeMs
                lastTapX = xPx
                lastTapY = yPx
            }
        } else {
            invalidatePendingTap()
        }

        return if (hadLpToken) Event.CancelLongPress else Event.None
    }

    fun onTouchCancel(): Event {
        val hadLp = activeLongPressToken != 0L
        resetPointer()
        invalidatePendingTap()
        return if (hadLp) Event.CancelLongPress else Event.None
    }

    private fun resetPointer() {
        pointerActive = false
        yieldedToSystem = false
        slidingBrightness = false
        longPressFired = false
        movedBeyondTapSlop = false
        activeLongPressToken = 0L
    }

    private fun invalidatePendingTap() {
        lastTapUpTimeMs = 0L
    }
}
