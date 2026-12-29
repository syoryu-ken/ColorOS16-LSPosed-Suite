package io.github.pulsebar.view

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import io.github.pulsebar.model.BarAlignment
import io.github.pulsebar.model.BatteryColorEngine
import io.github.pulsebar.model.PulseBarConfig
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lightweight native Android View that renders PulseBar's top aurora gradient battery bar
 * with smooth charging shimmer animation.
 *
 * Uses strictly Android framework APIs (zero AndroidX dependencies) so the exact same View
 * runs both inside SystemUI's PhoneStatusBarView and inside the PulseBar settings preview card.
 */
class BatteryBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val VIEW_TAG = "pulsebar_battery_bar"
        private const val SHIMMER_DURATION_MS = 1800L
        private const val LEVEL_ANIM_DURATION_MS = 320L
    }

    private var config: PulseBarConfig = PulseBarConfig.DEFAULT
    private var systemBatteryMode: Boolean = false
    private var receiverRegistered: Boolean = false

    private var batteryPercent: Int = 78
    private var displayedPercent: Float = 78f
    private var isCharging: Boolean = false
    private var isFullscreen: Boolean = false
    private var isScreenInteractive: Boolean = true

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val barRect = RectF()
    private val clipPath = Path()

    private var cachedGradientLeft = Float.NaN
    private var cachedGradientRight = Float.NaN
    private var cachedGradientKey = 0

    private var shimmerFraction: Float = 0f
    private var shimmerAnimator: ValueAnimator? = null
    private var levelAnimator: ValueAnimator? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> handleBatteryIntent(intent, animate = true)
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    updateShimmerState()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    stopShimmer()
                }
            }
        }
    }

    init {
        if (id == NO_ID) {
            id = generateViewId()
        }
        tag = VIEW_TAG
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    /**
     * Enables live ACTION_BATTERY_CHANGED and screen interactive monitoring (used inside SystemUI).
     */
    fun setSystemBatteryMode(enabled: Boolean) {
        if (systemBatteryMode == enabled) return
        systemBatteryMode = enabled
        if (enabled && isAttachedToWindow) {
            registerSystemReceiver()
        } else if (!enabled) {
            unregisterSystemReceiver()
        }
    }

    /**
     * Updates configuration live (called on main thread from RemotePreferences listener or UI controls).
     */
    fun applyConfig(newConfig: PulseBarConfig) {
        val normalized = newConfig.normalized()
        val heightChanged = config.batteryBarHeightDp != normalized.batteryBarHeightDp
        config = normalized
        invalidateGradientCache()
        updateVisibilityState()
        if (heightChanged) {
            requestLayout()
        }
        updateShimmerState()
        invalidate()
    }

    /**
     * Updates fullscreen status (used inside SystemUI for auto-hide in fullscreen).
     */
    fun setFullscreen(fullscreen: Boolean) {
        if (isFullscreen == fullscreen) return
        isFullscreen = fullscreen
        updateVisibilityState()
        updateShimmerState()
    }

    /**
     * Drives battery percentage & charging shimmer directly for the interactive App UI preview.
     */
    fun setPreviewBatteryState(percent: Int, charging: Boolean, animate: Boolean = false) {
        val clamped = percent.coerceIn(0, 100)
        batteryPercent = clamped
        isCharging = charging
        if (animate && isAttachedToWindow) {
            animateDisplayedLevelTo(clamped.toFloat())
        } else {
            levelAnimator?.cancel()
            displayedPercent = clamped.toFloat()
        }
        invalidateGradientCache()
        updateVisibilityState()
        updateShimmerState()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            resources.displayMetrics.widthPixels
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        val desiredHeight = max(1, dpToPx(config.batteryBarHeightDp).roundToInt())
        val resolvedHeight = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(desiredWidth, resolvedHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateGradientCache()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isScreenInteractive = queryScreenInteractive()
        if (systemBatteryMode) {
            registerSystemReceiver()
        }
        updateVisibilityState()
        updateShimmerState()
    }

    override fun onDetachedFromWindow() {
        stopShimmer()
        levelAnimator?.cancel()
        levelAnimator = null
        unregisterSystemReceiver()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        updateShimmerState()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateShimmerState()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (!BatteryColorEngine.shouldBeVisible(config, batteryPercent, isFullscreen)) return

        val (left, right) = BatteryColorEngine.computeBarBounds(w, displayedPercent, config.batteryBarAlignment)
        val barWidth = right - left
        if (barWidth <= 0.5f) return

        barRect.set(left, 0f, right, h)
        ensureBarGradient(left, right)

        val radius = if (config.batteryBarRoundedCap) h * 0.5f else 0f
        if (radius > 0f) {
            canvas.drawRoundRect(barRect, radius, radius, barPaint)
        } else {
            canvas.drawRect(barRect, barPaint)
        }

        if (shouldRunShimmer() && barWidth > dpToPx(8f)) {
            drawChargingShimmer(canvas, left, right, h, radius)
        }
    }

    private fun drawChargingShimmer(
        canvas: Canvas,
        left: Float,
        right: Float,
        heightPx: Float,
        radius: Float
    ) {
        val barWidth = right - left
        val pulseWidth = max(dpToPx(36f), barWidth * 0.30f)
        val sweepRange = barWidth + pulseWidth * 2f

        val saveCount = canvas.save()
        clipPath.reset()
        if (radius > 0f) {
            clipPath.addRoundRect(barRect, radius, radius, Path.Direction.CW)
        } else {
            clipPath.addRect(barRect, Path.Direction.CW)
        }
        canvas.clipPath(clipPath)

        val peakAlpha = ((210 * config.batteryBarOpacity) / 100f).roundToInt().coerceIn(40, 225)
        val peakWhite = BatteryColorEngine.argb(peakAlpha, 255, 255, 255)
        val softWhite = BatteryColorEngine.argb(peakAlpha / 3, 255, 255, 255)
        val shimmerColors = intArrayOf(0x00FFFFFF, softWhite, peakWhite, softWhite, 0x00FFFFFF)
        val shimmerPositions = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

        when (config.batteryBarAlignment) {
            BarAlignment.RIGHT -> {
                val centerX = right + pulseWidth - sweepRange * shimmerFraction
                shimmerPaint.shader = LinearGradient(
                    centerX - pulseWidth * 0.5f,
                    0f,
                    centerX + pulseWidth * 0.5f,
                    0f,
                    shimmerColors,
                    shimmerPositions,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(barRect, shimmerPaint)
            }
            BarAlignment.CENTER -> {
                val midX = (left + right) * 0.5f
                val halfRange = (barWidth * 0.5f) + pulseWidth
                val offset = halfRange * shimmerFraction
                // Rightward pulse
                val rightCenter = midX + offset
                shimmerPaint.shader = LinearGradient(
                    rightCenter - pulseWidth * 0.5f,
                    0f,
                    rightCenter + pulseWidth * 0.5f,
                    0f,
                    shimmerColors,
                    shimmerPositions,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(midX, 0f, right, heightPx, shimmerPaint)
                // Leftward pulse
                val leftCenter = midX - offset
                shimmerPaint.shader = LinearGradient(
                    leftCenter - pulseWidth * 0.5f,
                    0f,
                    leftCenter + pulseWidth * 0.5f,
                    0f,
                    shimmerColors,
                    shimmerPositions,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(left, 0f, midX, heightPx, shimmerPaint)
            }
            BarAlignment.LEFT -> {
                val centerX = left - pulseWidth + sweepRange * shimmerFraction
                shimmerPaint.shader = LinearGradient(
                    centerX - pulseWidth * 0.5f,
                    0f,
                    centerX + pulseWidth * 0.5f,
                    0f,
                    shimmerColors,
                    shimmerPositions,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(barRect, shimmerPaint)
            }
        }

        canvas.restoreToCount(saveCount)
    }

    private fun ensureBarGradient(left: Float, right: Float) {
        val gradKey = (config.batteryBarPreset.ordinal * 31 + config.batteryBarOpacity) * 31 +
            (if (config.batteryBarPreset.key == "dynamic") batteryPercent else 0)
        if (cachedGradientKey == gradKey &&
            cachedGradientLeft == left &&
            cachedGradientRight == right &&
            barPaint.shader != null
        ) {
            return
        }
        val colors = BatteryColorEngine.resolveGradientColors(
            preset = config.batteryBarPreset,
            batteryPercent = batteryPercent,
            opacityPercent = config.batteryBarOpacity
        )
        val gradientColors = if (config.batteryBarAlignment == BarAlignment.RIGHT) {
            colors.reversedArray()
        } else {
            colors
        }
        val spanRight = if (right - left < 1f) left + 1f else right
        barPaint.shader = LinearGradient(
            left,
            0f,
            spanRight,
            0f,
            gradientColors,
            null,
            Shader.TileMode.CLAMP
        )
        cachedGradientLeft = left
        cachedGradientRight = right
        cachedGradientKey = gradKey
    }

    private fun invalidateGradientCache() {
        cachedGradientLeft = Float.NaN
        cachedGradientRight = Float.NaN
        cachedGradientKey = Int.MIN_VALUE
    }

    private fun updateVisibilityState() {
        val visible = BatteryColorEngine.shouldBeVisible(config, batteryPercent, isFullscreen)
        val targetVis = if (visible) VISIBLE else GONE
        if (visibility != targetVis) {
            visibility = targetVis
        }
    }

    private fun shouldRunShimmer(): Boolean {
        return isAttachedToWindow &&
            isShown &&
            windowVisibility == VISIBLE &&
            isScreenInteractive &&
            isCharging &&
            config.batteryBarChargingShimmer &&
            BatteryColorEngine.shouldBeVisible(config, batteryPercent, isFullscreen)
    }

    private fun updateShimmerState() {
        if (shouldRunShimmer()) {
            startShimmer()
        } else {
            stopShimmer()
        }
    }

    private fun startShimmer() {
        if (shimmerAnimator?.isRunning == true) return
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SHIMMER_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                shimmerFraction = va.animatedValue as Float
                invalidate()
            }
        }
        shimmerAnimator = anim
        anim.start()
    }

    private fun stopShimmer() {
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        shimmerFraction = 0f
    }

    private fun animateDisplayedLevelTo(targetPercent: Float) {
        levelAnimator?.cancel()
        val start = displayedPercent
        if (kotlin.math.abs(targetPercent - start) < 0.25f) {
            displayedPercent = targetPercent
            invalidate()
            return
        }
        levelAnimator = ValueAnimator.ofFloat(start, targetPercent).apply {
            duration = LEVEL_ANIM_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                displayedPercent = va.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun handleBatteryIntent(intent: Intent, animate: Boolean) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)

        if (level >= 0 && scale > 0) {
            val pct = ((level * 100f) / scale.toFloat()).roundToInt().coerceIn(0, 100)
            batteryPercent = pct
            if (animate && isAttachedToWindow) {
                animateDisplayedLevelTo(pct.toFloat())
            } else {
                displayedPercent = pct.toFloat()
            }
        }
        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (plugged != 0 && status != BatteryManager.BATTERY_STATUS_DISCHARGING && batteryPercent < 100)

        invalidateGradientCache()
        updateVisibilityState()
        updateShimmerState()
        invalidate()
    }

    private fun registerSystemReceiver() {
        if (receiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(systemReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(systemReceiver, filter)
            }
            receiverRegistered = true
            if (sticky != null) {
                handleBatteryIntent(sticky, animate = false)
            } else {
                val batterySticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                if (batterySticky != null) {
                    handleBatteryIntent(batterySticky, animate = false)
                }
            }
        } catch (_: Throwable) {
            // Never crash SystemUI if receiver registration fails
        }
    }

    private fun unregisterSystemReceiver() {
        if (!receiverRegistered) return
        receiverRegistered = false
        try {
            context.unregisterReceiver(systemReceiver)
        } catch (_: Throwable) {
        }
    }

    private fun queryScreenInteractive(): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        } catch (_: Throwable) {
            true
        }
    }

    private fun dpToPx(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
}
