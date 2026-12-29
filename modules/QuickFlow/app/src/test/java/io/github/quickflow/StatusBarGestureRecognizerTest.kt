package io.github.quickflow

import io.github.quickflow.model.QuickFlowSettings
import io.github.quickflow.model.StatusBarGestureRecognizer
import io.github.quickflow.model.StatusBarGestureRecognizer.Event
import io.github.quickflow.model.StatusBarLongPressAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusBarGestureRecognizerTest {

    private val density = 3f // 24dp = 72px
    private val barWidth = 1080f

    @Test
    fun cleanDoubleTapWithinWindow_triggersDoubleTapSleep() {
        val rec = StatusBarGestureRecognizer()
        val settings = QuickFlowSettings(sbDoubleTapSleepEnabled = true, sbDoubleTapWindowMs = 320)

        // Tap 1
        rec.onTouchDown(400f, 30f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        val up1 = rec.onTouchUp(405f, 32f, eventTimeMs = 1060L, barWidthPx = barWidth, density = density, settings = settings)
        assertFalse(up1 is Event.DoubleTapSleep)

        // Tap 2 within 320ms
        rec.onTouchDown(410f, 28f, eventTimeMs = 1220L, currentBrightness01 = 0.5f, settings = settings)
        val up2 = rec.onTouchUp(412f, 30f, eventTimeMs = 1280L, barWidthPx = barWidth, density = density, settings = settings)
        assertEquals(Event.DoubleTapSleep, up2)
    }

    @Test
    fun doubleTapOutsideWindow_doesNotTriggerSleep() {
        val rec = StatusBarGestureRecognizer()
        val settings = QuickFlowSettings(sbDoubleTapSleepEnabled = true, sbDoubleTapWindowMs = 250)

        rec.onTouchDown(400f, 30f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        rec.onTouchUp(400f, 30f, eventTimeMs = 1050L, barWidthPx = barWidth, density = density, settings = settings)

        // 400ms later > 250ms window
        rec.onTouchDown(400f, 30f, eventTimeMs = 1450L, currentBrightness01 = 0.5f, settings = settings)
        val up2 = rec.onTouchUp(400f, 30f, eventTimeMs = 1500L, barWidthPx = barWidth, density = density, settings = settings)
        assertFalse(up2 is Event.DoubleTapSleep)
    }

    @Test
    fun horizontalDrag_entersBrightnessSlideAndRejectsDoubleTap() {
        val rec = StatusBarGestureRecognizer()
        val settings = QuickFlowSettings(
            sbDoubleTapSleepEnabled = true,
            sbSlideBrightnessEnabled = true,
            sbSlideSensitivityPct = 100
        )

        // First tap
        rec.onTouchDown(300f, 25f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        rec.onTouchUp(300f, 25f, eventTimeMs = 1040L, barWidthPx = barWidth, density = density, settings = settings)

        // Second touch turns into a horizontal drag (> 72px)
        rec.onTouchDown(300f, 25f, eventTimeMs = 1150L, currentBrightness01 = 0.5f, settings = settings)
        val startSlide = rec.onTouchMove(400f, 28f, barWidthPx = barWidth, density = density, settings = settings)
        assertTrue(startSlide is Event.BrightnessUpdate)
        assertTrue((startSlide as Event.BrightnessUpdate).isStart)
        assertTrue(rec.isSlidingBrightness())

        // Slide further right by 270px (25% of 1080px at 1.0x sensitivity -> 0.5 + 0.25 = 0.75)
        val moveSlide = rec.onTouchMove(670f, 28f, barWidthPx = barWidth, density = density, settings = settings)
        assertTrue(moveSlide is Event.BrightnessUpdate)
        assertEquals(75, (moveSlide as Event.BrightnessUpdate).percent)

        // Releasing commits brightness and NEVER triggers double-tap sleep
        val commit = rec.onTouchUp(670f, 28f, eventTimeMs = 1300L, barWidthPx = barWidth, density = density, settings = settings)
        assertTrue(commit is Event.BrightnessCommit)
        assertEquals(75, (commit as Event.BrightnessCommit).percent)
    }

    @Test
    fun verticalPullDown_yieldsToSystemNotificationShade() {
        val rec = StatusBarGestureRecognizer()
        val settings = QuickFlowSettings(sbSlideBrightnessEnabled = true)

        rec.onTouchDown(500f, 20f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        // Pull down vertically by 120px (> 28dp = 84px)
        rec.onTouchMove(510f, 140f, barWidthPx = barWidth, density = density, settings = settings)
        assertFalse(rec.isSlidingBrightness())

        // Subsequent horizontal motion must stay yielded
        val after = rec.onTouchMove(800f, 150f, barWidthPx = barWidth, density = density, settings = settings)
        assertEquals(Event.None, after)
        assertFalse(rec.isSlidingBrightness())
    }

    @Test
    fun brightnessMathAndClamping_respectsSensitivityAndBounds() {
        // 1.0x sensitivity, +540px on 1080px bar -> +0.5
        assertEquals(0.8f, StatusBarGestureRecognizer.computeBrightness(0.3f, 540f, 1080f, 1.0f), 0.001f)
        // 2.0x sensitivity, +540px -> clamped at 1.0
        assertEquals(1.0f, StatusBarGestureRecognizer.computeBrightness(0.3f, 540f, 1080f, 2.0f), 0.001f)
        // Large negative delta -> clamped at MIN_BRIGHTNESS_FLOAT (0.01f)
        assertEquals(0.01f, StatusBarGestureRecognizer.computeBrightness(0.3f, -900f, 1080f, 1.5f), 0.001f)
        // 0.5x sensitivity
        assertEquals(0.55f, StatusBarGestureRecognizer.computeBrightness(0.3f, 540f, 1080f, 0.5f), 0.001f)
    }

    @Test
    fun hapticMilestones_detectedAt0And50And100Only() {
        assertEquals(50, StatusBarGestureRecognizer.detectHapticMilestone(48, 50))
        assertEquals(50, StatusBarGestureRecognizer.detectHapticMilestone(52, 49))
        assertEquals(100, StatusBarGestureRecognizer.detectHapticMilestone(98, 100))
        assertEquals(0, StatusBarGestureRecognizer.detectHapticMilestone(3, 0))
        assertNull(StatusBarGestureRecognizer.detectHapticMilestone(20, 25))
        assertNull(StatusBarGestureRecognizer.detectHapticMilestone(100, 100))
    }

    @Test
    fun stationaryLongPress_triggersCustomShortcut() {
        val rec = StatusBarGestureRecognizer()
        val settings = QuickFlowSettings(
            sbLongPressAction = StatusBarLongPressAction.TOGGLE_RINGER,
            sbLongPressMs = 550
        )

        val down = rec.onTouchDown(500f, 20f, eventTimeMs = 1000L, currentBrightness01 = 0.5f, settings = settings)
        assertTrue(down is Event.ScheduleLongPress)
        assertEquals(550L, (down as Event.ScheduleLongPress).delayMs)

        val fired = rec.onLongPressTimeout(down.token, settings)
        assertEquals(Event.LongPressTriggered(StatusBarLongPressAction.TOGGLE_RINGER), fired)
    }
}
