package io.github.floatdock.render

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.View
import io.github.floatdock.model.FloatDockConfig
import io.github.floatdock.model.PieWheelMath
import io.github.floatdock.model.WheelEdge
import kotlin.math.abs

/**
 * Slim edge trigger handle view injected along the Left and/or Right display edge.
 *
 * Receives the full touch gesture stream (ACTION_DOWN -> ACTION_MOVE -> ACTION_UP/CANCEL)
 * and forwards screen-space coordinates to the transient non-touchable [PieWheelView] overlay,
 * guaranteeing zero lingering touch interception.
 */
@SuppressLint("ViewConstructor")
class EdgeHandleView(
    context: Context,
    val edge: WheelEdge,
    private val gestureCallback: GestureCallback
) : View(context) {

    interface GestureCallback {
        fun onWheelGestureStart(edge: WheelEdge, downRawX: Float, downRawY: Float, curRawX: Float, curRawY: Float)
        fun onWheelGestureMove(edge: WheelEdge, curRawX: Float, curRawY: Float)
        fun onWheelGestureEnd(edge: WheelEdge, commit: Boolean)
    }

    private val density = resources.displayMetrics.density
    private val inwardTriggerSlopPx = dp(10f)
    private val maxVerticalCancelSlopPx = dp(64f)
    private val holdTriggerDelayMs = 175L

    private var config: FloatDockConfig = FloatDockConfig()
    private var pressed: Boolean = false
    private var wheelTriggered: Boolean = false
    private var downRawX: Float = 0f
    private var downRawY: Float = 0f
    private var lastRawX: Float = 0f
    private var lastRawY: Float = 0f

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pillRect = RectF()
    private val exclusionRect = Rect()

    private val holdTriggerRunnable = Runnable {
        if (pressed && !wheelTriggered) {
            wheelTriggered = true
            gestureCallback.onWheelGestureStart(edge, downRawX, downRawY, lastRawX, lastRawY)
            invalidate()
        }
    }

    init {
        isClickable = true
        isFocusable = false
    }

    fun updateConfig(newConfig: FloatDockConfig) {
        config = newConfig.clamped()
        invalidate()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val w = right - left
            val h = bottom - top
            if (w > 0 && h > 0) {
                // Exclude the centered trigger strip (up to Android's 200dp per-edge cap)
                // so ColorOS/Android edge back-gesture does not steal our radial wheel drag.
                val maxExclH = dp(196f).toInt().coerceAtMost(h)
                val topInset = (h - maxExclH) / 2
                exclusionRect.set(0, topInset, w, topInset + maxExclH)
                systemGestureExclusionRects = listOf(exclusionRect)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!config.enabled) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = downRawX
                lastRawY = downRawY
                pressed = true
                wheelTriggered = false
                removeCallbacks(holdTriggerRunnable)
                postDelayed(holdTriggerRunnable, holdTriggerDelayMs)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pressed) return false
                lastRawX = event.rawX
                lastRawY = event.rawY

                if (!wheelTriggered) {
                    val inward = PieWheelMath.inwardDragPx(edge, downRawX, lastRawX)
                    val vert = abs(lastRawY - downRawY)
                    if (inward >= inwardTriggerSlopPx) {
                        removeCallbacks(holdTriggerRunnable)
                        wheelTriggered = true
                        gestureCallback.onWheelGestureStart(edge, downRawX, downRawY, lastRawX, lastRawY)
                        invalidate()
                    } else if (vert > maxVerticalCancelSlopPx && inward < dp(4f)) {
                        // Pure vertical edge scrub without inward intent — ignore quietly
                        removeCallbacks(holdTriggerRunnable)
                    }
                } else {
                    gestureCallback.onWheelGestureMove(edge, lastRawX, lastRawY)
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(holdTriggerRunnable)
                val wasTriggered = wheelTriggered
                pressed = false
                wheelTriggered = false
                if (wasTriggered) {
                    gestureCallback.onWheelGestureMove(edge, event.rawX, event.rawY)
                    gestureCallback.onWheelGestureEnd(edge, commit = true)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(holdTriggerRunnable)
                val wasTriggered = wheelTriggered
                pressed = false
                wheelTriggered = false
                if (wasTriggered) {
                    gestureCallback.onWheelGestureEnd(edge, commit = false)
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val alphaPct = config.handleAlphaPercent
        if (alphaPct <= 0 && !pressed) return

        val uiNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isDark = config.glassStyle.resolveDark(uiNight)

        val baseAlpha = (alphaPct / 100f).coerceIn(0f, 1f)
        val effectiveAlpha = if (pressed) {
            (baseAlpha + 0.45f).coerceIn(0.45f, 0.95f)
        } else {
            baseAlpha * 0.72f
        }
        if (effectiveAlpha <= 0.01f) return

        val pillW = if (pressed) dp(4.5f) else dp(3.2f)
        val pillH = (height * 0.56f).coerceIn(dp(44f), height.toFloat() - dp(12f))
        val top = (height - pillH) * 0.5f
        val edgeInset = dp(1.5f)
        val left = if (edge == WheelEdge.RIGHT) {
            width - edgeInset - pillW
        } else {
            edgeInset
        }

        pillRect.set(left, top, left + pillW, top + pillH)
        val radius = pillW * 0.5f

        val fillColor = when {
            pressed -> 0xFF38BDF8.toInt()
            isDark -> Color.WHITE
            else -> 0xFF1E293B.toInt()
        }
        pillPaint.color = withAlpha(fillColor, effectiveAlpha)
        canvas.drawRoundRect(pillRect, radius, radius, pillPaint)

        pillBorderPaint.strokeWidth = dp(0.75f)
        pillBorderPaint.color = withAlpha(
            if (isDark) Color.BLACK else Color.WHITE,
            effectiveAlpha * 0.35f
        )
        canvas.drawRoundRect(pillRect, radius, radius, pillBorderPaint)
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val a = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun dp(value: Float): Float = value * density
}
