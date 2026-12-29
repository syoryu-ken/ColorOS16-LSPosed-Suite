package io.github.floatdock.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.FrameLayout
import io.github.floatdock.model.DockAction
import io.github.floatdock.model.FloatDockConfig
import io.github.floatdock.model.PieWheelMath
import io.github.floatdock.model.TriggerSide
import io.github.floatdock.model.WheelEdge
import io.github.floatdock.render.PieWheelView
import kotlin.math.min

/**
 * Interactive radial pie-wheel sandbox container wrapping the real [PieWheelView].
 *
 * Displays live scaled edge trigger strips reflecting the user's current [FloatDockConfig]
 * (edge side, handle height, vertical position, alpha, glass style, wheel radius, and 6 slots)
 * and lets the user press & drag inward directly inside the settings card to experience
 * authentic polar-angle sector selection, dead-zone cancel, and haptic feedback.
 */
class PieWheelSandboxLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface SandboxCallback {
        fun onSandboxSectorChanged(sectorIndex: Int, action: DockAction?)
        fun onSandboxActionCommitted(action: DockAction)
        fun onSandboxGestureCancelled()
    }

    private val density = resources.displayMetrics.density
    private var config: FloatDockConfig = FloatDockConfig()
    private var pieWheel: PieWheelView? = null
    private var activeEdge: WheelEdge? = null
    private var isDragging: Boolean = false

    var callback: SandboxCallback? = null

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val stripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val stripGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12f * resources.displayMetrics.scaledDensity
    }
    private val stripRect = RectF()

    init {
        setWillNotDraw(false)
        isClickable = true
    }

    fun attachPieWheel(wheelView: PieWheelView) {
        pieWheel = wheelView
        wheelView.updateConfig(config)
        wheelView.listener = object : PieWheelView.Listener {
            override fun onSectorChanged(sectorIndex: Int, action: DockAction?) {
                callback?.onSandboxSectorChanged(sectorIndex, action)
            }

            override fun onActionCommitted(action: DockAction) {
                callback?.onSandboxActionCommitted(action)
            }

            override fun onWheelDismissed() {
                invalidate()
            }
        }
    }

    fun updateConfig(newConfig: FloatDockConfig) {
        config = newConfig.clamped()
        pieWheel?.updateConfig(config)
        invalidate()
    }

    private fun resolveWheelEdge(touchX: Float): WheelEdge {
        return when (config.triggerSide) {
            TriggerSide.LEFT -> WheelEdge.LEFT
            TriggerSide.RIGHT -> WheelEdge.RIGHT
            TriggerSide.BOTH -> if (touchX <= width * 0.5f) WheelEdge.LEFT else WheelEdge.RIGHT
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val wheel = pieWheel ?: return super.onTouchEvent(event)
        if (width <= 0 || height <= 0) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val edge = resolveWheelEdge(event.x)
                activeEdge = edge
                isDragging = true
                val anchorX = if (edge == WheelEdge.LEFT) 0f else width.toFloat()
                wheel.beginGesture(
                    wheelEdge = edge,
                    rawAnchorX = anchorX,
                    rawAnchorY = event.y,
                    initialTouchX = event.x,
                    initialTouchY = event.y
                )
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                wheel.updateTouch(event.x, event.y, allowHaptic = true)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!isDragging) return false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                wheel.updateTouch(event.x, event.y, allowHaptic = false)
                val committed = wheel.endGesture(commit = true)
                if (committed == null) {
                    callback?.onSandboxGestureCancelled()
                }
                activeEdge = null
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                if (!isDragging) return false
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                wheel.endGesture(commit = false)
                callback?.onSandboxGestureCancelled()
                activeEdge = null
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val uiNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val isDark = config.glassStyle.resolveDark(uiNight)

        // Subtle architectural dot matrix background so frosted translucency shines
        val step = dp(20f)
        gridPaint.color = if (isDark) {
            withAlpha(0xFF94A3B8.toInt(), 0.14f)
        } else {
            withAlpha(0xFF334155.toInt(), 0.11f)
        }
        var y = step
        while (y < h - dp(8f)) {
            var x = step
            while (x < w - dp(8f)) {
                canvas.drawCircle(x, y, dp(1.1f), gridPaint)
                x += step
            }
            y += step
        }

        // Draw preview edge trigger pill(s) matching current config
        if (config.triggerSide.includesLeft()) {
            drawPreviewEdgePill(canvas, WheelEdge.LEFT, isDark)
        }
        if (config.triggerSide.includesRight()) {
            drawPreviewEdgePill(canvas, WheelEdge.RIGHT, isDark)
        }

        // Idle guidance prompt in the center when wheel is collapsed
        if (pieWheel?.isWheelActive() != true) {
            val sideHint = when (config.triggerSide) {
                TriggerSide.LEFT -> "← 从左侧边缘按住向右滑动体验轮盘"
                TriggerSide.RIGHT -> "从右侧边缘按住向左滑动体验轮盘 →"
                TriggerSide.BOTH -> "← 从左 / 右任意边缘向内滑动体验轮盘 →"
            }
            hintPaint.color = if (isDark) {
                withAlpha(0xFFCBD5E1.toInt(), 0.72f)
            } else {
                withAlpha(0xFF475569.toInt(), 0.78f)
            }
            canvas.drawText(sideHint, w * 0.5f, h * 0.5f - dp(4f), hintPaint)

            hintPaint.color = if (isDark) {
                withAlpha(0xFF94A3B8.toInt(), 0.55f)
            } else {
                withAlpha(0xFF64748B.toInt(), 0.65f)
            }
            canvas.drawText("滑入中心圆环松手即可取消", w * 0.5f, h * 0.5f + dp(18f), hintPaint)
        }
    }

    private fun drawPreviewEdgePill(canvas: Canvas, edge: WheelEdge, isDark: Boolean) {
        val isActiveEdge = isDragging && activeEdge == edge
        val scaledHeight = min(height * 0.62f, dp(config.handleHeightDp * 0.58f)).coerceAtLeast(dp(48f))
        val topY = PieWheelMath.computeHandleTopY(
            screenHeightPx = height,
            handleHeightPx = scaledHeight.toInt(),
            verticalPosPercent = config.verticalPosPercent
        ).toFloat()

        // Visual touch zone band proportional to handleWidthDp
        val touchBandW = dp(config.handleWidthDp.toFloat()).coerceIn(dp(10f), dp(26f))
        val bandLeft = if (edge == WheelEdge.LEFT) 0f else width - touchBandW
        stripPaint.color = if (isActiveEdge) {
            withAlpha(0xFF38BDF8.toInt(), 0.22f)
        } else {
            withAlpha(0xFF38BDF8.toInt(), if (isDark) 0.11f else 0.09f)
        }
        stripRect.set(bandLeft, topY, bandLeft + touchBandW, topY + scaledHeight)
        canvas.drawRoundRect(stripRect, dp(6f), dp(6f), stripPaint)

        // Inner visible edge pill
        val alphaPct = config.handleAlphaPercent
        val baseAlpha = (alphaPct / 100f).coerceIn(0f, 1f)
        val effAlpha = if (isActiveEdge) {
            0.95f
        } else {
            (baseAlpha * 0.85f).coerceAtLeast(0.18f)
        }
        val pillW = if (isActiveEdge) dp(5f) else dp(3.6f)
        val pillH = scaledHeight * 0.68f
        val pillTop = topY + (scaledHeight - pillH) * 0.5f
        val inset = dp(2f)
        val pillLeft = if (edge == WheelEdge.LEFT) inset else width - inset - pillW
        stripRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)

        val fillColor = when {
            isActiveEdge -> 0xFF38BDF8.toInt()
            alphaPct == 0 -> 0xFF94A3B8.toInt()
            isDark -> Color.WHITE
            else -> 0xFF1E293B.toInt()
        }
        stripPaint.color = withAlpha(fillColor, effAlpha)
        canvas.drawRoundRect(stripRect, pillW * 0.5f, pillW * 0.5f, stripPaint)

        stripGlowPaint.color = withAlpha(0xFF38BDF8.toInt(), if (isActiveEdge) 0.7f else 0.28f)
        canvas.drawRoundRect(stripRect, pillW * 0.5f, pillW * 0.5f, stripGlowPaint)
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val a = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun dp(value: Float): Float = value * density
}
