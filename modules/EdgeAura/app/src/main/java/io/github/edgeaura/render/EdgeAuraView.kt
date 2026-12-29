package io.github.edgeaura.render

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
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.edgeaura.model.AuraStyle
import io.github.edgeaura.model.EdgeAuraConfig
import io.github.edgeaura.model.NotificationFilterRules
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Hardware-accelerated native View rendering rounded-screen edge lighting auras.
 *
 * Shared between:
 *  1) SystemUI full-screen overlay (one-shot playback with automatic GONE cleanup for zero idle battery drain)
 *  2) Module App interactive phone-frame preview (continuous live preview updating instantly on config edits)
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

    private var animator: ValueAnimator? = null
    private var playGeneration: Long = 0L

    // Normalized playback state:
    // - one-shot mode: totalProgress in [0f, 1f], phase = totalProgress * cycles
    // - preview mode: totalProgress continuously cycles [0f, 1f), envelope = 1f
    private var animProgress: Float = 0f
    private var animPhase: Float = 0f
    private var envelopeAlpha: Float = 0f

    private var geometryDirty: Boolean = true
    private var shaderDirty: Boolean = true

    // Cached geometry metrics
    private var viewW: Float = 0f
    private var viewH: Float = 0f
    private var strokePx: Float = 0f
    private var cornerPx: Float = 0f

    // Pre-allocated drawing objects (zero per-frame allocations inside onDraw)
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

    /**
     * Enables continuous live preview mode (used inside the Module App's phone preview frame).
     */
    fun setPreviewMode(enabled: Boolean, scaleFactor: Float = 0.56f) {
        previewMode = enabled
        previewScaleFactor = scaleFactor.coerceIn(0.25f, 1.0f)
        geometryDirty = true
        shaderDirty = true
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

    /**
     * Updates configuration for live preview mode immediately without jarring visual resets.
     */
    fun updatePreviewConfig(
        newConfig: EdgeAuraConfig,
        styleOverride: AuraStyle? = null,
        paletteOverride: IntArray? = null
    ) {
        val clamped = newConfig.clamped()
        val prevSpeed = config.speedMultiplier
        config = clamped
        activeStyle = styleOverride ?: clamped.style
        activePalette = sanitizePalette(paletteOverride ?: clamped.theme.paletteColors())
        geometryDirty = true
        shaderDirty = true

        if (previewMode && previewActive) {
            if (animator == null || prevSpeed != clamped.speedMultiplier) {
                startPreviewAnimatorIfAttached()
            } else {
                invalidate()
            }
        }
    }

    /**
     * Plays a single timed edge-lighting effect (used by SystemUI overlay).
     * Automatically cancels the animator and sets visibility = GONE on completion.
     */
    fun playOneShot(
        newConfig: EdgeAuraConfig,
        styleOverride: AuraStyle? = null,
        paletteOverride: IntArray? = null
    ) {
        previewMode = false
        previewScaleFactor = 1.0f

        val clamped = newConfig.clamped()
        config = clamped
        activeStyle = styleOverride ?: clamped.style
        activePalette = sanitizePalette(paletteOverride ?: clamped.theme.paletteColors())
        geometryDirty = true
        shaderDirty = true

        cancelAnimator()
        val gen = ++playGeneration

        val cycles = clamped.effectiveCyclesForOneShot()
        val duration = clamped.durationMs.toLong()

        visibility = VISIBLE
        animProgress = 0f
        animPhase = 0f
        envelopeAlpha = 0f

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                if (gen != playGeneration) return@addUpdateListener
                val p = va.animatedValue as Float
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

    /**
     * Immediately stops any active animation and hides the view to guarantee zero idle drain.
     */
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        geometryDirty = true
        shaderDirty = true
    }

    private fun startPreviewAnimatorIfAttached() {
        if (!isAttachedToWindow) return
        val startPhase = animPhase % 1f
        cancelAnimator()

        // Base loop duration scaled inversely by user speedMultiplier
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
                val v = va.animatedValue as Float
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

            // Inset slightly by half stroke so the neon core hugs the physical screen bezel cleanly
            val inset = strokePx * 0.52f
            borderRect.set(inset, inset, w - inset, h - inset)
            val effectiveR = cornerPx.coerceAtMost(min(borderRect.width(), borderRect.height()) * 0.48f)

            // 1. Full rounded screen border path
            fullBorderPath.reset()
            fullBorderPath.addRoundRect(borderRect, effectiveR, effectiveR, Path.Direction.CW)

            // 2. Curved left & right edge paths for Dual Pulse
            buildSideEdgePaths(borderRect, effectiveR)

            // 3. Symmetric bottom-to-top paths for Charge Surge
            buildChargeSurgePaths(borderRect, effectiveR)

            // 4. Top bezel arch for Top Halo
            buildTopBezelPath(borderRect, effectiveR)

            geometryDirty = false
            shaderDirty = true
        }

        if (shaderDirty) {
            rebuildShaders(w, h)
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

        // Left edge: top-left partial -> down left -> bottom-left partial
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

        // Right edge: top-right partial -> down right -> bottom-right partial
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

        // Left surge: bottom-center -> bottom-left corner -> up left edge -> top-left corner -> top-center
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

        // Right surge: bottom-center -> bottom-right corner -> up right edge -> top-right corner -> top-center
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

    private fun buildTopBezelPath(rect: RectF, r: Float) {
        val left = rect.left
        val top = rect.top
        val right = rect.right
        val clampedR = r.coerceAtMost(min(rect.width(), rect.height()) * 0.45f)
        val dropDown = min(rect.height() * 0.14f, max(clampedR * 0.9f, dpToPx(24f)))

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

    private fun rebuildShaders(w: Float, h: Float) {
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

        val scale = if (previewMode) previewScaleFactor else 1.0f
        val punchY = dpToPx(22f * scale)
        topHaloSweepShader = SweepGradient(cx, punchY, colors, null)

        val bloomDepth = max(strokePx * 4.5f, min(w * 0.14f, dpToPx(34f * scale)))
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

        val flareRadius = max(w * 0.34f, dpToPx(84f * scale))
        bottomFlareShader = RadialGradient(
            cx, h, flareRadius,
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
            cx, 0f, flareRadius * 0.9f,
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

    /**
     * Style 1: Orbit Sweep — Rotating SweepGradient neon tube tracing exact screen corner curvature.
     */
    private fun drawOrbitSweep(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = sweepShader ?: return
        val angleDeg = (animPhase * 360f) % 360f
        shaderMatrix.reset()
        shaderMatrix.setRotate(angleDeg, w * 0.5f, h * 0.5f)
        shader.setLocalMatrix(shaderMatrix)

        val breathe = 0.90f + 0.10f * sin(animPhase * 2.0 * PI).toFloat()
        drawMultiLayerNeonPath(
            canvas = canvas,
            path = fullBorderPath,
            shader = shader,
            masterAlpha = masterAlpha * breathe,
            glowFactor = glowFactor,
            widthScale = 1.0f,
            specularAlpha = 0.42f
        )
    }

    /**
     * Style 2: Dual Pulse — Breathing soft neon waves along left and right curved edges with edge bloom.
     */
    private fun drawDualPulse(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = verticalEdgeShader ?: return

        // Smooth breathing curve [0.36..1.0]
        val wave = 0.5f - 0.5f * cos(animPhase * 2.0 * PI).toFloat()
        val breathAlpha = (0.38f + 0.62f * wave) * masterAlpha
        val breathWidth = 0.84f + 0.36f * wave

        // Scroll the vertical color gradient smoothly
        shaderMatrix.reset()
        shaderMatrix.setTranslate(0f, (animPhase * h * 1.4f) % (h * 2f))
        shader.setLocalMatrix(shaderMatrix)

        // Draw subtle inner curved-edge screen bloom first
        if (glowFactor > 0.05f) {
            val bloomAlphaInt = (255f * breathAlpha * glowFactor * 0.85f).toInt().coerceIn(0, 255)
            bloomPaint.alpha = bloomAlphaInt
            val scale = if (previewMode) previewScaleFactor else 1.0f
            val bloomDepth = max(strokePx * 4.5f, min(w * 0.14f, dpToPx(34f * scale)))

            leftBloomShader?.let {
                bloomPaint.shader = it
                canvas.save()
                canvas.clipPath(fullBorderPath)
                canvas.drawRect(0f, 0f, bloomDepth, h, bloomPaint)
                canvas.restore()
            }
            rightBloomShader?.let {
                bloomPaint.shader = it
                canvas.save()
                canvas.clipPath(fullBorderPath)
                canvas.drawRect(w - bloomDepth, 0f, w, h, bloomPaint)
                canvas.restore()
            }
        }

        // Draw left and right glowing edge ribbons
        drawMultiLayerNeonPath(
            canvas = canvas,
            path = leftEdgePath,
            shader = shader,
            masterAlpha = breathAlpha,
            glowFactor = glowFactor,
            widthScale = breathWidth,
            specularAlpha = 0.38f
        )
        drawMultiLayerNeonPath(
            canvas = canvas,
            path = rightEdgePath,
            shader = shader,
            masterAlpha = breathAlpha,
            glowFactor = glowFactor,
            widthScale = breathWidth,
            specularAlpha = 0.38f
        )
    }

    /**
     * Style 3: Charge Surge — Symmetric energy waves launching from bottom charging port and colliding at top.
     */
    private fun drawChargeSurge(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = verticalEdgeShader ?: return
        val localPhase = animPhase - kotlin.math.floor(animPhase)

        // Scroll gradient upward from bottom to top
        shaderMatrix.reset()
        shaderMatrix.setTranslate(0f, -(localPhase * h * 1.6f))
        shader.setLocalMatrix(shaderMatrix)

        // 1. Subtle persistent base frame rail
        baseRailPaint.shader = shader
        baseRailPaint.strokeWidth = strokePx * 0.55f
        baseRailPaint.alpha = (255f * masterAlpha * (0.18f + 0.14f * glowFactor)).toInt().coerceIn(0, 255)
        canvas.drawPath(fullBorderPath, baseRailPaint)

        // 2. Bottom USB-C charging port ignition glow
        val launchPulse = (1f - (localPhase * 1.6f).coerceIn(0f, 1f)) * 0.65f + 0.35f
        bottomFlareShader?.let {
            flarePaint.shader = it
            flarePaint.alpha = (255f * masterAlpha * launchPulse * (0.45f + 0.55f * glowFactor))
                .toInt().coerceIn(0, 255)
            val flareR = max(w * 0.34f, dpToPx(84f * if (previewMode) previewScaleFactor else 1f))
            canvas.drawCircle(w * 0.5f, h, flareR, flarePaint)
        }

        // 3. Draw primary + harmonic secondary surge bolts along both left & right trajectories
        drawSurgeComet(canvas, leftChargeMeasure, leftChargeLen, shader, localPhase, 0.42f, masterAlpha, glowFactor, 1.08f)
        drawSurgeComet(canvas, rightChargeMeasure, rightChargeLen, shader, localPhase, 0.42f, masterAlpha, glowFactor, 1.08f)

        val secondaryPhase = (localPhase + 0.5f) % 1f
        drawSurgeComet(
            canvas, leftChargeMeasure, leftChargeLen, shader,
            secondaryPhase, 0.28f, masterAlpha * 0.72f, glowFactor, 0.85f
        )
        drawSurgeComet(
            canvas, rightChargeMeasure, rightChargeLen, shader,
            secondaryPhase, 0.28f, masterAlpha * 0.72f, glowFactor, 0.85f
        )

        // 4. Top-center collision crest flash when the two bolts meet at the top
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
                val flareR = max(w * 0.30f, dpToPx(72f * if (previewMode) previewScaleFactor else 1f))
                canvas.drawCircle(w * 0.5f, 0f, flareR, flarePaint)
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
        widthScale: Float
    ) {
        if (totalLen <= 1f) return
        // Ease-out surge velocity so bolts launch rapidly from the bottom port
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
                specularAlpha = 0.58f
            )
        }
    }

    /**
     * Style 4: Top Halo — Focused dynamic neon arch on the top bezel + expanding punch-hole star ripples.
     */
    private fun drawTopHalo(
        canvas: Canvas,
        w: Float,
        h: Float,
        masterAlpha: Float,
        glowFactor: Float
    ) {
        val shader = topHaloSweepShader ?: sweepShader ?: return
        val scale = if (previewMode) previewScaleFactor else 1.0f
        val cx = w * 0.5f
        val punchY = dpToPx(22f * scale)
        val angleDeg = (animPhase * 360f) % 360f

        shaderMatrix.reset()
        shaderMatrix.setRotate(angleDeg, cx, punchY)
        shader.setLocalMatrix(shaderMatrix)

        // 1. Top curved screen bezel arch
        val archPulse = 0.72f + 0.28f * sin(animPhase * 2.0 * PI).toFloat()
        drawMultiLayerNeonPath(
            canvas = canvas,
            path = topBezelPath,
            shader = shader,
            masterAlpha = masterAlpha * archPulse,
            glowFactor = glowFactor,
            widthScale = 0.92f,
            specularAlpha = 0.42f
        )

        // 2. Core luminous star ring hugging the front camera punch-hole
        val pillHalfW = dpToPx(24f * scale)
        val pillHalfH = dpToPx(11f * scale)
        segmentPath.reset()
        tempRect.set(cx - pillHalfW, punchY - pillHalfH, cx + pillHalfW, punchY + pillHalfH)
        segmentPath.addRoundRect(tempRect, pillHalfH, pillHalfH, Path.Direction.CW)

        drawMultiLayerNeonPath(
            canvas = canvas,
            path = segmentPath,
            shader = shader,
            masterAlpha = masterAlpha,
            glowFactor = glowFactor,
            widthScale = 0.78f,
            specularAlpha = 0.52f
        )

        // 3. Two staggered concentric expanding energy ripples around the punch-hole
        val localPhase = animPhase - kotlin.math.floor(animPhase)
        val maxExpandX = min(w * 0.34f, dpToPx(120f * scale))
        val maxExpandY = min(h * 0.085f, dpToPx(42f * scale))

        for (i in 0 until 2) {
            val rippleP = (localPhase + i * 0.5f) % 1f
            val ease = 1f - (1f - rippleP) * (1f - rippleP)
            val rx = pillHalfW + maxExpandX * ease
            val ry = pillHalfH + maxExpandY * ease
            val rippleAlpha = (1f - rippleP) * (1f - rippleP) * masterAlpha * 0.88f

            if (rippleAlpha > 0.01f) {
                secondaryMatrix.reset()
                secondaryMatrix.setRotate((-angleDeg + i * 120f) % 360f, cx, punchY)
                shader.setLocalMatrix(secondaryMatrix)

                segmentPath.reset()
                tempRect.set(cx - rx, punchY - ry, cx + rx, punchY + ry)
                segmentPath.addRoundRect(tempRect, ry, ry, Path.Direction.CW)

                drawMultiLayerNeonPath(
                    canvas = canvas,
                    path = segmentPath,
                    shader = shader,
                    masterAlpha = rippleAlpha,
                    glowFactor = glowFactor,
                    widthScale = (0.65f * (1f - 0.45f * rippleP)).coerceAtLeast(0.25f),
                    specularAlpha = 0.20f
                )
            }
        }
    }

    /**
     * Renders a hardware-accelerated 4-pass neon stroke:
     *  - Pass 1: Wide soft bloom halo (3.2x stroke)
     *  - Pass 2: Mid radiant glow (1.9x stroke)
     *  - Pass 3: Core saturated neon tube (1.0x stroke)
     *  - Pass 4: Specular hot-white inner filament (0.34x stroke)
     */
    private fun drawMultiLayerNeonPath(
        canvas: Canvas,
        path: Path,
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
            // Pass 1: Outer atmospheric bloom
            outerHaloPaint.shader = shader
            outerHaloPaint.strokeWidth = baseStroke * (2.6f + 1.1f * glowFactor)
            outerHaloPaint.alpha = (255f * alpha * glowFactor * 0.22f).toInt().coerceIn(0, 255)
            canvas.drawPath(path, outerHaloPaint)

            // Pass 2: Mid radiant aura
            midGlowPaint.shader = shader
            midGlowPaint.strokeWidth = baseStroke * (1.65f + 0.45f * glowFactor)
            midGlowPaint.alpha = (255f * alpha * glowFactor * 0.44f).toInt().coerceIn(0, 255)
            canvas.drawPath(path, midGlowPaint)
        }

        // Pass 3: Crisp core neon band
        corePaint.shader = shader
        corePaint.strokeWidth = baseStroke
        corePaint.alpha = (255f * alpha * 0.96f).toInt().coerceIn(0, 255)
        canvas.drawPath(path, corePaint)

        // Pass 4: Hot specular filament
        if (specularAlpha > 0.01f && baseStroke >= 3f) {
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
