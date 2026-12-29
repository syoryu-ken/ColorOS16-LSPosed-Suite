package io.github.netpulse.view

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.net.TrafficStats
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import io.github.netpulse.model.DisplayMode
import io.github.netpulse.model.NetPulseConfig
import io.github.netpulse.model.PeakTier
import io.github.netpulse.model.SpeedCalculator
import io.github.netpulse.model.SpeedFormatter
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shared pure-framework status bar network speed view.
 *
 * Uses zero AndroidX or App-R resources so it runs identically when injected directly
 * into `com.android.systemui` AND inside NetPulse's interactive preview card.
 *
 * Battery safety:
 * - Polls [TrafficStats] ONLY while attached, window-visible, enabled, and screen-on.
 * - Immediately cancels all handler callbacks and resets baseline on `ACTION_SCREEN_OFF`
 *   or `onDetachedFromWindow()` for zero idle drain.
 */
class NetSpeedView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val VIEW_TAG = "netpulse_status_bar_speed_view"
        private const val REFERENCE_SPEED_SAMPLE = "99.9 K/s"
        private const val SINGLE_LINE_SCALE = 1.22f

        fun createLive(context: Context, initialConfig: NetPulseConfig = NetPulseConfig.DEFAULT): NetSpeedView {
            return NetSpeedView(context).apply {
                tag = VIEW_TAG
                setLivePolling(true)
                applyConfig(initialConfig)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val calculator = SpeedCalculator()

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        fontFeatureSettings = "tnum"
    }

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val arrowPath = Path()

    private var config: NetPulseConfig = NetPulseConfig.DEFAULT
    private var iconTint: Int = Color.WHITE

    private var rxBps: Long = 0L
    private var txBps: Long = 0L

    private var livePolling: Boolean = false
    private var collapseOnAutoHide: Boolean = true
    private var isPollingActive: Boolean = false
    private var isScreenInteractive: Boolean = true
    private var isWindowVisible: Boolean = true
    private var receiverRegistered: Boolean = false

    private var lastMeasuredWidth: Int = 0
    private var lastDrawnSignature: String = ""

    /** Optional lightweight hook invoked during active screen-on ticks (e.g., to mirror Clock tint). */
    var onActiveTick: (() -> Unit)? = null

    /** True when the current speed falls below [NetPulseConfig.hideThresholdBps]. */
    var isAutoHidden: Boolean = false
        private set

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    stopPolling()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    calculator.reset()
                    syncPollingState()
                }
            }
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!shouldPollNow()) {
                isPollingActive = false
                return
            }

            val nowMs = SystemClock.elapsedRealtime()
            val sample = calculator.update(
                totalRxBytes = TrafficStats.getTotalRxBytes(),
                totalTxBytes = TrafficStats.getTotalTxBytes(),
                elapsedRealtimeMs = nowMs
            )

            runCatching { onActiveTick?.invoke() }
            updateSpeedInternal(sample.rxBytesPerSec, sample.txBytesPerSec)

            if (shouldPollNow()) {
                mainHandler.postDelayed(this, config.refreshIntervalMs.toLong())
            } else {
                isPollingActive = false
            }
        }
    }

    init {
        if (id == NO_ID) {
            id = generateViewId()
        }
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyPaintStyle()
        applyHorizontalPadding()
    }

    /**
     * Enables live [TrafficStats] polling (used inside SystemUI).
     * Preview instances leave this false and drive speeds via [setSimulatedSpeed].
     */
    fun setLivePolling(enabled: Boolean) {
        if (livePolling == enabled) return
        livePolling = enabled
        collapseOnAutoHide = enabled
        if (enabled) {
            if (isAttachedToWindow) {
                isScreenInteractive = queryScreenInteractive()
                registerScreenReceiverIfNeeded()
                calculator.reset()
                syncPollingState()
            }
        } else {
            stopPolling()
            unregisterScreenReceiverIfNeeded()
        }
    }

    /**
     * Controls whether auto-hide sets [View.GONE] (default true in live SystemUI, configurable in preview).
     */
    fun setCollapseOnAutoHide(collapse: Boolean) {
        collapseOnAutoHide = collapse
        updateVisibilityState()
    }

    fun getConfig(): NetPulseConfig = config

    fun applyConfig(newConfig: NetPulseConfig) {
        val safe = newConfig.sanitized()
        val prev = config
        config = safe

        val styleChanged = prev.fontSizeSp != safe.fontSizeSp ||
            prev.boldText != safe.boldText ||
            prev.displayMode != safe.displayMode ||
            prev.showArrows != safe.showArrows
        val marginChanged = prev.horizontalMarginDp != safe.horizontalMarginDp
        val intervalChanged = prev.refreshIntervalMs != safe.refreshIntervalMs

        if (styleChanged) {
            applyPaintStyle()
        }
        if (marginChanged) {
            applyHorizontalPadding()
        }

        updateVisibilityState()
        updateContentDescription()

        if (livePolling) {
            if (intervalChanged && isPollingActive) {
                mainHandler.removeCallbacks(pollRunnable)
                isPollingActive = false
            }
            syncPollingState()
        }

        lastDrawnSignature = ""
        if (styleChanged || marginChanged) {
            requestLayout()
        }
        invalidate()
    }

    /**
     * Updates the status bar icon tint color dynamically for dark/light bar adaptation.
     */
    fun setIconTint(tintColor: Int) {
        if (tintColor == 0) return
        if (iconTint == tintColor) return
        iconTint = tintColor
        lastDrawnSignature = ""
        invalidate()
    }

    fun getIconTint(): Int = iconTint

    /**
     * Drives simulated download/upload speeds (bytes/sec) in preview mode.
     */
    fun setSimulatedSpeed(downloadBps: Long, uploadBps: Long) {
        updateSpeedInternal(
            newRxBps = downloadBps.coerceAtLeast(0L),
            newTxBps = uploadBps.coerceAtLeast(0L)
        )
    }

    fun getCurrentRxBps(): Long = rxBps
    fun getCurrentTxBps(): Long = txBps

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isWindowVisible = (windowVisibility == VISIBLE)
        if (livePolling) {
            isScreenInteractive = queryScreenInteractive()
            registerScreenReceiverIfNeeded()
            calculator.reset()
            syncPollingState()
        }
    }

    override fun onDetachedFromWindow() {
        stopPolling()
        unregisterScreenReceiverIfNeeded()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        isWindowVisible = (visibility == VISIBLE)
        if (!livePolling) return
        if (isWindowVisible) {
            isScreenInteractive = queryScreenInteractive()
            calculator.reset()
            syncPollingState()
        } else {
            stopPolling()
        }
    }

    private fun shouldPollNow(): Boolean {
        return livePolling &&
            isAttachedToWindow &&
            isWindowVisible &&
            isScreenInteractive &&
            config.enabled
    }

    private fun syncPollingState() {
        if (shouldPollNow()) {
            if (!isPollingActive) {
                isPollingActive = true
                // Run first sample promptly to establish baseline, then steady interval
                mainHandler.post(pollRunnable)
            }
        } else {
            stopPolling()
        }
    }

    private fun stopPolling() {
        isPollingActive = false
        mainHandler.removeCallbacks(pollRunnable)
        calculator.reset()
    }

    private fun queryScreenInteractive(): Boolean {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        }.getOrDefault(true)
    }

    private fun registerScreenReceiverIfNeeded() {
        if (receiverRegistered) return
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(screenReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    private fun unregisterScreenReceiverIfNeeded() {
        if (!receiverRegistered) return
        receiverRegistered = false
        runCatching {
            context.unregisterReceiver(screenReceiver)
        }
    }

    private fun updateSpeedInternal(newRxBps: Long, newTxBps: Long) {
        rxBps = newRxBps
        txBps = newTxBps
        updateVisibilityState()
        updateContentDescription()

        val sig = buildDrawSignature()
        if (sig != lastDrawnSignature) {
            lastDrawnSignature = sig
            val desiredWidth = computeDesiredWidth()
            if (desiredWidth != lastMeasuredWidth) {
                requestLayout()
            }
            invalidate()
        }
    }

    private fun updateVisibilityState() {
        isAutoHidden = SpeedFormatter.shouldHide(rxBps, txBps, config.hideThresholdBps)
        val targetVis = when {
            !config.enabled -> GONE
            isAutoHidden && collapseOnAutoHide -> GONE
            else -> VISIBLE
        }
        if (visibility != targetVis) {
            visibility = targetVis
        }
    }

    private fun updateContentDescription() {
        contentDescription = if (config.displayMode == DisplayMode.DUAL) {
            val (top, bottom) = SpeedFormatter.formatDualLines(
                rxBps = rxBps,
                txBps = txBps,
                showArrows = config.showArrows,
                swapLines = config.swapLines
            )
            "$top $bottom"
        } else {
            SpeedFormatter.formatSingleLine(rxBps, txBps)
        }
    }

    private fun buildDrawSignature(): String {
        val topTier = SpeedFormatter.evaluatePeakTier(topLineBps(), config.peakColorEnabled)
        val bottomTier = SpeedFormatter.evaluatePeakTier(bottomLineBps(), config.peakColorEnabled)
        return if (config.displayMode == DisplayMode.DUAL) {
            "${formatTopValue()}|${formatBottomValue()}|$topTier|$bottomTier|$iconTint|$isAutoHidden"
        } else {
            val totalBps = SpeedFormatter.safeTotalBps(rxBps, txBps)
            val tier = SpeedFormatter.evaluatePeakTier(totalBps, config.peakColorEnabled)
            "${SpeedFormatter.formatSpeed(totalBps)}|$tier|${txBps > rxBps}|$iconTint|$isAutoHidden"
        }
    }

    private fun applyPaintStyle() {
        val baseSp = config.fontSizeSp
        val effectiveSp = if (config.displayMode == DisplayMode.SINGLE) {
            (baseSp * SINGLE_LINE_SCALE).coerceAtMost(14.5f)
        } else {
            baseSp
        }
        textPaint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            effectiveSp,
            resources.displayMetrics
        )
        textPaint.typeface = Typeface.create(
            Typeface.DEFAULT,
            if (config.boldText) Typeface.BOLD else Typeface.NORMAL
        )
        textPaint.fontFeatureSettings = "tnum"
    }

    private fun applyHorizontalPadding() {
        val padPx = dpToPx(config.horizontalMarginDp.toFloat()).roundToInt()
        setPadding(padPx, 0, padPx, 0)
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    private fun arrowSlotWidth(): Float {
        if (!config.showArrows) return 0f
        val arrowW = textPaint.textSize * 0.54f
        val gap = dpToPx(2.0f)
        return arrowW + gap
    }

    private fun topLineBps(): Long = if (config.swapLines) rxBps else txBps
    private fun bottomLineBps(): Long = if (config.swapLines) txBps else rxBps
    private fun isTopLineUpload(): Boolean = !config.swapLines

    private fun formatTopValue(): String = SpeedFormatter.formatSpeed(topLineBps())
    private fun formatBottomValue(): String = SpeedFormatter.formatSpeed(bottomLineBps())

    private fun computeDesiredWidth(): Int {
        val refW = textPaint.measureText(REFERENCE_SPEED_SAMPLE)
        val contentTextW = if (config.displayMode == DisplayMode.DUAL) {
            max(refW, max(textPaint.measureText(formatTopValue()), textPaint.measureText(formatBottomValue())))
        } else {
            max(refW, textPaint.measureText(SpeedFormatter.formatSingleLine(rxBps, txBps)))
        }
        val total = paddingLeft + paddingRight + arrowSlotWidth() + contentTextW + dpToPx(1f)
        return ceil(total).toInt()
    }

    private fun computeDesiredHeight(): Int {
        val fm = textPaint.fontMetrics
        val lineHeight = fm.descent - fm.ascent
        return if (config.displayMode == DisplayMode.DUAL) {
            val lineGap = dpToPx(0.8f)
            ceil(lineHeight * 2f + lineGap + dpToPx(2f)).toInt()
        } else {
            ceil(lineHeight + dpToPx(4f)).toInt()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = computeDesiredWidth()
        val desiredH = computeDesiredHeight()
        val w = resolveSize(desiredW, widthMeasureSpec)
        val h = resolveSize(desiredH, heightMeasureSpec)
        lastMeasuredWidth = w
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!config.enabled) return
        if (isAutoHidden && collapseOnAutoHide) return

        val fm = textPaint.fontMetrics
        val lineHeight = fm.descent - fm.ascent
        val rightEdge = (width - paddingRight).toFloat()
        val leftEdge = paddingLeft.toFloat()

        // Dim slightly in preview-only mode when below auto-hide threshold so user sees hide effect
        val alphaMultiplier = if (isAutoHidden && !collapseOnAutoHide) 0.28f else 1.0f

        if (config.displayMode == DisplayMode.DUAL) {
            val lineGap = dpToPx(0.6f)
            val totalBlockH = lineHeight * 2f + lineGap
            val topY = (height - totalBlockH) / 2f

            val topBaseline = topY - fm.ascent
            val bottomBaseline = topY + lineHeight + lineGap - fm.ascent

            drawLine(
                canvas = canvas,
                text = formatTopValue(),
                bps = topLineBps(),
                isUploadArrow = isTopLineUpload(),
                baselineY = topBaseline,
                leftEdge = leftEdge,
                rightEdge = rightEdge,
                fm = fm,
                alphaMultiplier = alphaMultiplier
            )

            drawLine(
                canvas = canvas,
                text = formatBottomValue(),
                bps = bottomLineBps(),
                isUploadArrow = !isTopLineUpload(),
                baselineY = bottomBaseline,
                leftEdge = leftEdge,
                rightEdge = rightEdge,
                fm = fm,
                alphaMultiplier = alphaMultiplier
            )
        } else {
            val totalBps = SpeedFormatter.safeTotalBps(rxBps, txBps)
            val baseline = (height - lineHeight) / 2f - fm.ascent
            val dominantUpload = txBps > rxBps
            drawLine(
                canvas = canvas,
                text = SpeedFormatter.formatSpeed(totalBps),
                bps = totalBps,
                isUploadArrow = dominantUpload,
                baselineY = baseline,
                leftEdge = leftEdge,
                rightEdge = rightEdge,
                fm = fm,
                alphaMultiplier = alphaMultiplier
            )
        }
    }

    private fun drawLine(
        canvas: Canvas,
        text: String,
        bps: Long,
        isUploadArrow: Boolean,
        baselineY: Float,
        leftEdge: Float,
        rightEdge: Float,
        fm: Paint.FontMetrics,
        alphaMultiplier: Float
    ) {
        val tier = SpeedFormatter.evaluatePeakTier(bps, config.peakColorEnabled)
        val resolvedColor = SpeedFormatter.resolveColor(tier, iconTint)

        val baseAlpha = Color.alpha(resolvedColor)
        val textAlpha = (baseAlpha * alphaMultiplier).roundToInt().coerceIn(0, 255)
        textPaint.color = resolvedColor
        textPaint.alpha = textAlpha

        canvas.drawText(text, rightEdge, baselineY, textPaint)

        if (config.showArrows) {
            val arrowW = textPaint.textSize * 0.50f
            val arrowH = textPaint.textSize * 0.42f
            val capCenterY = baselineY + (fm.ascent * 0.36f)
            val arrowLeft = leftEdge
            val arrowRight = arrowLeft + arrowW
            val arrowMidX = (arrowLeft + arrowRight) / 2f
            val arrowTop = capCenterY - arrowH / 2f
            val arrowBottom = capCenterY + arrowH / 2f

            arrowPath.reset()
            if (isUploadArrow) {
                arrowPath.moveTo(arrowMidX, arrowTop)
                arrowPath.lineTo(arrowRight, arrowBottom)
                arrowPath.lineTo(arrowLeft, arrowBottom)
                arrowPath.close()
            } else {
                arrowPath.moveTo(arrowLeft, arrowTop)
                arrowPath.lineTo(arrowRight, arrowTop)
                arrowPath.lineTo(arrowMidX, arrowBottom)
                arrowPath.close()
            }

            // Subtle hierarchy: slightly softer arrow opacity at normal idle tier, full punch at FAST/ULTRA
            val arrowFactor = if (tier == PeakTier.NORMAL) 0.86f else 1.0f
            arrowPaint.color = resolvedColor
            arrowPaint.alpha = (baseAlpha * alphaMultiplier * arrowFactor).roundToInt().coerceIn(0, 255)
            canvas.drawPath(arrowPath, arrowPaint)
        }
    }
}
