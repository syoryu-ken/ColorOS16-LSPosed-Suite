package io.github.hapticcraft.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.hapticcraft.model.ScaledWaveform
import io.github.hapticcraft.model.WaveformEnvelope
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Custom oscilloscope-style real-time tactile waveform visualizer.
 *
 * Renders:
 * - Precision dark acoustic grid with reference amplitude guides
 * - Symmetrical X-axis LRA amplitude envelope + modulated carrier oscillation
 * - Real-time animated playhead sweep synced to the triggered waveform playback
 * - Live amplitude peak, total duration, and quiet-hours status readouts
 */
class WaveformPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val SAMPLE_COUNT = 128
        private const val MIN_VISUAL_ANIM_MS = 380L
        private const val MAX_VISUAL_ANIM_MS = 1600L
    }

    private val density = resources.displayMetrics.density
    private val spScale = resources.displayMetrics.scaledDensity

    private val bgRect = RectF()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = Color.parseColor("#2A3B58")
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
        color = Color.parseColor("#1D2D46")
    }
    private val centerAxisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * density
        color = Color.parseColor("#314766")
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
    }
    private val envelopeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val envelopeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val carrierPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.35f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        color = Color.parseColor("#F8FAFC")
    }
    private val playheadGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E2E8F0")
        textSize = 12.5f * spScale
        isFakeBoldText = true
    }
    private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 11f * spScale
        textAlign = Paint.Align.RIGHT
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        textSize = 10.5f * spScale
        isFakeBoldText = true
    }

    private val envelopePath = Path()
    private val upperStrokePath = Path()
    private val lowerStrokePath = Path()
    private val carrierPath = Path()

    private var envelopeSamples: FloatArray = FloatArray(SAMPLE_COUNT)
    private var labelTitle: String = "点击下方波形按钮实时试震"
    private var labelMeta: String = "0 ms · 峰值 0/255"
    private var labelMode: String = "X-AXIS LRA MONITOR"
    private var isQuietTinted: Boolean = false
    private var isRawPreview: Boolean = false

    private var playProgress: Float = -1f
    private var pulseEnergy: Float = 0f
    private var animator: ValueAnimator? = null

    fun showWaveform(
        title: String,
        waveform: ScaledWaveform,
        isRaw: Boolean,
        animatePlayback: Boolean
    ) {
        envelopeSamples = WaveformEnvelope.sampleEnvelope(
            timings = waveform.timings,
            amplitudes = waveform.amplitudes,
            sampleCount = SAMPLE_COUNT
        )
        labelTitle = title
        labelMeta = "${waveform.totalDurationMs} ms · 峰值 ${waveform.peakAmplitude}/255"
        isQuietTinted = !isRaw && waveform.quietHoursApplied
        isRawPreview = isRaw
        labelMode = when {
            isRaw -> "RAW MOTOR WAVE"
            isQuietTinted -> "QUIET SOFTEN ACTIVE"
            else -> "PROFILE CURVE ACTIVE"
        }
        updatePalette()

        if (animatePlayback) {
            startPlayheadAnimation(waveform.totalDurationMs)
        } else {
            animator?.cancel()
            playProgress = -1f
            pulseEnergy = 0f
            invalidate()
        }
    }

    private fun updatePalette() {
        val accentStart = when {
            isRawPreview -> Color.parseColor("#A78BFA")
            isQuietTinted -> Color.parseColor("#F59E0B")
            else -> Color.parseColor("#38BDF8")
        }
        val accentEnd = when {
            isRawPreview -> Color.parseColor("#38BDF8")
            isQuietTinted -> Color.parseColor("#FBBF24")
            else -> Color.parseColor("#818CF8")
        }

        badgePaint.color = accentStart
        envelopeStrokePaint.shader = if (width > 0) {
            LinearGradient(0f, 0f, width.toFloat(), 0f, accentStart, accentEnd, Shader.TileMode.CLAMP)
        } else null
        envelopeStrokePaint.color = accentStart

        carrierPaint.color = Color.argb(185, Color.red(accentStart), Color.green(accentStart), Color.blue(accentStart))
        playheadGlowPaint.color = Color.argb(95, Color.red(accentStart), Color.green(accentStart), Color.blue(accentStart))

        if (height > 0) {
            val midY = height * 0.54f
            val span = height * 0.34f
            envelopeFillPaint.shader = LinearGradient(
                0f, midY - span, 0f, midY + span,
                intArrayOf(
                    Color.argb(95, Color.red(accentStart), Color.green(accentStart), Color.blue(accentStart)),
                    Color.argb(26, Color.red(accentEnd), Color.green(accentEnd), Color.blue(accentEnd)),
                    Color.argb(95, Color.red(accentStart), Color.green(accentStart), Color.blue(accentStart))
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            bgPaint.shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                Color.parseColor("#0B1322"),
                Color.parseColor("#111D33"),
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun startPlayheadAnimation(realDurationMs: Long) {
        animator?.cancel()
        val animDuration = realDurationMs.coerceIn(MIN_VISUAL_ANIM_MS, MAX_VISUAL_ANIM_MS)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = animDuration
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val frac = va.animatedValue as Float
                playProgress = frac
                val idx = (frac * (envelopeSamples.size - 1)).toInt().coerceIn(0, envelopeSamples.lastIndex)
                pulseEnergy = envelopeSamples[idx]
                invalidate()
            }
            start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bgRect.set(
            1f * density,
            1f * density,
            w - 1f * density,
            h - 1f * density
        )
        updatePalette()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cornerRadius = 18f * density
        canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint)
        canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, borderPaint)

        val padH = 14f * density
        val topArea = 34f * density
        val bottomArea = 24f * density
        val plotLeft = padH
        val plotRight = w - padH
        val plotWidth = max(1f, plotRight - plotLeft)
        val plotTop = topArea
        val plotBottom = h - bottomArea
        val centerY = (plotTop + plotBottom) * 0.5f
        val maxHalfAmp = max(8f, (plotBottom - plotTop) * 0.44f)

        // Subtle oscilloscope grid
        val cols = 6
        for (c in 1 until cols) {
            val gx = plotLeft + plotWidth * (c.toFloat() / cols)
            canvas.drawLine(gx, plotTop, gx, plotBottom, gridPaint)
        }
        canvas.drawLine(plotLeft, centerY - maxHalfAmp * 0.5f, plotRight, centerY - maxHalfAmp * 0.5f, gridPaint)
        canvas.drawLine(plotLeft, centerY + maxHalfAmp * 0.5f, plotRight, centerY + maxHalfAmp * 0.5f, gridPaint)
        canvas.drawLine(plotLeft, centerY, plotRight, centerY, centerAxisPaint)

        // Build symmetrical envelope + LRA carrier wave paths
        envelopePath.reset()
        upperStrokePath.reset()
        lowerStrokePath.reset()
        carrierPath.reset()

        val n = envelopeSamples.size
        if (n >= 2) {
            // Upper contour
            for (i in 0 until n) {
                val frac = i.toFloat() / (n - 1)
                val x = plotLeft + frac * plotWidth
                val amp = envelopeSamples[i] * maxHalfAmp
                val yTop = centerY - amp
                if (i == 0) {
                    envelopePath.moveTo(x, yTop)
                    upperStrokePath.moveTo(x, yTop)
                } else {
                    envelopePath.lineTo(x, yTop)
                    upperStrokePath.lineTo(x, yTop)
                }
            }
            // Lower contour reversed to close filled envelope
            for (i in n - 1 downTo 0) {
                val frac = i.toFloat() / (n - 1)
                val x = plotLeft + frac * plotWidth
                val amp = envelopeSamples[i] * maxHalfAmp
                val yBot = centerY + amp
                envelopePath.lineTo(x, yBot)
            }
            envelopePath.close()

            for (i in 0 until n) {
                val frac = i.toFloat() / (n - 1)
                val x = plotLeft + frac * plotWidth
                val amp = envelopeSamples[i] * maxHalfAmp
                val yBot = centerY + amp
                if (i == 0) lowerStrokePath.moveTo(x, yBot) else lowerStrokePath.lineTo(x, yBot)
            }

            // Modulated LRA resonant carrier inside envelope
            val carrierCycles = 18.0
            val phaseShift = if (playProgress >= 0f) playProgress * 2.0 * PI * 3.0 else 0.0
            for (i in 0 until n) {
                val frac = i.toFloat() / (n - 1)
                val x = plotLeft + frac * plotWidth
                val env = envelopeSamples[i]
                val osc = sin(frac * carrierCycles * 2.0 * PI - phaseShift).toFloat()
                val y = centerY - env * osc * maxHalfAmp * 0.90f
                if (i == 0) carrierPath.moveTo(x, y) else carrierPath.lineTo(x, y)
            }

            canvas.drawPath(envelopePath, envelopeFillPaint)
            canvas.drawPath(carrierPath, carrierPaint)
            canvas.drawPath(upperStrokePath, envelopeStrokePaint)
            canvas.drawPath(lowerStrokePath, envelopeStrokePaint)
        }

        // Animated playhead sweep during hardware playback
        if (playProgress in 0f..1f) {
            val px = plotLeft + playProgress * plotWidth
            canvas.drawLine(px, plotTop, px, plotBottom, playheadPaint)
            val glowRadius = (6f + pulseEnergy * 12f) * density
            canvas.drawCircle(px, centerY, glowRadius, playheadGlowPaint)
            canvas.drawCircle(px, centerY, 3.2f * density, playheadPaint)
        }

        // Corner telemetry labels
        canvas.drawText(labelTitle, padH, 22f * density, titlePaint)
        canvas.drawText(labelMeta, w - padH, 22f * density, metaPaint)
        canvas.drawText(labelMode, padH, h - 8f * density, badgePaint)
    }
}
