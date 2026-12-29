package io.github.volumepro.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import io.github.volumepro.R
import io.github.volumepro.model.VolumeMath
import kotlin.math.max

/**
 * Custom discrete bar visualizer rendering 15 / 30 / 45 / 60 fine media volume steps
 * with a gentle acoustic height ramp and crisp rounded bars.
 */
class FineStepVisualizerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var maxSteps: Int = VolumeMath.DEFAULT_MEDIA_STEPS
    private var currentStep: Int = 14

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.bar_active)
    }

    private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.bar_inactive)
    }

    private val barRect = RectF()

    fun setProgress(step: Int, totalSteps: Int) {
        val safeTotal = totalSteps.coerceAtLeast(1)
        val safeStep = step.coerceIn(0, safeTotal)
        if (maxSteps == safeTotal && currentStep == safeStep) return
        maxSteps = safeTotal
        currentStep = safeStep
        contentDescription = "$safeStep / $safeTotal"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = (width - paddingLeft - paddingRight).toFloat()
        val h = (height - paddingTop - paddingBottom).toFloat()
        if (w <= 0f || h <= 0f || maxSteps <= 0) return

        val count = maxSteps
        val gapRatio = when {
            count >= 60 -> 0.34f
            count >= 45 -> 0.36f
            count >= 30 -> 0.38f
            else -> 0.40f
        }
        val slotWidth = w / count.toFloat()
        val gap = slotWidth * gapRatio
        val barWidth = max(1.5f, slotWidth - gap)
        val radius = barWidth / 2f
        val startX = paddingLeft + gap / 2f
        val bottomY = height - paddingBottom.toFloat()

        for (i in 0 until count) {
            val fraction = if (count <= 1) 1f else i.toFloat() / (count - 1).toFloat()
            val heightRatio = 0.36f + 0.64f * fraction
            val isActive = i < currentStep
            val isLeadEdge = isActive && (i == currentStep - 1)

            val barHeight = (h * heightRatio * if (isLeadEdge) 1.0f else 0.94f).coerceAtMost(h)
            val left = startX + i * slotWidth
            val top = bottomY - barHeight

            barRect.set(left, top, left + barWidth, bottomY)
            canvas.drawRoundRect(
                barRect,
                radius,
                radius,
                if (isActive) activePaint else inactivePaint
            )
        }
    }
}
