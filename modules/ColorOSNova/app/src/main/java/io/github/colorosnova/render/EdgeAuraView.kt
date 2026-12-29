package io.github.colorosnova.render

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.colorosnova.model.edgeaura.AuraStyle
import io.github.colorosnova.model.edgeaura.EdgeAuraConfig
import io.github.colorosnova.model.edgeaura.NotificationFilterRules
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware-accelerated native View rendering rounded-screen edge lighting auras.
 * Uses Skia analytic drawRoundRect fast paths, cached shaders, zero-boxing animator fractions,
 * Choreographer fallback when animator scale == 0, and lockscreen UDFPS flare clearance.
 */
class EdgeAuraView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var config: EdgeAuraConfig = EdgeAuraConfig.DEFAULT
    private var activeStyle: AuraStyle = config.style
    private var activePalette: IntArray = config.theme.paletteColors()

    private var previewMode: Boolean = false
    private var previewActive: Boolean = false
    private var previewScaleFactor: Float = 1.0f
    private var keyguardLocked: Boolean = false

    private var animator: ValueAnimator? = null
    private var playGeneration: Long = 0L

    // Choreographer fallback for one-shot playback when developer options set animator scale = 0x (EA-03)
    private var manualFrameCallback: Choreographer.FrameCallback? = null

    private var animProgress: Float = 0f
    private var animPhase: Float = 0f
    private var envelopeAlpha: Float = 0f

    private var geometryDirty: Boolean = true
    private var shaderDirty: Boolean = true

    private var viewW: Float = 0f
    private var viewH: Float = 0f
    private var strokePx: Float = 0f
    private var cornerPx: Float = 0f
    private var effectiveCornerPx: Float = 0f
    private var cachedBloomDepthPx: Float = 0f
    private var cachedBottomFlareRadiusPx: Float = 0f
    private var cachedTopFlareRadiusPx: Float = 0f
    private var cachedPunchYPx: Float = 0f
    private var cachedPillHalfWPx: Float = 0f
    private var cachedPillHalfHPx: Float = 0f
    private var cachedMaxExpandXPx: Float = 0f
    private var cachedMaxExpandYPx: Float = 0f

    private val borderRect = RectF()
    private val tempRect = RectF()
    private val shaderMatrix = Matrix()
    private val secondaryMatrix = Matrix()

    private val fullBorderPath = Path()
    private val leftEdgePath = Path()
    private val rightEdgePath = Path()
    private val leftChargePath = Path()
    private val rightChargePath = Path()
    private val topBezelPath = Path()
    private val segmentPath = Path()

    private val leftChargeMeasure = PathMeasure()
    private val rightChargeMeasure = PathMeasure()
    private var leftChargeLen: Float = 0f
    private var rightChargeLen: Float = 0f

    private var sweepShader: SweepGradient? = null
    private var verticalEdgeShader: LinearGradient? = null
    private var topHaloSweepShader: SweepGradient? = null
    private var topHaloRippleShader0: SweepGradient? = null
    private var topHaloRippleShader1: SweepGradient? = null
    private var leftBloomShader: LinearGradient? = null
    private var rightBloomShader: LinearGradient? = null
    private var bottomFlareShader: RadialGradient? = null
    private var topFlareShader: RadialGradient? = null

    private val outerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val midGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    private val baseRailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val flarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    init {
        if (id == NO_ID) {
            id = generateViewId()
        }
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false

    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    fun setKeyguardLocked(locked: Boolean) {
        if (keyguardLocked != locked) {
            keyguardLocked = locked
            shaderDirty = true
        }
    }

    fun setPreviewMode(enabled: Boolean, scaleFactor: Float = 0.56f) {
        val clampedScale = scaleFactor.coerceIn(0.25f, 1.0f)
        if (previewMode != enabled || previewScaleFactor != clampedScale) {
            previewMode = enabled
            previewScaleFactor = clampedScale
            geometryDirty = true
            shaderDirty = true
        }
        if (enabled) {
            visibility = VISIBLE
            envelopeAlpha = 1f
            previewActive = true
            startPreviewAnimatorIfAttached()
        } else {
            previewActive = false
            stopAndHide()
        }
    }

    fun setPreviewActive(active: Boolean) {
        if (!previewMode) return
        previewActive = active
        if (active) {
            visibility = VISIBLE
            envelopeAlpha = 1f
            startPreviewAnimatorIfAttached()
        } else {
            cancelAnimator()
        }
    }

    fun updatePreviewConfig(
        newConfig: EdgeAuraConfig,
        styleOverride: AuraStyle? = null,
        paletteOverride: IntArray? = null
    ) {
        val clamped = newConfig.clamped()
        val prevConfig = config
        val newPalette = sanitizePalette(paletteOverride ?: clamped.theme.paletteColors())
        val geomChanged = prevConfig.strokeWidthDp != clamped.strokeWidthDp ||
            prevConfig.cornerRadiusDp != clamped.cornerRadiusDp
        val paletteChanged = !activePalette.contentEquals(newPalette)

        config = clamped
        activeStyle = styleOverride ?: clamped.style
        activePalette = newPalette
        if (geomChanged) geometryDirty = true
        if (geomChanged || paletteChanged) shaderDirty = true

        if (previewMode && previewActive) {
            if (animator == null || prevConfig.speedMultiplier != clamped.speedMultiplier) {
                startPreviewAnimatorIfAttached()
            } else {
                invalidate()
            }
        }
    }

    fun playOneShot(
        newConfig: EdgeAuraConfig,
        styleOverride: AuraStyle? = null,
        paletteOverride: IntArray? = null
    ) {
        val clamped = newConfig.clamped()
        val newPalette = sanitizePalette(paletteOverride ?: clamped.theme.paletteColors())
        val geomChanged = previewMode ||
            previewScaleFactor != 1.0f ||
            config.strokeWidthDp != clamped.strokeWidthDp ||
            config.cornerRadiusDp != clamped.cornerRadiusDp
        val paletteChanged = !activePalette.contentEquals(newPalette)

        previewMode = false
        previewScaleFactor = 1.0f
        config = clamped
        activeStyle = styleOverride ?: clamped.style
        activePalette = newPalette
        if (geomChanged) geometryDirty = true
        if (geomChanged || paletteChanged) shaderDirty = true

        cancelAnimator()
        val gen = ++playGeneration

        val cycles = clamped.effectiveCyclesForOneShot()
        val duration = clamped.durationMs.toLong()

        visibility = VISIBLE
        animProgress = 0f
        animPhase = 0f
        envelopeAlpha = 0f

        val animatorsEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            true
        }

        if (!animatorsEnabled) {
            startChoreographerOneShot(gen, duration, cycles)
            invalidate()
            return
        }

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                if (gen != playGeneration) return@addUpdateListener
                val p = va.animatedFraction
                animProgress = p
                animPhase = p * cycles
                envelopeAlpha = NotificationFilterRules.computeEnvelopeAlpha(p)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled && gen == playGeneration && !previewMode) {
                        animator = null
                        envelopeAlpha = 0f
                        visibility = GONE
                    }
                }
            })
        }

        animator = anim
        anim.start()
        invalidate()
    }

    private fun startChoreographerOneShot(gen: Long, durationMs: Long, cycles: Float) {
        val startMs = SystemClock.uptimeMillis()
        val safeDur = max(200L, durationMs).toFloat()
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (gen != playGeneration || !isAttachedToWindow) return
                val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
                val p = (elapsed / safeDur).coerceIn(0f, 1f)
                animProgress = p
                animPhase = p * cycles
                envelopeAlpha = NotificationFilterRules.computeEnvelopeAlpha(p)
                invalidate()
                if (p < 1f) {
                    Choreographer.getInstance().postFrameCallback(this)
                } else if (!previewMode) {
                    manualFrameCallback = null
                    envelopeAlpha = 0f
                    visibility = GONE
                }
            }
        }
        manualFrameCallback = cb
        Choreographer.getInstance().postFrameCallback(cb)
    }

    fun stopAndHide() {
        playGeneration++
        cancelAnimator()
        envelopeAlpha = 0f
        visibility = GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (previewMode && previewActive) {
            startPreviewAnimatorIfAttached()
        }
    }

    override fun onDetachedFromWindow() {
        cancelAnimator()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            if (previewMode) {
                cancelAnimator()
            } else {
                stopAndHide()
            }
        } else if (previewMode && previewActive) {
            startPreviewAnimatorIfAttached()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        geometryDirty = true
        shaderDirty = true
    }

    private fun startPreviewAnimatorIfAttached() {
        if (!isAttachedToWindow) return
        val startPhase = animPhase % 1f
        cancelAnimator()

        val cycleMs = (2400f / config.speedMultiplier.coerceIn(0.5f, 2.5f)).toLong().coerceIn(700L, 6000L)
        val gen = ++playGeneration
        envelopeAlpha = 1f

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = cycleMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                if (gen != playGeneration) return@addUpdateListener
                val v = va.animatedFraction
                animProgress = v
                animPhase = (startPhase + v) % 1f
                envelopeAlpha = 1f
                invalidate()
            }
        }
        animator = anim
        anim.start()
    }

    private fun cancelAnimator() {
        manualFrameCallback?.let { cb ->
            runCatching { Choreographer.getInstance().removeFrameCallback(cb) }
        }
        manualFrameCallback = null
        animator?.let {
            it.removeAllUpdateListeners()
            it.removeAllListeners()
            it.cancel()
        }
        animator = null
    }

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    private fun sanitizePalette(colors: IntArray): IntArray {
        if (colors.isEmpty()) return EdgeAuraConfig.DEFAULT.theme.paletteColors()
        if (colors.size == 1) {
            val c = colors[0]
            return intArrayOf(c, c, c)
        }
        return colors.copyOf()
    }

    private fun ensureGeometryAndShaders(w: Float, h: Float) {
        if (w <= 2f || h <= 2f) return
        val scale = if (previewMode) previewScaleFactor else 1.0f

        if (geometryDirty || w != viewW || h != viewH) {
            viewW = w
            viewH = h
            strokePx = max(2f, dpToPx(config.strokeWidthDp * scale))
            val maxRadius = min(w, h) * 0.48f
            cornerPx = dpToPx(config.cornerRadiusDp * scale).coerceIn(0f, maxRadius)

            val inset = strokePx * 0.52f
            borderRect.set(inset, inset, w - inset, h - inset)
            effectiveCornerPx = cornerPx.coerceAtMost(min(borderRect.width(), borderRect.height()) * 0.48f)

            cachedBloomDepthPx = max(strokePx * 4.5f, min(w * 0.14f, dpToPx(34f * scale)))
            cachedPunchYPx = dpToPx(22f * scale)
            cachedPillHalfWPx = dpToPx(24f * scale)
            cachedPillHalfHPx = dpToPx(11f * scale)
            cachedMaxExpandXPx = min(w * 0.34f, dpToPx(120f * scale))
            cachedMaxExpandYPx = min(h * 0.085f, dpToPx(42f * scale))

            fullBorderPath.reset()
            fullBorderPath.addRoundRect(borderRect, effectiveCornerPx, effectiveCornerPx, Path.Direction.CW)

            buildSideEdgePaths(borderRect, effectiveCornerPx)
            buildChargeSurgePaths(borderRect, effectiveCornerPx)
            buildTopBezelPath(borderRect, effectiveCornerPx, scale)

            geometryDirty = false
            shaderDirty = true
        }

        if (shaderDirty) {
            rebuildShaders(w, h, scale)
            shaderDirty = false
        }
    }

    private fun buildSideEdgePaths(rect: RectF, r: Float) {
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        val cornerSpan = max(r, dpToPx(18f * if (previewMode) previewScaleFactor else 1f))
        val clampedR = r.coerceAtMost(min(rect.width(), rect.height()) * 0.45f)
        val extraRun = min(rect.width() * 0.14f, cornerSpan * 0.65f)

        leftEdgePath.reset()
        if (clampedR > 1f) {
            leftEdgePath.moveTo(left + clampedR + extraRun, top)
            leftEdgePath.lineTo(left + clampedR, top)
            tempRect.set(left, top, left + clampedR * 2f, top + clampedR * 2f)
            leftEdgePath.arcTo(tempRect, 270f, -90f, false)
            leftEdgePath.lineTo(left, bottom - clampedR)
            tempRect.set(left, bottom - clampedR * 2f, left + clampedR * 2f, bottom)
            leftEdgePath.arcTo(tempRect, 180f, -90f, false)
            leftEdgePath.lineTo(left + clampedR + extraRun, bottom)
        } else {
            leftEdgePath.moveTo(left + extraRun, top)
            leftEdgePath.lineTo(left, top)
            leftEdgePath.lineTo(left, bottom)
            leftEdgePath.lineTo(left + extraRun, bottom)
        }

        rightEdgePath.reset()
        if (clampedR > 1f) {
            rightEdgePath.moveTo(right - clampedR - extraRun, top)
            rightEdgePath.lineTo(right - clampedR, top)
            tempRect.set(right - clampedR * 2f, top, right, top + clampedR * 2f)
            rightEdgePath.arcTo(tempRect, 270f, 90f, false)
            rightEdgePath.lineTo(right, bottom - clampedR)
            tempRect.set(right - clampedR * 2f, bottom - clampedR * 2f, right, bottom)
            rightEdgePath.arcTo(tempRect, 0f, 90f, false)
            rightEdgePath.lineTo(right - clampedR - extraRun, bottom)
        } else {
            rightEdgePath.moveTo(right - extraRun, top)
            rightEdgePath.lineTo(right, top)
            rightEdgePath.lineTo(right, bottom)
            rightEdgePath.lineTo(right - extraRun, bottom)
        }
    }

    private fun buildChargeSurgePaths(rect: RectF, r: Float) {
        val cx = rect.centerX()
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val bottom = rect.bottom
        val clampedR = r.coerceAtMost(min(rect.width(), rect.height()) * 0.45f)

        leftChargePath.reset()
        leftChargePath.moveTo(cx, bottom)
        if (clampedR > 1f) {
            leftChargePath.lineTo(left + clampedR, bottom)
            tempRect.set(left, bottom - clampedR * 2f, left + clampedR * 2f, bottom)
            leftChargePath.arcTo(tempRect, 90f, 90f, false)
            leftChargePath.lineTo(left, top + clampedR)
            tempRect.set(left, top, left + clampedR * 2f, top + clampedR * 2f)
            leftChargePath.arcTo(tempRect, 180f, 90f, false)
            leftChargePath.lineTo(cx, top)
        } else {
            leftChargePath.lineTo(left, bottom)
            leftChargePath.lineTo(left, top)
            leftChargePath.lineTo(cx, top)
        }

        rightChargePath.reset()
        rightChargePath.moveTo(cx, bottom)
        if (clampedR > 1f) {
            rightChargePath.lineTo(right - clampedR, bottom)
            tempRect.set(right - clampedR * 2f, bottom - clampedR * 2f, right, bottom)
            rightChargePath.arcTo(tempRect, 90f, -90f, false)
            rightChargePath.lineTo(right, top + clampedR)
            tempRect.set(right - clampedR * 2f, top, right, top + clampedR * 2f)
            rightChargePath.arcTo(tempRect, 0f, -90f, false)
            rightChargePath.lineTo(cx, top)
        } else {
            rightChargePath.lineTo(right, bottom)
            rightChargePath.lineTo(right, top)
            rightChargePath.lineTo(cx, top)
        }

        leftChargeMeasure.setPath(leftChargePath, false)
        rightChargeMeasure.setPath(rightChargePath, false)
        leftChargeLen = leftChargeMeasure.length
        rightChargeLen = rightChargeMeasure.length
    }

    private fun buildTopBezelPath(rect: RectF, r: Float, scale: Float) {
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val clampedR = r.coerceAtMost(min(rect.width(), rect.height()) * 0.45f)
        val dropDown = min(rect.height() * 0.14f, max(clampedR * 0.9f, dpToPx(24f * scale)))

        topBezelPath.reset()
        if (clampedR > 1f) {
            topBezelPath.moveTo(left, top + clampedR + dropDown)
            topBezelPath.lineTo(left, top + clampedR)
            tempRect.set(left, top, left + clampedR * 2f, top + clampedR * 2f)
            topBezelPath.arcTo(tempRect, 180f, 90f, false)
            topBezelPath.lineTo(right - clampedR, top)
            tempRect.set(right - clampedR * 2f, top, right, top + clampedR * 2f)
            topBezelPath.arcTo(tempRect, 270f, 90f, false)
            topBezelPath.lineTo(right, top + clampedR + dropDown)
        } else {
            topBezelPath.moveTo(left, top + dropDown)
            topBezelPath.lineTo(left, top)
            topBezelPath.lineTo(right, top)
            topBezelPath.lineTo(right, top + dropDown)
        }
    }

    private fun rebuildShaders(w: Float, h: Float, scale: Float) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val colors = activePalette
        val primary = colors[0]
        val secondary = colors[min(1, colors.lastIndex)]

        sweepShader = SweepGradient(cx, cy, colors, null)

        verticalEdgeShader = LinearGradient(
            0f, 0f, 0f, h,
            colors, null,
            Shader.TileMode.MIRROR
        )

        topHaloSweepShader = SweepGradient(cx, cachedPunchYPx, colors, null)
        topHaloRippleShader0 = SweepGradient(cx, cachedPunchYPx, colors, null)
        topHaloRippleShader1 = SweepGradient(cx, cachedPunchYPx, colors, null)

        val bloomDepth = cachedBloomDepthPx
        val bloomStart = withAlpha(primary, 0.42f)
        val bloomMid = withAlpha(secondary, 0.14f)
        leftBloomShader = LinearGradient(
            0f, 0f, bloomDepth, 0f,
            intArrayOf(bloomStart, bloomMid, Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        rightBloomShader = LinearGradient(
            w, 0f, w - bloomDepth, 0f,
            intArrayOf(bloomStart, bloomMid, Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )

        // Narrow bottom charging flare on lockscreen to keep optical UDFPS sensor (55-110dp) clear (EA-05)
        cachedBottomFlareRadiusPx = if (keyguardLocked && !previewMode) {
            min(w * 0.18f, dpToPx(42f))
        } else {
            max(w * 0.34f, dpToPx(84f * scale))
        }
        cachedTopFlareRadiusPx = max(w * 0.30f, dpToPx(72f * scale))

        bottomFlareShader = RadialGradient(
            cx, h, max(4f, cachedBottomFlareRadiusPx),
            intArrayOf(
                withAlpha(Color.WHITE, 0.85f),
                withAlpha(primary, 0.65f),
                withAlpha(secondary, 0.22f),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.22f, 0.58f, 1f),
            Shader.TileMode.CLAMP
        )
        topFlareShader = RadialGradient(
            cx, 0f, max(4f, cachedTopFlareRadiusPx),
            intArrayOf(
                withAlpha(Color.WHITE, 0.85f),
                withAlpha(secondary, 0.60f),
                withAlpha(primary, 0.18f),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.24f, 0.60f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 2f || h <= 2f) return

        val masterAlpha = envelopeAlpha.coerceIn(0f, 1f)
        if (masterAlpha <= 0.002f) return

        ensureGeometryAndShaders(w, h)

        val glowFactor = config.glowFraction()
        when (activeStyle) {
            AuraStyle.ORBIT_SWEEP -> drawOrbitSweep(canvas, w, h, masterAlpha, glowFactor)
            AuraStyle.DUAL_PULSE -> drawDualPulse(canvas, w, h, masterAlpha, glowFactor)
            AuraStyle.CHARGE_SURGE -> drawChargeSurge(canvas, w, h, masterAlpha, glowFactor)
            AuraStyle.TOP_HALO -> drawTopHalo(canvas, w, h, masterAlpha, glowFactor)
        }
    }

    private fun drawOrbitSweep(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = sweepShader ?: return
        val angleDeg = (animPhase * 360f) % 360f
        shaderMatrix.setRotate(angleDeg, w * 0.5f, h * 0.5f)
        shader.setLocalMatrix(shaderMatrix)

        val breathe = 0.90f + 0.10f * sin(animPhase * 2.0 * PI).toFloat()
        // Analytic GPU RoundRect fast path (EA-02)
        drawMultiLayerNeonRoundRect(
            canvas = canvas,
            rect = borderRect,
            rx = effectiveCornerPx,
            ry = effectiveCornerPx,
            shader = shader,
            masterAlpha = masterAlpha * breathe,
            glowFactor = glowFactor,
            widthScale = 1.0f,
            specularAlpha = 0.42f
        )
    }

    private fun drawDualPulse(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = verticalEdgeShader ?: return

        val wave = 0.5f - 0.5f * cos(animPhase * 2.0 * PI).toFloat()
        val breathAlpha = (0.38f + 0.62f * wave) * masterAlpha
        val breathWidth = 0.84f + 0.36f * wave

        shaderMatrix.setTranslate(0f, (animPhase * h * 1.4f) % (h * 2f))
        shader.setLocalMatrix(shaderMatrix)

        if (glowFactor > 0.05f) {
            val bloomAlphaInt = (255f * breathAlpha * glowFactor * 0.85f).toInt().coerceIn(0, 255)
            bloomPaint.alpha = bloomAlphaInt
            val bloomDepth = cachedBloomDepthPx

            // Single save/restore; omit full-screen clipPath on bezel-less OLED overlay (EA-02)
            val saveCount = if (previewMode) {
                val c = canvas.save()
                canvas.clipPath(fullBorderPath)
                c
            } else {
                -1
            }
            leftBloomShader?.let {
                bloomPaint.shader = it
                canvas.drawRect(0f, 0f, bloomDepth, h, bloomPaint)
            }
            rightBloomShader?.let {
                bloomPaint.shader = it
                canvas.drawRect(w - bloomDepth, 0f, w, h, bloomPaint)
            }
            if (saveCount >= 0) {
                canvas.restoreToCount(saveCount)
            }
        }

        drawMultiLayerNeonPath(
            canvas = canvas,
            path = leftEdgePath,
            shader = shader,
            masterAlpha = breathAlpha,
            glowFactor = glowFactor,
            widthScale = breathWidth,
            specularAlpha = 0.38f,
            fullFourPass = true
        )
        drawMultiLayerNeonPath(
            canvas = canvas,
            path = rightEdgePath,
            shader = shader,
            masterAlpha = breathAlpha,
            glowFactor = glowFactor,
            widthScale = breathWidth,
            specularAlpha = 0.38f,
            fullFourPass = true
        )
    }

    private fun drawChargeSurge(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = verticalEdgeShader ?: return
        val localPhase = animPhase - kotlin.math.floor(animPhase)

        shaderMatrix.setTranslate(0f, -(localPhase * h * 1.6f))
        shader.setLocalMatrix(shaderMatrix)

        baseRailPaint.shader = shader
        baseRailPaint.strokeWidth = strokePx * 0.55f
        baseRailPaint.alpha = (255f * masterAlpha * (0.18f + 0.14f * glowFactor)).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(borderRect, effectiveCornerPx, effectiveCornerPx, baseRailPaint)

        val launchPulse = (1f - (localPhase * 1.6f).coerceIn(0f, 1f)) * 0.65f + 0.35f
        bottomFlareShader?.let {
            flarePaint.shader = it
            flarePaint.alpha = (255f * masterAlpha * launchPulse * (0.45f + 0.55f * glowFactor))
                .toInt().coerceIn(0, 255)
            canvas.drawCircle(w * 0.5f, h, cachedBottomFlareRadiusPx, flarePaint)
        }

        drawSurgeComet(canvas, leftChargeMeasure, leftChargeLen, shader, localPhase, 0.42f, masterAlpha, glowFactor, 1.08f, fullFourPass = true)
        drawSurgeComet(canvas, rightChargeMeasure, rightChargeLen, shader, localPhase, 0.42f, masterAlpha, glowFactor, 1.08f, fullFourPass = true)

        // Secondary harmonic comets use 2-pass glow (mid + core) to cut CPU stroke tessellation (EA-02)
        val secondaryPhase = (localPhase + 0.5f) % 1f
        drawSurgeComet(
            canvas, leftChargeMeasure, leftChargeLen, shader,
            secondaryPhase, 0.28f, masterAlpha * 0.72f, glowFactor, 0.85f, fullFourPass = false
        )
        drawSurgeComet(
            canvas, rightChargeMeasure, rightChargeLen, shader,
            secondaryPhase, 0.28f, masterAlpha * 0.72f, glowFactor, 0.85f, fullFourPass = false
        )

        val crestStrength = when {
            localPhase in 0.78f..1.0f -> {
                val t = (localPhase - 0.78f) / 0.22f
                sin(t * PI).toFloat()
            }
            localPhase in 0.0f..0.14f -> {
                (1f - localPhase / 0.14f) * 0.45f
            }
            else -> 0f
        }
        if (crestStrength > 0.01f) {
            topFlareShader?.let {
                flarePaint.shader = it
                flarePaint.alpha = (255f * masterAlpha * crestStrength * (0.4f + 0.6f * glowFactor))
                    .toInt().coerceIn(0, 255)
                canvas.drawCircle(w * 0.5f, 0f, cachedTopFlareRadiusPx, flarePaint)
            }
        }
    }

    private fun drawSurgeComet(
        canvas: Canvas,
        measure: PathMeasure,
        totalLen: Float,
        shader: Shader,
        phase: Float,
        tailFraction: Float,
        masterAlpha: Float,
        glowFactor: Float,
        widthScale: Float,
        fullFourPass: Boolean
    ) {
        if (totalLen <= 1f) return
        val eased = 1f - (1f - phase) * (1f - phase)
        val tailLen = totalLen * tailFraction
        val headDist = eased * (totalLen + tailLen)
        val startDist = (headDist - tailLen).coerceIn(0f, totalLen)
        val endDist = headDist.coerceIn(0f, totalLen)
        if (endDist - startDist <= 1f) return

        segmentPath.reset()
        if (measure.getSegment(startDist, endDist, segmentPath, true)) {
            drawMultiLayerNeonPath(
                canvas = canvas,
                path = segmentPath,
                shader = shader,
                masterAlpha = masterAlpha,
                glowFactor = glowFactor,
                widthScale = widthScale,
                specularAlpha = if (fullFourPass) 0.58f else 0f,
                fullFourPass = fullFourPass
            )
        }
    }

    private fun drawTopHalo(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = topHaloSweepShader ?: sweepShader ?: return
        val cx = w * 0.5f
        val punchY = cachedPunchYPx
        val angleDeg = (animPhase * 360f) % 360f

        shaderMatrix.setRotate(angleDeg, cx, punchY)
        shader.setLocalMatrix(shaderMatrix)

        val archPulse = 0.72f + 0.28f * sin(animPhase * 2.0 * PI).toFloat()
        drawMultiLayerNeonPath(
            canvas = canvas,
            path = topBezelPath,
            shader = shader,
            masterAlpha = masterAlpha * archPulse,
            glowFactor = glowFactor,
            widthScale = 0.92f,
            specularAlpha = 0.42f,
            fullFourPass = true
        )

        val pillHalfW = cachedPillHalfWPx
        val pillHalfH = cachedPillHalfHPx
        tempRect.set(cx - pillHalfW, punchY - pillHalfH, cx + pillHalfW, punchY + pillHalfH)
        // Analytic drawRoundRect avoids rebuilding segmentPath every frame (EA-02)
        drawMultiLayerNeonRoundRect(
            canvas = canvas,
            rect = tempRect,
            rx = pillHalfH,
            ry = pillHalfH,
            shader = shader,
            masterAlpha = masterAlpha,
            glowFactor = glowFactor,
            widthScale = 0.78f,
            specularAlpha = 0.52f
        )

        val localPhase = animPhase - kotlin.math.floor(animPhase)
        val maxExpandX = cachedMaxExpandXPx
        val maxExpandY = cachedMaxExpandYPx

        for (i in 0 until 2) {
            val rippleP = (localPhase + i * 0.5f) % 1f
            val ease = 1f - (1f - rippleP) * (1f - rippleP)
            val rx = pillHalfW + maxExpandX * ease
            val ry = pillHalfH + maxExpandY * ease
            val rippleAlpha = (1f - rippleP) * (1f - rippleP) * masterAlpha * 0.88f

            if (rippleAlpha > 0.01f) {
                val rippleShader = (if (i == 0) topHaloRippleShader0 else topHaloRippleShader1) ?: shader
                secondaryMatrix.setRotate((-angleDeg + i * 120f) % 360f, cx, punchY)
                rippleShader.setLocalMatrix(secondaryMatrix)

                tempRect.set(cx - rx, punchY - ry, cx + rx, punchY + ry)
                drawMultiLayerNeonRoundRect(
                    canvas = canvas,
                    rect = tempRect,
                    rx = ry,
                    ry = ry,
                    shader = rippleShader,
                    masterAlpha = rippleAlpha,
                    glowFactor = glowFactor,
                    widthScale = (0.65f * (1f - 0.45f * rippleP)).coerceAtLeast(0.25f),
                    specularAlpha = 0.20f
                )
            }
        }
    }

    private fun drawMultiLayerNeonRoundRect(
        canvas: Canvas,
        rect: RectF,
        rx: Float,
        ry: Float,
        shader: Shader,
        masterAlpha: Float,
        glowFactor: Float,
        widthScale: Float,
        specularAlpha: Float
    ) {
        val alpha = masterAlpha.coerceIn(0f, 1f)
        if (alpha <= 0.002f) return
        val baseStroke = max(1.5f, strokePx * widthScale)

        if (glowFactor > 0.01f) {
            outerHaloPaint.shader = shader
            outerHaloPaint.strokeWidth = baseStroke * (2.6f + 1.1f * glowFactor)
            outerHaloPaint.alpha = (255f * alpha * glowFactor * 0.22f).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, rx, ry, outerHaloPaint)

            midGlowPaint.shader = shader
            midGlowPaint.strokeWidth = baseStroke * (1.65f + 0.45f * glowFactor)
            midGlowPaint.alpha = (255f * alpha * glowFactor * 0.44f).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, rx, ry, midGlowPaint)
        }

        corePaint.shader = shader
        corePaint.strokeWidth = baseStroke
        corePaint.alpha = (255f * alpha * 0.96f).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, rx, ry, corePaint)

        if (specularAlpha > 0.01f && baseStroke >= 3f) {
            specularPaint.strokeWidth = max(1f, baseStroke * 0.30f)
            specularPaint.alpha = (255f * alpha * specularAlpha * (0.5f + 0.5f * glowFactor))
                .toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, rx, ry, specularPaint)
        }
    }

    private fun drawMultiLayerNeonPath(
        canvas: Canvas,
        path: Path,
        shader: Shader,
        masterAlpha: Float,
        glowFactor: Float,
        widthScale: Float,
        specularAlpha: Float,
        fullFourPass: Boolean
    ) {
        val alpha = masterAlpha.coerceIn(0f, 1f)
        if (alpha <= 0.002f) return
        val baseStroke = max(1.5f, strokePx * widthScale)

        if (glowFactor > 0.01f) {
            if (fullFourPass) {
                outerHaloPaint.shader = shader
                outerHaloPaint.strokeWidth = baseStroke * (2.6f + 1.1f * glowFactor)
                outerHaloPaint.alpha = (255f * alpha * glowFactor * 0.22f).toInt().coerceIn(0, 255)
                canvas.drawPath(path, outerHaloPaint)
            }

            midGlowPaint.shader = shader
            midGlowPaint.strokeWidth = baseStroke * (1.65f + 0.45f * glowFactor)
            midGlowPaint.alpha = (255f * alpha * glowFactor * 0.44f).toInt().coerceIn(0, 255)
            canvas.drawPath(path, midGlowPaint)
        }

        corePaint.shader = shader
        corePaint.strokeWidth = baseStroke
        corePaint.alpha = (255f * alpha * 0.96f).toInt().coerceIn(0, 255)
        canvas.drawPath(path, corePaint)

        if (fullFourPass && specularAlpha > 0.01f && baseStroke >= 3f) {
            specularPaint.strokeWidth = max(1f, baseStroke * 0.30f)
            specularPaint.alpha = (255f * alpha * specularAlpha * (0.5f + 0.5f * glowFactor))
                .toInt().coerceIn(0, 255)
            canvas.drawPath(path, specularPaint)
        }
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val a = (255f * alphaFraction.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }
}
