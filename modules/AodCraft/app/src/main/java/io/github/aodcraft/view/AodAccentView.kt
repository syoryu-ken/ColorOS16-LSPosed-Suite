package io.github.aodcraft.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import io.github.aodcraft.model.AodConfig
import io.github.aodcraft.model.AodPalette
import io.github.aodcraft.model.OledBurnInShift
import io.github.aodcraft.model.TelemetryFormatter
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Android framework View shared between:
 *  1) com.android.systemui Doze/AOD overlay (zero AndroidX/Material/resource dependencies)
 *  2) AodCraft app's live pure-black (#000000) OLED preview card
 *
 * Renders:
 *  - Subtle thin OLED charging progress bar + mini arc ring indicator
 *  - Custom neon/pastel gradient signature line
 *  - Battery %, battery temperature (°C), and Chinese weekday telemetry line
 *  - Deterministic 5-minute OLED anti-burn-in pixel shift
 */
class AodAccentView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val VIEW_TAG = "aodcraft_oled_accent_view"
        private const val TICK_INTERVAL_MS = 60_000L
    }

    private var config: AodConfig = AodConfig()
    private var batteryPercent: Int = 84
    private var batteryTempTenthsC: Int = 334
    private var isCharging: Boolean = true
    private var simulatedDimFactor: Float = 1.0f
    private var overrideTimestampMs: Long? = null
    private var autoTickEnabled: Boolean = true

    private var lastDrawnBucket: Long = Long.MIN_VALUE
    private var lastDrawnWeekday: Int = -1
    private var currentOffset: OledBurnInShift.PixelOffset = OledBurnInShift.PixelOffset(0, 0, 0L)

    // Reusable drawing objects (zero allocations in hot onDraw except rare gradient refresh)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ringArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val signatureGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.08f
    }
    private val signaturePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.08f
    }
    private val telemetryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        letterSpacing = 0.06f
        fontFeatureSettings = "tnum"
    }

    private val trackRect = RectF()
    private val progressRect = RectF()
    private val glowRect = RectF()
    private val ringRect = RectF()

    private val density: Float = context.resources.displayMetrics.density
    private val scaledDensity: Float = context.resources.displayMetrics.scaledDensity

    private val maxShiftX: Int = OledBurnInShift.DEFAULT_MAX_DX_PX
    private val maxShiftY: Int = OledBurnInShift.DEFAULT_MAX_DY_PX

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || visibility != VISIBLE || !autoTickEnabled) return
            val now = effectiveTimestampMs()
            val bucket = OledBurnInShift.bucketForTimestamp(now)
            val wd = currentDayOfWeek(now)
            if (bucket != lastDrawnBucket || wd != lastDrawnWeekday) {
                invalidate()
            }
            postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    init {
        if (id == NO_ID) {
            id = generateViewId()
        }
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyTextSizes()
    }

    private fun dp(value: Float): Float = value * density

    private fun sp(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        context.resources.displayMetrics
    )

    private fun applyTextSizes() {
        val sigSize = sp(13.5f)
        signaturePaint.textSize = sigSize
        signatureGlowPaint.textSize = sigSize
        telemetryPaint.textSize = sp(11.5f)
        ringTrackPaint.strokeWidth = dp(1.7f)
        ringArcPaint.strokeWidth = dp(2.0f)
    }

    fun updateConfig(newConfig: AodConfig) {
        val sanitized = newConfig.sanitized()
        if (config != sanitized) {
            config = sanitized
            requestLayout()
            invalidate()
        }
    }

    fun updateTelemetry(
        batteryPercent: Int,
        tempTenthsCelsius: Int,
        isCharging: Boolean
    ) {
        val clampedBattery = batteryPercent.coerceIn(0, 100)
        if (this.batteryPercent != clampedBattery ||
            this.batteryTempTenthsC != tempTenthsCelsius ||
            this.isCharging != isCharging
        ) {
            this.batteryPercent = clampedBattery
            this.batteryTempTenthsC = tempTenthsCelsius
            this.isCharging = isCharging
            invalidate()
        }
    }

    fun setSimulatedDimFactor(factor: Float) {
        val clamped = factor.coerceIn(0.20f, 1.0f)
        if (simulatedDimFactor != clamped) {
            simulatedDimFactor = clamped
            invalidate()
        }
    }

    /**
     * Allows the app preview to step through 5-minute burn-in buckets deterministically.
     * Pass null to track real wall-clock System.currentTimeMillis().
     */
    fun setOverrideTimestampMs(timestampMs: Long?) {
        overrideTimestampMs = timestampMs
        currentOffset = computeCurrentOffset()
        invalidate()
    }

    fun setAutoTickEnabled(enabled: Boolean) {
        autoTickEnabled = enabled
        removeCallbacks(tickRunnable)
        if (enabled && isAttachedToWindow && visibility == VISIBLE) {
            postDelayed(tickRunnable, TICK_INTERVAL_MS)
        }
    }

    fun getCurrentShiftOffset(): OledBurnInShift.PixelOffset {
        currentOffset = computeCurrentOffset()
        return currentOffset
    }

    private fun effectiveTimestampMs(): Long = overrideTimestampMs ?: System.currentTimeMillis()

    private fun currentDayOfWeek(timestampMs: Long): Int {
        val cal = Calendar.getInstance()
        cal.timeInMillis = timestampMs
        return cal.get(Calendar.DAY_OF_WEEK)
    }

    private fun computeCurrentOffset(): OledBurnInShift.PixelOffset {
        return OledBurnInShift.computeOffset(
            timestampMs = effectiveTimestampMs(),
            enabled = config.burnInProtectionEnabled,
            maxDxPx = maxShiftX,
            maxDyPx = maxShiftY
        )
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tickRunnable)
        if (autoTickEnabled && visibility == VISIBLE) {
            postDelayed(tickRunnable, TICK_INTERVAL_MS)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tickRunnable)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        removeCallbacks(tickRunnable)
        if (visibility == VISIBLE && isAttachedToWindow && autoTickEnabled) {
            invalidate()
            postDelayed(tickRunnable, TICK_INTERVAL_MS)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hasBar = config.showChargingBar
        val hasSignature = config.signatureText.isNotEmpty()
        val hasTelemetry = config.showBatteryTemp || config.showWeekday

        val barBlockH = if (hasBar) dp(18f) else 0f
        val sigBlockH = if (hasSignature) {
            val fm = signaturePaint.fontMetrics
            (fm.descent - fm.ascent) + dp(5f)
        } else 0f
        val telBlockH = if (hasTelemetry) {
            val fm = telemetryPaint.fontMetrics
            (fm.descent - fm.ascent) + dp(4f)
        } else 0f

        val gaps = max(0, (if (hasBar) 1 else 0) + (if (hasSignature) 1 else 0) + (if (hasTelemetry) 1 else 0) - 1)
        val contentHeight = barBlockH + sigBlockH + telBlockH + gaps * dp(4.5f)
        val desiredHeight = ceil(contentHeight + (maxShiftY * 2f) + dp(12f)).toInt()
        val desiredWidth = ceil(dp(260f) + (maxShiftX * 2f)).toInt()

        val measuredW = resolveSize(desiredWidth, widthMeasureSpec)
        val measuredH = resolveSize(max(desiredHeight, dp(48f).roundToInt()), heightMeasureSpec)
        setMeasuredDimension(measuredW, measuredH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!config.widgetEnabled) return

        val now = effectiveTimestampMs()
        val dayOfWeek = currentDayOfWeek(now)
        currentOffset = OledBurnInShift.computeOffset(
            timestampMs = now,
            enabled = config.burnInProtectionEnabled,
            maxDxPx = maxShiftX,
            maxDyPx = maxShiftY
        )
        lastDrawnBucket = currentOffset.bucketIndex
        lastDrawnWeekday = dayOfWeek

        val palette = config.palette
        val dim = simulatedDimFactor.coerceIn(0.20f, 1.0f)

        val safeWidth = (width - paddingLeft - paddingRight - maxShiftX * 2f).coerceAtLeast(dp(120f))
        val centerX = width * 0.5f

        val hasBar = config.showChargingBar
        val hasSignature = config.signatureText.isNotEmpty()
        val telemetryLine = TelemetryFormatter.buildTelemetryLine(
            config = config,
            batteryPercent = batteryPercent,
            tempTenthsCelsius = batteryTempTenthsC,
            isCharging = isCharging,
            calendarDayOfWeek = dayOfWeek
        )
        val hasTelemetry = telemetryLine.isNotEmpty()

        val barH = if (hasBar) dp(16f) else 0f
        val sigFm = signaturePaint.fontMetrics
        val sigH = if (hasSignature) (sigFm.descent - sigFm.ascent) else 0f
        val telFm = telemetryPaint.fontMetrics
        val telH = if (hasTelemetry) (telFm.descent - telFm.ascent) else 0f

        val sectionGap = dp(6f)
        val visibleSections = (if (hasBar) 1 else 0) + (if (hasSignature) 1 else 0) + (if (hasTelemetry) 1 else 0)
        if (visibleSections == 0) return

        val totalContentH = barH + sigH + telH + max(0, visibleSections - 1) * sectionGap
        var cursorY = (height - totalContentH) * 0.5f

        canvas.save()
        canvas.translate(currentOffset.dxPx.toFloat(), currentOffset.dyPx.toFloat())

        // 1. Subtle thin charging progress arc + bar
        if (hasBar) {
            drawChargingBarRow(
                canvas = canvas,
                centerX = centerX,
                centerY = cursorY + barH * 0.5f,
                maxWidth = min(safeWidth * 0.78f, dp(192f)),
                palette = palette,
                dim = dim
            )
            cursorY += barH + sectionGap
        }

        // 2. Custom neon/pastel gradient signature line
        if (hasSignature) {
            val sigBaseline = cursorY - sigFm.ascent
            val textWidth = signaturePaint.measureText(config.signatureText).coerceAtLeast(dp(40f))
            val halfW = textWidth * 0.5f

            val primaryDim = applyDimAlpha(palette.primaryColor, dim)
            val secondaryDim = applyDimAlpha(palette.secondaryColor, dim)

            // Subtle ambient OLED halo behind text
            signatureGlowPaint.color = applyDimAlpha(palette.glowColor, dim * 0.75f)
            signatureGlowPaint.strokeWidth = dp(2.2f)
            signatureGlowPaint.style = Paint.Style.STROKE
            canvas.drawText(config.signatureText, centerX, sigBaseline, signatureGlowPaint)

            signaturePaint.shader = LinearGradient(
                centerX - halfW,
                sigBaseline,
                centerX + halfW,
                sigBaseline,
                primaryDim,
                secondaryDim,
                Shader.TileMode.CLAMP
            )
            canvas.drawText(config.signatureText, centerX, sigBaseline, signaturePaint)
            cursorY += sigH + sectionGap
        }

        // 3. Compact telemetry line (battery % + temp °C + weekday)
        if (hasTelemetry) {
            val telBaseline = cursorY - telFm.ascent
            telemetryPaint.color = applyDimAlpha(palette.subtleTextColor, dim * 0.88f)
            canvas.drawText(telemetryLine, centerX, telBaseline, telemetryPaint)
        }

        canvas.restore()
    }

    private fun drawChargingBarRow(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        maxWidth: Float,
        palette: AodPalette,
        dim: Float
    ) {
        val ratio = (batteryPercent.coerceIn(0, 100) / 100f)
        val ringDiameter = dp(12.5f)
        val ringGap = dp(8f)
        val barWidth = (maxWidth - ringDiameter - ringGap).coerceAtLeast(dp(64f))
        val barHeight = dp(2.5f)
        val cornerRadius = barHeight * 0.5f

        val totalW = ringDiameter + ringGap + barWidth
        val startX = centerX - totalW * 0.5f

        // Left minimalist charging/battery progress ring arc
        val ringLeft = startX
        val ringTop = centerY - ringDiameter * 0.5f
        ringRect.set(ringLeft, ringTop, ringLeft + ringDiameter, ringTop + ringDiameter)
        ringTrackPaint.color = applyDimAlpha(0x30FFFFFF, dim)
        canvas.drawOval(ringRect, ringTrackPaint)

        val sweep = max(14f, ratio * 360f)
        ringArcPaint.color = applyDimAlpha(
            if (isCharging) palette.primaryColor else palette.secondaryColor,
            dim
        )
        canvas.drawArc(ringRect, -90f, sweep, false, ringArcPaint)

        // Subtle inner charging dot when plugged in
        if (isCharging) {
            glowPaint.color = applyDimAlpha(palette.primaryColor, dim * 0.9f)
            canvas.drawCircle(
                ringRect.centerX(),
                ringRect.centerY(),
                dp(1.6f),
                glowPaint
            )
        }

        // Right thin horizontal progress bar
        val barLeft = ringLeft + ringDiameter + ringGap
        val barRight = barLeft + barWidth
        val barTop = centerY - barHeight * 0.5f
        val barBottom = centerY + barHeight * 0.5f

        trackRect.set(barLeft, barTop, barRight, barBottom)
        trackPaint.color = applyDimAlpha(0x28FFFFFF, dim)
        canvas.drawRoundRect(trackRect, cornerRadius, cornerRadius, trackPaint)

        val fillW = max(barHeight, barWidth * ratio)
        val fillRight = min(barRight, barLeft + fillW)

        // Soft OLED glow strip under active fill
        val glowPad = dp(1.6f)
        glowRect.set(barLeft, barTop - glowPad, fillRight, barBottom + glowPad)
        glowPaint.color = applyDimAlpha(palette.glowColor, dim * (if (isCharging) 0.72f else 0.42f))
        canvas.drawRoundRect(glowRect, cornerRadius + glowPad, cornerRadius + glowPad, glowPaint)

        // Crisp gradient fill
        progressRect.set(barLeft, barTop, fillRight, barBottom)
        progressPaint.shader = LinearGradient(
            barLeft,
            centerY,
            barRight,
            centerY,
            applyDimAlpha(palette.primaryColor, dim),
            applyDimAlpha(palette.secondaryColor, dim),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(progressRect, cornerRadius, cornerRadius, progressPaint)

        // Tiny bright tip bead at leading edge of progress bar
        if (ratio > 0.02f) {
            glowPaint.color = applyDimAlpha(0xEEFFFFFF.toInt(), dim * 0.9f)
            canvas.drawCircle(fillRight - cornerRadius, centerY, dp(1.55f), glowPaint)
        }
    }

    private fun applyDimAlpha(argb: Int, dimFactor: Float): Int {
        val baseAlpha = Color.alpha(argb)
        val scaledAlpha = (baseAlpha * dimFactor).roundToInt().coerceIn(0, 255)
        return (argb and 0x00FFFFFF) or (scaledAlpha shl 24)
    }
}
