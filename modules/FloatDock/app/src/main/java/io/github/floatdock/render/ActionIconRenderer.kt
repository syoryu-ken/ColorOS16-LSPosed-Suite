package io.github.floatdock.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import io.github.floatdock.model.DockAction
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure Canvas geometric vector icon renderer for all [DockAction] items and the cancel hub.
 * Uses zero Android R.* resources so it renders identically inside both SystemUI and the App UI.
 */
object ActionIconRenderer {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val tempRect = RectF()
    private val tempPath = Path()

    fun drawActionIcon(
        canvas: Canvas,
        action: DockAction,
        cx: Float,
        cy: Float,
        sizePx: Float,
        color: Int
    ) {
        val r = sizePx * 0.5f
        val strokeW = (sizePx * 0.105f).coerceAtLeast(1.8f)
        strokePaint.color = color
        strokePaint.strokeWidth = strokeW
        fillPaint.color = color

        when (action) {
            DockAction.SCREEN_OFF -> drawPowerIcon(canvas, cx, cy, r)
            DockAction.TORCH -> drawTorchIcon(canvas, cx, cy, r)
            DockAction.NOTIFICATIONS -> drawNotificationsIcon(canvas, cx, cy, r)
            DockAction.SCREENSHOT -> drawScreenshotIcon(canvas, cx, cy, r)
            DockAction.RINGER_TOGGLE -> drawRingerIcon(canvas, cx, cy, r)
            DockAction.DARK_MODE -> drawDarkModeIcon(canvas, cx, cy, r)
            DockAction.LAST_APP -> drawLastAppIcon(canvas, cx, cy, r)
            DockAction.VOLUME_PANEL -> drawVolumeIcon(canvas, cx, cy, r)
        }
    }

    fun drawCancelIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        sizePx: Float,
        color: Int
    ) {
        val half = sizePx * 0.34f
        strokePaint.color = color
        strokePaint.strokeWidth = (sizePx * 0.12f).coerceAtLeast(2f)
        canvas.drawLine(cx - half, cy - half, cx + half, cy + half, strokePaint)
        canvas.drawLine(cx + half, cy - half, cx - half, cy + half, strokePaint)
    }

    private fun drawPowerIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val arcR = r * 0.78f
        tempRect.set(cx - arcR, cy - arcR + r * 0.08f, cx + arcR, cy + arcR + r * 0.08f)
        canvas.drawArc(tempRect, -55f, 290f, false, strokePaint)
        canvas.drawLine(cx, cy - r * 0.88f, cx, cy - r * 0.06f, strokePaint)
    }

    private fun drawTorchIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Flashlight head + handle + 3 light rays
        tempPath.reset()
        tempPath.moveTo(cx - r * 0.42f, cy - r * 0.30f)
        tempPath.lineTo(cx + r * 0.42f, cy - r * 0.30f)
        tempPath.lineTo(cx + r * 0.24f, cy + r * 0.02f)
        tempPath.lineTo(cx + r * 0.24f, cy + r * 0.82f)
        tempPath.lineTo(cx - r * 0.24f, cy + r * 0.82f)
        tempPath.lineTo(cx - r * 0.24f, cy + r * 0.02f)
        tempPath.close()
        canvas.drawPath(tempPath, strokePaint)

        // Switch dot on handle
        canvas.drawCircle(cx, cy + r * 0.34f, r * 0.09f, fillPaint)

        // Top light rays
        canvas.drawLine(cx, cy - r * 0.58f, cx, cy - r * 0.90f, strokePaint)
        canvas.drawLine(cx - r * 0.38f, cy - r * 0.54f, cx - r * 0.56f, cy - r * 0.82f, strokePaint)
        canvas.drawLine(cx + r * 0.38f, cy - r * 0.54f, cx + r * 0.56f, cy - r * 0.82f, strokePaint)
    }

    private fun drawNotificationsIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Top shade bar + two notification cards + downward chevron
        canvas.drawLine(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy - r * 0.72f, strokePaint)
        tempRect.set(cx - r * 0.68f, cy - r * 0.36f, cx + r * 0.68f, cy + r * 0.14f)
        canvas.drawRoundRect(tempRect, r * 0.18f, r * 0.18f, strokePaint)

        // Downward pull chevron
        tempPath.reset()
        tempPath.moveTo(cx - r * 0.36f, cy + r * 0.46f)
        tempPath.lineTo(cx, cy + r * 0.82f)
        tempPath.lineTo(cx + r * 0.36f, cy + r * 0.46f)
        canvas.drawPath(tempPath, strokePaint)
    }

    private fun drawScreenshotIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Four crisp viewfinder corners + center shutter ring
        val d = r * 0.78f
        val arm = r * 0.36f

        // Top-left
        canvas.drawLine(cx - d, cy - d + arm, cx - d, cy - d, strokePaint)
        canvas.drawLine(cx - d, cy - d, cx - d + arm, cy - d, strokePaint)
        // Top-right
        canvas.drawLine(cx + d - arm, cy - d, cx + d, cy - d, strokePaint)
        canvas.drawLine(cx + d, cy - d, cx + d, cy - d + arm, strokePaint)
        // Bottom-left
        canvas.drawLine(cx - d, cy + d - arm, cx - d, cy + d, strokePaint)
        canvas.drawLine(cx - d, cy + d, cx - d + arm, cy + d, strokePaint)
        // Bottom-right
        canvas.drawLine(cx + d - arm, cy + d, cx + d, cy + d, strokePaint)
        canvas.drawLine(cx + d, cy + d, cx + d, cy + d - arm, strokePaint)

        canvas.drawCircle(cx, cy, r * 0.28f, strokePaint)
    }

    private fun drawRingerIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Bell silhouette + clapper + crisp diagonal toggle slash
        tempPath.reset()
        tempPath.moveTo(cx - r * 0.62f, cy + r * 0.46f)
        tempPath.lineTo(cx + r * 0.62f, cy + r * 0.46f)
        tempPath.lineTo(cx + r * 0.46f, cy + r * 0.18f)
        tempPath.lineTo(cx + r * 0.46f, cy - r * 0.14f)
        tempRect.set(cx - r * 0.46f, cy - r * 0.62f, cx + r * 0.46f, cy + r * 0.30f)
        tempPath.arcTo(tempRect, 0f, -180f, false)
        tempPath.lineTo(cx - r * 0.46f, cy + r * 0.18f)
        tempPath.close()
        canvas.drawPath(tempPath, strokePaint)

        // Clapper arc at bottom
        tempRect.set(cx - r * 0.18f, cy + r * 0.48f, cx + r * 0.18f, cy + r * 0.80f)
        canvas.drawArc(tempRect, 0f, 180f, false, strokePaint)

        // Diagonal slash
        canvas.drawLine(cx - r * 0.72f, cy - r * 0.66f, cx + r * 0.72f, cy + r * 0.66f, strokePaint)
    }

    private fun drawDarkModeIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val circleR = r * 0.76f
        canvas.drawCircle(cx, cy, circleR, strokePaint)
        // Filled right semicircle for high-contrast day/night symbol
        tempRect.set(cx - circleR, cy - circleR, cx + circleR, cy + circleR)
        canvas.drawArc(tempRect, -90f, 180f, true, fillPaint)
    }

    private fun drawLastAppIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Back-curved quick-switch arrow around app cards
        tempRect.set(cx - r * 0.64f, cy - r * 0.64f, cx + r * 0.64f, cy + r * 0.64f)
        canvas.drawArc(tempRect, -145f, 250f, false, strokePaint)

        // Arrowhead at top-left end of arc (-145 deg)
        val rad = Math.toRadians(-145.0)
        val tipX = cx + (cos(rad) * r * 0.64f).toFloat()
        val tipY = cy + (sin(rad) * r * 0.64f).toFloat()
        tempPath.reset()
        tempPath.moveTo(tipX - r * 0.08f, tipY - r * 0.36f)
        tempPath.lineTo(tipX - r * 0.04f, tipY + r * 0.06f)
        tempPath.lineTo(tipX + r * 0.36f, tipY + r * 0.04f)
        canvas.drawPath(tempPath, strokePaint)
    }

    private fun drawVolumeIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Speaker cone on left + two crisp sound wave arcs on right
        tempPath.reset()
        tempPath.moveTo(cx - r * 0.76f, cy - r * 0.24f)
        tempPath.lineTo(cx - r * 0.40f, cy - r * 0.24f)
        tempPath.lineTo(cx - r * 0.02f, cy - r * 0.62f)
        tempPath.lineTo(cx - r * 0.02f, cy + r * 0.62f)
        tempPath.lineTo(cx - r * 0.40f, cy + r * 0.24f)
        tempPath.lineTo(cx - r * 0.76f, cy + r * 0.24f)
        tempPath.close()
        canvas.drawPath(tempPath, strokePaint)

        // Inner wave
        val w1 = r * 0.38f
        tempRect.set(cx - r * 0.06f - w1, cy - w1, cx - r * 0.06f + w1, cy + w1)
        canvas.drawArc(tempRect, -45f, 90f, false, strokePaint)

        // Outer wave
        val w2 = r * 0.70f
        tempRect.set(cx - r * 0.06f - w2, cy - w2, cx - r * 0.06f + w2, cy + w2)
        canvas.drawArc(tempRect, -48f, 96f, false, strokePaint)
    }
}
