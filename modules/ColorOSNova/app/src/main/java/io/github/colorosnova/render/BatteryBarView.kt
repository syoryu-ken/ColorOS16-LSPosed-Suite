package io.github.colorosnova.render

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import io.github.colorosnova.model.pulsebar.BarAlignment
import io.github.colorosnova.model.pulsebar.BatteryColorEngine
import io.github.colorosnova.model.pulsebar.PulseBarConfig
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Hardware-accelerated top aurora gradient battery bar with zero-allocation charging shimmer
 * and OLED burn-in micro-shift / idle dimming in SystemUI mode.
 * Runs identically inside SystemUI's PhoneStatusBarView and the ColorOSNova live preview.
 */
class BatteryBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val VIEW_TAG = "nova_pulsebar_battery_bar"
        private const val SHIMMER_DURATION_MS = 1800L
        private const val SHIMMER_FRAME_INTERVAL_MS = 33L // ~30 FPS pacing to reduce LTPO 120Hz load
        private const val LEVEL_ANIM_DURATION_MS = 320L
        private const val OLED_SHIFT_INTERVAL_MS = 3L * 60L * 1000L
        private const val OLED_EXTRA_HEIGHT_PX = 4
        private const val IDLE_DIM_DELAY_MS = 60_000L
        private const val IDLE_DIM_FACTOR = 0.68f
        private val SHIMMER_POSITIONS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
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
    private val shimmerMatrix = Matrix()
    private val shimmerColorsBuf = IntArray(5)

    private var cachedGradientLeft = Float.NaN
    private var cachedGradientRight = Float.NaN
    private var cachedGradientKey = 0

    // Reusable shimmer shader (rebuilt ONLY when pulseWidth or peakAlpha changes — zero per-frame allocs!)
    private var cachedShimmerShader: LinearGradient? = null
    private var cachedShimmerWidth: Float = -1f
    private var cachedShimmerPeakAlpha: Int = -1

    private var shimmerFraction: Float = 0f
    private var lastShimmerInvalidateMs: Long = 0L
    private var shimmerAnimator: ValueAnimator? = null
    private var levelAnimator: ValueAnimator? = null
    private var levelAnimStart: Float = 78f
    private var levelAnimTarget: Float = 78f

    // Subtle OLED protection in SystemUI mode (idle dim + 3-min vertical pixel rotation)
    private var isIdleDimmed: Boolean = false
    private val idleDimRunnable = Runnable {
        if (systemBatteryMode && !isCharging && isAttachedToWindow) {
            isIdleDimmed = true
            invalidate()
        }
    }
    private val oledShiftRunnable = object : Runnable {
        override fun run() {
            if (!systemBatteryMode || !isAttachedToWindow || !isScreenInteractive) return
            invalidate()
            postDelayed(this, OLED_SHIFT_INTERVAL_MS)
        }
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> handleBatteryIntent(intent, animate = true)
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    wakeFromIdleDim()
                    updateShimmerState()
                    scheduleOledShiftIfNeeded()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    stopShimmer()
                    levelAnimator?.cancel()
                    removeCallbacks(idleDimRunnable)
                    removeCallbacks(oledShiftRunnable)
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

    fun setSystemBatteryMode(enabled: Boolean) {
        if (systemBatteryMode == enabled) return
        systemBatteryMode = enabled
        if (enabled && isAttachedToWindow) {
            registerSystemReceiver()
            scheduleOledShiftIfNeeded()
            wakeFromIdleDim()
        } else if (!enabled) {
            unregisterSystemReceiver()
            removeCallbacks(idleDimRunnable)
            removeCallbacks(oledShiftRunnable)
            isIdleDimmed = false
        }
        requestLayout()
    }

    fun applyConfig(newConfig: PulseBarConfig) {
        val normalized = newConfig.normalized()
        val heightChanged = config.batteryBarHeightDp != normalized.batteryBarHeightDp
        config = normalized
        invalidateGradientCache()
        invalidateShimmerCache()
        wakeFromIdleDim()
        updateVisibilityState()
        if (heightChanged) {
            requestLayout()
        }
        updateShimmerState()
        invalidate()
    }

    fun setFullscreen(fullscreen: Boolean) {
        if (isFullscreen == fullscreen) return
        isFullscreen = fullscreen
        updateVisibilityState()
        updateShimmerState()
    }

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
        val baseBarHeight = max(1, dpToPx(config.batteryBarHeightDp).roundToInt())
        val extraOledSpace = if (systemBatteryMode) OLED_EXTRA_HEIGHT_PX else 0
        val resolvedHeight = resolveSize(baseBarHeight + extraOledSpace, heightMeasureSpec)
        setMeasuredDimension(desiredWidth, resolvedHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        invalidateGradientCache()
        invalidateShimmerCache()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isScreenInteractive = queryScreenInteractive()
        if (systemBatteryMode) {
            registerSystemReceiver()
            scheduleOledShiftIfNeeded()
            wakeFromIdleDim()
        }
        updateVisibilityState()
        updateShimmerState()
    }

    override fun onDetachedFromWindow() {
        stopShimmer()
        levelAnimator?.cancel()
        levelAnimator = null
        removeCallbacks(idleDimRunnable)
        removeCallbacks(oledShiftRunnable)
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
        val totalH = height.toFloat()
        if (w <= 0f || totalH <= 0f) return
        if (!BatteryColorEngine.shouldBeVisible(config, batteryPercent, isFullscreen)) return

        val (left, right) = BatteryColorEngine.computeBarBounds(w, displayedPercent, config.batteryBarAlignment)
        val barWidth = right - left
        if (barWidth <= 0.5f) return

        val barH = if (systemBatteryMode && totalH > OLED_EXTRA_HEIGHT_PX + 1f) {
            dpToPx(config.batteryBarHeightDp).coerceIn(1f, totalH)
        } else {
            totalH
        }
        val maxShiftY = (totalH - barH).coerceAtLeast(0f)
        val topY = if (systemBatteryMode && maxShiftY >= 1f) {
            val step = ((System.currentTimeMillis() / OLED_SHIFT_INTERVAL_MS) % 5L).toInt()
            val norm = when (step) {
                0 -> 0f
                1 -> 0.5f
                2 -> 1f
                3 -> 0.5f
                else -> 0.25f
            }
            norm * maxShiftY
        } else {
            0f
        }

        barRect.set(left, topY, right, topY + barH)
        ensureBarGradient(left, right)
        barPaint.alpha = if (systemBatteryMode && isIdleDimmed && !isCharging) {
            (255f * IDLE_DIM_FACTOR).roundToInt().coerceIn(80, 255)
        } else {
            255
        }

        val radius = if (config.batteryBarRoundedCap) barH * 0.5f else 0f
        if (radius > 0f) {
            canvas.drawRoundRect(barRect, radius, radius, barPaint)
        } else {
            canvas.drawRect(barRect, barPaint)
        }

        if (shouldRunShimmer() && barWidth > dpToPx(8f)) {
            drawChargingShimmer(canvas, left, right, topY, barH, radius)
        }
    }

    private fun drawChargingShimmer(
        canvas: Canvas,
        left: Float,
        right: Float,
        topY: Float,
        heightPx: Float,
        radius: Float
    ) {
        val barWidth = right - left
        val pulseWidth = max(dpToPx(36f), barWidth * 0.30f)
        val sweepRange = barWidth + pulseWidth * 2f

        val peakAlpha = ((210 * config.batteryBarOpacity) / 100f).roundToInt().coerceIn(40, 225)
        val shader = ensureShimmerShader(pulseWidth, peakAlpha)
        shimmerPaint.shader = shader

        val saveCount = canvas.save()
        if (radius > 0f) {
            clipPath.reset()
            clipPath.addRoundRect(barRect, radius, radius, Path.Direction.CW)
            canvas.clipPath(clipPath)
        } else {
            canvas.clipRect(barRect)
        }

        when (config.batteryBarAlignment) {
            BarAlignment.RIGHT -> {
                val startX = (right + pulseWidth - sweepRange * shimmerFraction) - pulseWidth * 0.5f
                shimmerMatrix.setTranslate(startX, 0f)
                shader.setLocalMatrix(shimmerMatrix)
                canvas.drawRect(barRect, shimmerPaint)
            }
            BarAlignment.CENTER -> {
                val midX = (left + right) * 0.5f
                val halfRange = (barWidth * 0.5f) + pulseWidth
                val offset = halfRange * shimmerFraction

                val rightStartX = (midX + offset) - pulseWidth * 0.5f
                shimmerMatrix.setTranslate(rightStartX, 0f)
                shader.setLocalMatrix(shimmerMatrix)
                canvas.drawRect(midX, topY, right, topY + heightPx, shimmerPaint)

                val leftStartX = (midX - offset) - pulseWidth * 0.5f
                shimmerMatrix.setTranslate(leftStartX, 0f)
                shader.setLocalMatrix(shimmerMatrix)
                canvas.drawRect(left, topY, midX, topY + heightPx, shimmerPaint)
            }
            BarAlignment.LEFT -> {
                val startX = (left - pulseWidth + sweepRange * shimmerFraction) - pulseWidth * 0.5f
                shimmerMatrix.setTranslate(startX, 0f)
                shader.setLocalMatrix(shimmerMatrix)
                canvas.drawRect(barRect, shimmerPaint)
            }
        }

        canvas.restoreToCount(saveCount)
    }

    private fun ensureShimmerShader(pulseWidth: Float, peakAlpha: Int): LinearGradient {
        val existing = cachedShimmerShader
        if (existing != null &&
            abs(cachedShimmerWidth - pulseWidth) < 1f &&
            cachedShimmerPeakAlpha == peakAlpha
        ) {
            return existing
        }
        val peakWhite = BatteryColorEngine.argb(peakAlpha, 255, 255, 255)
        val softWhite = BatteryColorEngine.argb(peakAlpha / 3, 255, 255, 255)
        shimmerColorsBuf[0] = 0x00FFFFFF
        shimmerColorsBuf[1] = softWhite
        shimmerColorsBuf[2] = peakWhite
        shimmerColorsBuf[3] = softWhite
        shimmerColorsBuf[4] = 0x00FFFFFF

        val created = LinearGradient(
            0f, 0f, max(1f, pulseWidth), 0f,
            shimmerColorsBuf, SHIMMER_POSITIONS, Shader.TileMode.CLAMP
        )
        cachedShimmerShader = created
        cachedShimmerWidth = pulseWidth
        cachedShimmerPeakAlpha = peakAlpha
        return created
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
            left, 0f, spanRight, 0f,
            gradientColors, null, Shader.TileMode.CLAMP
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

    private fun invalidateShimmerCache() {
        cachedShimmerShader = null
        cachedShimmerWidth = -1f
        cachedShimmerPeakAlpha = -1
    }

    private fun wakeFromIdleDim() {
        if (!systemBatteryMode) return
        val wasDim = isIdleDimmed
        isIdleDimmed = false
        removeCallbacks(idleDimRunnable)
        if (!isCharging && isAttachedToWindow && isScreenInteractive) {
            postDelayed(idleDimRunnable, IDLE_DIM_DELAY_MS)
        }
        if (wasDim) invalidate()
    }

    private fun scheduleOledShiftIfNeeded() {
        removeCallbacks(oledShiftRunnable)
        if (systemBatteryMode && isAttachedToWindow && isScreenInteractive) {
            postDelayed(oledShiftRunnable, OLED_SHIFT_INTERVAL_MS)
        }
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
        lastShimmerInvalidateMs = 0L
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SHIMMER_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val now = SystemClock.uptimeMillis()
                if (now - lastShimmerInvalidateMs < SHIMMER_FRAME_INTERVAL_MS) return@addUpdateListener
                lastShimmerInvalidateMs = now
                shimmerFraction = va.animatedFraction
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
        if (abs(targetPercent - start) < 0.25f) {
            displayedPercent = targetPercent
            invalidate()
            return
        }
        levelAnimStart = start
        levelAnimTarget = targetPercent
        levelAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = LEVEL_ANIM_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { va ->
                val frac = va.animatedFraction
                displayedPercent = levelAnimStart + (levelAnimTarget - levelAnimStart) * frac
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

        var levelChanged = false
        if (level >= 0 && scale > 0) {
            val pct = ((level * 100f) / scale.toFloat()).roundToInt().coerceIn(0, 100)
            levelChanged = pct != batteryPercent
            batteryPercent = pct
            val canAnimate = animate && isAttachedToWindow && isScreenInteractive && windowVisibility == VISIBLE
            if (canAnimate) {
                animateDisplayedLevelTo(pct.toFloat())
            } else {
                levelAnimator?.cancel()
                displayedPercent = pct.toFloat()
            }
        }
        val prevCharging = isCharging
        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (plugged != 0 && status != BatteryManager.BATTERY_STATUS_DISCHARGING && batteryPercent < 100)

        if (levelChanged || prevCharging != isCharging) {
            wakeFromIdleDim()
        }
        invalidateGradientCache()
        updateVisibilityState()
        updateShimmerState()
        if (isScreenInteractive && windowVisibility == VISIBLE) {
            invalidate()
        }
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
                context.registerReceiver(systemReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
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
