package io.github.liquidnav.render

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import io.github.liquidnav.model.LiquidNavConfig

/**
 * Interactive preview View wrapping [LiquidPillDrawable].
 * Used inside the Module Manager UI so users see the exact renderer running in SystemUI,
 * with tap/drag touch-glow preview, dark/light backdrop simulation, and simulated music rhythm.
 */
class LiquidNavView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    val pillDrawable = LiquidPillDrawable(resources.displayMetrics.density).apply {
        showStealthPreviewGuide = true
    }

    private var frameScheduled = false
    private var darkIntensityAnimator: ValueAnimator? = null
    private var lastTouchTriggerMs = 0L

    private val frameRunnable = object : Runnable {
        override fun run() {
            frameScheduled = false
            if (!isAttachedToWindow || visibility != VISIBLE) return
            val keepGoing = pillDrawable.stepAnimation()
            invalidate()
            if (keepGoing) {
                scheduleNextFrame()
            }
        }
    }

    init {
        isClickable = true
        isFocusable = true
    }

    fun setConfig(config: LiquidNavConfig) {
        pillDrawable.config = config
        invalidate()
        ensureAnimationLoop()
    }

    fun setDarkIntensity(intensity: Float) {
        darkIntensityAnimator?.cancel()
        pillDrawable.darkIntensity = intensity
        invalidate()
    }

    fun animateDarkIntensity(targetIntensity: Float) {
        darkIntensityAnimator?.cancel()
        val start = pillDrawable.darkIntensity
        val end = targetIntensity.coerceIn(0f, 1f)
        if (kotlin.math.abs(start - end) < 0.005f) {
            pillDrawable.darkIntensity = end
            invalidate()
            return
        }
        darkIntensityAnimator = ValueAnimator.ofFloat(start, end).apply {
            duration = 280L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                pillDrawable.darkIntensity = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun setSimulatedMusicActive(active: Boolean) {
        pillDrawable.isMusicActive = active
        invalidate()
        ensureAnimationLoop()
    }

    fun triggerTouchGlow(normalizedX: Float = 0.5f) {
        pillDrawable.triggerTouchGlow(normalizedX)
        invalidate()
        ensureAnimationLoop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        pillDrawable.setDensity(resources.displayMetrics.density)
        pillDrawable.setBounds(0, 0, w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!pillDrawable.config.enabled) return
        pillDrawable.draw(canvas)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val normX = if (width > 0) (event.x / width.toFloat()).coerceIn(0.05f, 0.95f) else 0.5f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                triggerTouchGlow(normX)
                lastTouchTriggerMs = event.eventTime
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.eventTime - lastTouchTriggerMs >= 160L) {
                    triggerTouchGlow(normX)
                    lastTouchTriggerMs = event.eventTime
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pillDrawable.resetAnimationClock()
        ensureAnimationLoop()
    }

    override fun onDetachedFromWindow() {
        stopAnimationLoop()
        darkIntensityAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            pillDrawable.resetAnimationClock()
            ensureAnimationLoop()
        } else {
            stopAnimationLoop()
        }
    }

    private fun ensureAnimationLoop() {
        if (!isAttachedToWindow || visibility != VISIBLE) return
        if (pillDrawable.needsContinuousAnimation(screenInteractive = true)) {
            scheduleNextFrame()
        }
    }

    private fun scheduleNextFrame() {
        if (frameScheduled) return
        frameScheduled = true
        postOnAnimation(frameRunnable)
    }

    private fun stopAnimationLoop() {
        removeCallbacks(frameRunnable)
        frameScheduled = false
    }
}
