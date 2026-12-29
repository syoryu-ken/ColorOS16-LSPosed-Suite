package io.github.floatdock.render

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import io.github.floatdock.model.DockAction
import io.github.floatdock.model.FloatDockConfig
import io.github.floatdock.model.PieWheelMath
import io.github.floatdock.model.WheelEdge
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Shared hardware-accelerated 6-sector frosted-glass semicircular radial pie wheel.
 *
 * Designed with zero R.* resource lookups so the exact same View renders seamlessly inside
 * SystemUI's edge overlay window and inside the FloatDock App's live interactive sandbox.
 */
class PieWheelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onSectorChanged(sectorIndex: Int, action: DockAction?) {}
        fun onActionCommitted(action: DockAction) {}
        fun onWheelDismissed() {}
    }

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity

    private var config: FloatDockConfig = FloatDockConfig()
    private var edge: WheelEdge = WheelEdge.RIGHT
    private var anchorX: Float = 0f
    private var anchorY: Float = 0f
    private var pointerX: Float = 0f
    private var pointerY: Float = 0f
    private var hasPointer: Boolean = false
    private var active: Boolean = false
    private var highlightedSector: Int = PieWheelMath.SECTOR_NONE
    private var lastCommittedSector: Int = PieWheelMath.SECTOR_NONE

    private var openProgress: Float = 0f
    private var openAnimator: ValueAnimator? = null
    private var commitFlash: Float = 0f
    private var commitAnimator: ValueAnimator? = null

    private val sectorExpand = FloatArray(DockAction.SLOT_COUNT)
    private var lastFrameNanos: Long = 0L

    var listener: Listener? = null

    // Pre-allocated drawing primitives (zero allocation in onDraw for crisp 120Hz rendering)
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val baseGlassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val activeSectorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val activeRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hubFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hubStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val beaconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private val outerRect = RectF()
    private val innerRect = RectF()
    private val sectorPath = Path()
    private val badgeRect = RectF()

    init {
        isClickable = false
        isFocusable = false
        isHapticFeedbackEnabled = true
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun updateConfig(newConfig: FloatDockConfig) {
        config = newConfig.clamped()
        invalidate()
    }

    fun getConfig(): FloatDockConfig = config

    fun isWheelActive(): Boolean = active || openProgress > 0.001f

    fun getHighlightedSector(): Int = highlightedSector

    fun getWheelRadiusPx(): Float = dp(config.wheelRadiusDp.toFloat())

    fun getDeadZoneRadiusPx(): Float = getWheelRadiusPx() * PieWheelMath.DEAD_ZONE_RATIO

    /**
     * Starts a radial wheel gesture anchored at the screen/container edge around ([rawAnchorX], [rawAnchorY]).
     */
    fun beginGesture(
        wheelEdge: WheelEdge,
        rawAnchorX: Float,
        rawAnchorY: Float,
        initialTouchX: Float,
        initialTouchY: Float
    ) {
        openAnimator?.cancel()
        commitAnimator?.cancel()
        commitFlash = 0f
        lastCommittedSector = PieWheelMath.SECTOR_NONE

        edge = wheelEdge
        val radius = getWheelRadiusPx()
        val margin = dp(18f)
        val clampedY = if (height > 0) {
            PieWheelMath.clampAnchorY(rawAnchorY, height.toFloat(), radius, margin)
        } else {
            rawAnchorY
        }
        anchorX = rawAnchorX
        anchorY = clampedY
        pointerX = initialTouchX
        pointerY = initialTouchY
        hasPointer = true
        active = true
        highlightedSector = PieWheelMath.SECTOR_NONE
        sectorExpand.fill(0f)
        lastFrameNanos = System.nanoTime()

        animateOpenProgress(target = 1f, durationMs = 175L)
        updateTouch(initialTouchX, initialTouchY, allowHaptic = false)
        triggerHaptic(isCommit = false)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (active && h > 0) {
            anchorY = PieWheelMath.clampAnchorY(anchorY, h.toFloat(), getWheelRadiusPx(), dp(18f))
            invalidate()
        }
    }

    /**
     * Updates the current pointer position in this View's local coordinate space.
     */
    fun updateTouch(localX: Float, localY: Float, allowHaptic: Boolean = true) {
        if (!active) return
        pointerX = localX
        pointerY = localY
        hasPointer = true

        val hit = PieWheelMath.hitTest(
            edge = edge,
            anchorX = anchorX,
            anchorY = anchorY,
            touchX = localX,
            touchY = localY,
            deadZoneRadius = getDeadZoneRadiusPx(),
            sectorCount = DockAction.SLOT_COUNT
        )

        if (hit.sectorIndex != highlightedSector) {
            highlightedSector = hit.sectorIndex
            if (allowHaptic) {
                triggerHaptic(isCommit = false)
            }
            val action = config.slots.getOrNull(highlightedSector)
            listener?.onSectorChanged(highlightedSector, action)
        }
        invalidate()
    }

    /**
     * Completes or cancels the current radial wheel gesture and smoothly collapses the wheel.
     * Returns the triggered [DockAction] if [commit] is true and a valid sector was highlighted.
     */
    fun endGesture(commit: Boolean): DockAction? {
        if (!active) return null
        active = false
        hasPointer = false

        val chosenIdx = if (commit) highlightedSector else PieWheelMath.SECTOR_NONE
        val chosenAction = if (chosenIdx in 0 until DockAction.SLOT_COUNT) {
            config.slots[chosenIdx]
        } else {
            null
        }

        if (chosenAction != null) {
            lastCommittedSector = chosenIdx
            triggerHaptic(isCommit = true)
            startCommitFlash()
            listener?.onActionCommitted(chosenAction)
        } else {
            highlightedSector = PieWheelMath.SECTOR_NONE
        }

        animateOpenProgress(
            target = 0f,
            durationMs = if (chosenAction != null) 155L else 120L,
            onEnd = {
                highlightedSector = PieWheelMath.SECTOR_NONE
                lastCommittedSector = PieWheelMath.SECTOR_NONE
                listener?.onWheelDismissed()
            }
        )
        invalidate()
        return chosenAction
    }

    /**
     * Immediately resets all animation state without triggering callbacks.
     */
    fun forceReset() {
        openAnimator?.cancel()
        commitAnimator?.cancel()
        active = false
        hasPointer = false
        openProgress = 0f
        commitFlash = 0f
        highlightedSector = PieWheelMath.SECTOR_NONE
        lastCommittedSector = PieWheelMath.SECTOR_NONE
        sectorExpand.fill(0f)
        invalidate()
    }

    private fun animateOpenProgress(
        target: Float,
        durationMs: Long,
        onEnd: (() -> Unit)? = null
    ) {
        openAnimator?.cancel()
        openAnimator = ValueAnimator.ofFloat(openProgress, target).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                openProgress = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        onEnd?.invoke()
                    }
                }
            })
            start()
        }
    }

    private fun startCommitFlash() {
        commitAnimator?.cancel()
        commitFlash = 1f
        commitAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 150L
            addUpdateListener {
                commitFlash = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun triggerHaptic(isCommit: Boolean) {
        if (!config.hapticEnabled) return
        val constant = if (isCommit) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                HapticFeedbackConstants.TEXT_HANDLE_MOVE
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
        }
        @Suppress("DEPRECATION")
        performHapticFeedback(
            constant,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }

    private fun resolveDarkTheme(): Boolean {
        val uiNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return config.glassStyle.resolveDark(uiNight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (openProgress <= 0.004f) return

        val now = System.nanoTime()
        val dtSec = if (lastFrameNanos > 0L) {
            ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        } else {
            0.016f
        }
        lastFrameNanos = now

        val isDark = resolveDarkTheme()
        val fullOuterR = getWheelRadiusPx()
        val scale = 0.70f + 0.30f * openProgress
        val outerR = fullOuterR * scale
        val innerR = outerR * PieWheelMath.DEAD_ZONE_RATIO
        val alphaFactor = openProgress.coerceIn(0f, 1f)

        val focusSector = if (active) highlightedSector else lastCommittedSector

        // Smoothly interpolate each sector's expansion factor (0f..1f)
        var stillAnimatingSectors = false
        val lerpStep = (dtSec * 22f).coerceIn(0f, 1f)
        for (i in 0 until DockAction.SLOT_COUNT) {
            val target = if (i == focusSector) 1f else 0f
            val diff = target - sectorExpand[i]
            if (kotlin.math.abs(diff) > 0.008f) {
                sectorExpand[i] += diff * lerpStep
                stillAnimatingSectors = true
            } else {
                sectorExpand[i] = target
            }
        }

        val cx = anchorX
        val cy = anchorY
        val baseStartAngle = if (edge == WheelEdge.LEFT) -90f else 90f

        // 1. Soft radial ambient shadow halo (hardware-accelerated without software shadow layer)
        val haloR = outerR + dp(26f)
        val haloColorCenter = if (isDark) {
            withAlpha(0xFF020617.toInt(), (0.58f * alphaFactor))
        } else {
            withAlpha(0xFF0F172A.toInt(), (0.22f * alphaFactor))
        }
        haloPaint.shader = RadialGradient(
            cx,
            cy,
            haloR.coerceAtLeast(1f),
            intArrayOf(haloColorCenter, Color.TRANSPARENT),
            floatArrayOf(0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        outerRect.set(cx - haloR, cy - haloR, cx + haloR, cy + haloR)
        canvas.drawArc(outerRect, baseStartAngle, 180f, true, haloPaint)

        // 2. Frosted translucent semicircular glass body
        val glassCenterColor = if (isDark) {
            withAlpha(0xFF1A2233.toInt(), 0.88f * alphaFactor)
        } else {
            withAlpha(0xFFF8FAFE.toInt(), 0.90f * alphaFactor)
        }
        val glassEdgeColor = if (isDark) {
            withAlpha(0xFF0E1420.toInt(), 0.82f * alphaFactor)
        } else {
            withAlpha(0xFFE5EDF9.toInt(), 0.86f * alphaFactor)
        }
        baseGlassPaint.shader = RadialGradient(
            cx,
            cy,
            outerR.coerceAtLeast(1f),
            glassCenterColor,
            glassEdgeColor,
            Shader.TileMode.CLAMP
        )
        buildAnnulusSectorPath(sectorPath, cx, cy, innerR, outerR, baseStartAngle, 180f)
        canvas.drawPath(sectorPath, baseGlassPaint)

        // Subtle glass top-to-bottom specular sheen
        sheenPaint.shader = LinearGradient(
            cx,
            cy - outerR,
            cx,
            cy + outerR,
            intArrayOf(
                withAlpha(Color.WHITE, (if (isDark) 0.14f else 0.55f) * alphaFactor),
                Color.TRANSPARENT,
                withAlpha(if (isDark) 0xFF38BDF8.toInt() else 0xFF2563EB.toInt(), 0.08f * alphaFactor)
            ),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(sectorPath, sheenPaint)

        // 3. Draw sector separators
        dividerPaint.strokeWidth = dp(1f)
        dividerPaint.color = if (isDark) {
            withAlpha(Color.WHITE, 0.14f * alphaFactor)
        } else {
            withAlpha(0xFF0F172A.toInt(), 0.11f * alphaFactor)
        }
        val sweep = PieWheelMath.TOTAL_SWEEP_DEG / DockAction.SLOT_COUNT
        for (i in 1 until DockAction.SLOT_COUNT) {
            val angle = baseStartAngle + i * sweep
            val (x1, y1) = PieWheelMath.pointOnCircle(cx, cy, innerR + dp(2f), angle)
            val (x2, y2) = PieWheelMath.pointOnCircle(cx, cy, outerR - dp(1f), angle)
            canvas.drawLine(x1, y1, x2, y2, dividerPaint)
        }

        // 4. Outer glass hairline rim
        rimPaint.strokeWidth = dp(1.2f)
        rimPaint.color = if (isDark) {
            withAlpha(Color.WHITE, 0.26f * alphaFactor)
        } else {
            withAlpha(0xFF0F172A.toInt(), 0.16f * alphaFactor)
        }
        outerRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        canvas.drawArc(outerRect, baseStartAngle, 180f, false, rimPaint)

        // 5. Highlighted sector luminous frosted wedge + pop-out animation
        val maxPopOut = dp(10f)
        for (i in 0 until DockAction.SLOT_COUNT) {
            val expand = sectorExpand[i]
            if (expand <= 0.01f) continue

            val arc = PieWheelMath.sectorArc(edge, i, DockAction.SLOT_COUNT)
            val sectorOuter = outerR + maxPopOut * expand
            val sectorInner = innerR - dp(1f) * expand

            val boost = if (i == lastCommittedSector) commitFlash * 0.18f else 0f
            val innerAccent = if (isDark) {
                withAlpha(0xFF2563EB.toInt(), (0.86f + boost).coerceAtMost(1f) * expand * alphaFactor)
            } else {
                withAlpha(0xFF2563EB.toInt(), (0.88f + boost).coerceAtMost(1f) * expand * alphaFactor)
            }
            val outerAccent = if (isDark) {
                withAlpha(0xFF38BDF8.toInt(), (0.94f + boost).coerceAtMost(1f) * expand * alphaFactor)
            } else {
                withAlpha(0xFF0EA5E9.toInt(), (0.95f + boost).coerceAtMost(1f) * expand * alphaFactor)
            }

            activeSectorPaint.shader = RadialGradient(
                cx,
                cy,
                sectorOuter.coerceAtLeast(1f),
                intArrayOf(innerAccent, outerAccent),
                floatArrayOf(0.28f, 1f),
                Shader.TileMode.CLAMP
            )
            buildAnnulusSectorPath(
                sectorPath,
                cx,
                cy,
                sectorInner,
                sectorOuter,
                arc.startAngleDeg,
                arc.sweepAngleDeg
            )
            canvas.drawPath(sectorPath, activeSectorPaint)

            // Luminous crisp rim arc along highlighted sector's outer edge
            activeRimPaint.strokeWidth = dp(2.4f)
            activeRimPaint.color = withAlpha(Color.WHITE, 0.85f * expand * alphaFactor)
            outerRect.set(cx - sectorOuter, cy - sectorOuter, cx + sectorOuter, cy + sectorOuter)
            canvas.drawArc(outerRect, arc.startAngleDeg + 1f, arc.sweepAngleDeg - 2f, false, activeRimPaint)
        }

        // 6. Icons & concise Chinese labels inside all 6 sectors
        val iconSizeBase = (outerR * 0.145f).coerceIn(dp(16f), dp(25f))
        val textSizePx = (outerR * 0.072f).coerceIn(sp(9.5f), sp(12f))
        labelPaint.textSize = textSizePx
        val labelOffsetY = iconSizeBase * 0.64f + textSizePx * 0.65f

        for (i in 0 until DockAction.SLOT_COUNT) {
            val action = config.slots[i]
            val expand = sectorExpand[i]
            val arc = PieWheelMath.sectorArc(edge, i, DockAction.SLOT_COUNT)
            val contentR = innerR + (outerR - innerR) * 0.56f + maxPopOut * 0.62f * expand
            val (ix, iy) = PieWheelMath.pointOnCircle(cx, cy, contentR, arc.midAngleDeg)

            val iconCenterY = iy - textSizePx * 0.42f
            val itemColor = if (expand > 0.35f) {
                withAlpha(Color.WHITE, alphaFactor)
            } else if (isDark) {
                withAlpha(0xFFE6EEF9.toInt(), 0.90f * alphaFactor)
            } else {
                withAlpha(0xFF1E293B.toInt(), 0.90f * alphaFactor)
            }

            ActionIconRenderer.drawActionIcon(
                canvas = canvas,
                action = action,
                cx = ix,
                cy = iconCenterY,
                sizePx = iconSizeBase * (1f + 0.14f * expand),
                color = itemColor
            )

            labelPaint.color = if (expand > 0.35f) {
                withAlpha(Color.WHITE, alphaFactor)
            } else if (isDark) {
                withAlpha(0xFFCBD5E1.toInt(), 0.88f * alphaFactor)
            } else {
                withAlpha(0xFF334155.toInt(), 0.88f * alphaFactor)
            }
            canvas.drawText(action.shortLabel, ix, iconCenterY + labelOffsetY, labelPaint)
        }

        // 7. Subtle pointer guidance beam + beacon dot when dragging
        if (hasPointer && active) {
            drawPointerGuidance(canvas, cx, cy, innerR, outerR, isDark, alphaFactor)
        }

        // 8. Inner dead-zone cancel hub
        val inDeadZone = active && highlightedSector == PieWheelMath.SECTOR_NONE
        hubFillPaint.color = when {
            inDeadZone && isDark -> withAlpha(0xFF3B1D2A.toInt(), 0.92f * alphaFactor)
            inDeadZone && !isDark -> withAlpha(0xFFFEE2E2.toInt(), 0.94f * alphaFactor)
            isDark -> withAlpha(0xFF121826.toInt(), 0.92f * alphaFactor)
            else -> withAlpha(0xFFF1F5F9.toInt(), 0.95f * alphaFactor)
        }
        innerRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR)
        canvas.drawArc(innerRect, baseStartAngle, 180f, true, hubFillPaint)

        hubStrokePaint.strokeWidth = dp(1.4f)
        hubStrokePaint.color = when {
            inDeadZone -> withAlpha(0xFFFB7185.toInt(), 0.88f * alphaFactor)
            focusSector != PieWheelMath.SECTOR_NONE -> withAlpha(0xFF38BDF8.toInt(), 0.82f * alphaFactor)
            isDark -> withAlpha(Color.WHITE, 0.22f * alphaFactor)
            else -> withAlpha(0xFF0F172A.toInt(), 0.16f * alphaFactor)
        }
        canvas.drawArc(innerRect, baseStartAngle, 180f, false, hubStrokePaint)

        // Cancel "×" mark positioned comfortably inside the hub semicircle
        val hubIconOffset = innerR * 0.44f
        val hubIconX = if (edge == WheelEdge.LEFT) cx + hubIconOffset else cx - hubIconOffset
        val hubIconColor = when {
            inDeadZone && isDark -> withAlpha(0xFFFDA4AF.toInt(), alphaFactor)
            inDeadZone && !isDark -> withAlpha(0xFFBE123C.toInt(), alphaFactor)
            isDark -> withAlpha(0xFF94A3B8.toInt(), 0.82f * alphaFactor)
            else -> withAlpha(0xFF64748B.toInt(), 0.82f * alphaFactor)
        }
        ActionIconRenderer.drawCancelIcon(
            canvas = canvas,
            cx = hubIconX,
            cy = cy,
            sizePx = (innerR * 0.44f).coerceIn(dp(12f), dp(20f)),
            color = hubIconColor
        )

        // 9. Floating frosted action title pill above the wheel (always unobstructed by thumb!)
        drawActionPreviewBadge(canvas, cx, cy, outerR, focusSector, inDeadZone, isDark, alphaFactor)

        if (stillAnimatingSectors) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawPointerGuidance(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        isDark: Boolean,
        alphaFactor: Float
    ) {
        val dx = pointerX - cx
        val dy = pointerY - cy
        val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist < dp(4f)) return

        val clampedDist = min(dist, outerR + dp(6f))
        val ux = dx / dist
        val uy = dy / dist

        // Keep beam on the visible semicircle side
        val inwardUx = if (edge == WheelEdge.LEFT) max(0f, ux) else min(0f, ux)
        val dotX = cx + inwardUx * clampedDist
        val dotY = cy + uy * clampedDist

        if (dist >= innerR) {
            beamPaint.strokeWidth = dp(2.2f)
            beamPaint.color = withAlpha(
                if (isDark) 0xFF7DD3FC.toInt() else 0xFF2563EB.toInt(),
                0.42f * alphaFactor
            )
            canvas.drawLine(
                cx + inwardUx * innerR,
                cy + uy * innerR,
                dotX,
                dotY,
                beamPaint
            )
        }

        beaconPaint.color = withAlpha(Color.WHITE, 0.90f * alphaFactor)
        canvas.drawCircle(dotX, dotY, dp(4.5f), beaconPaint)
    }

    private fun drawActionPreviewBadge(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        outerR: Float,
        focusSector: Int,
        inDeadZone: Boolean,
        isDark: Boolean,
        alphaFactor: Float
    ) {
        val text = when {
            focusSector in 0 until DockAction.SLOT_COUNT -> config.slots[focusSector].title
            inDeadZone -> "松手取消"
            else -> return
        }

        badgeTextPaint.textSize = sp(13f)
        val textW = badgeTextPaint.measureText(text)
        val padH = dp(14f)
        val badgeW = textW + padH * 2f
        val badgeH = dp(32f)

        // Place badge cleanly inward from the edge and slightly above the wheel's top rim (or below if tight)
        val inwardOffset = outerR * 0.56f
        val desiredCenterX = if (edge == WheelEdge.LEFT) {
            cx + inwardOffset
        } else {
            cx - inwardOffset
        }
        val minCenterX = badgeW * 0.5f + dp(12f)
        val maxCenterX = (width.toFloat() - badgeW * 0.5f - dp(12f)).coerceAtLeast(minCenterX)
        val centerX = desiredCenterX.coerceIn(minCenterX, maxCenterX)

        val aboveY = cy - outerR - dp(26f)
        val belowY = cy + outerR + dp(26f)
        val centerY = if (aboveY - badgeH * 0.5f >= dp(10f)) {
            aboveY
        } else if (height > 0 && belowY + badgeH * 0.5f <= height - dp(10f)) {
            belowY
        } else {
            dp(26f)
        }

        badgeRect.set(
            centerX - badgeW * 0.5f,
            centerY - badgeH * 0.5f,
            centerX + badgeW * 0.5f,
            centerY + badgeH * 0.5f
        )

        badgeBgPaint.color = when {
            inDeadZone && isDark -> withAlpha(0xFF3F1D2B.toInt(), 0.92f * alphaFactor)
            inDeadZone && !isDark -> withAlpha(0xFFFFF1F2.toInt(), 0.95f * alphaFactor)
            isDark -> withAlpha(0xFF0F172A.toInt(), 0.90f * alphaFactor)
            else -> withAlpha(0xFFFFFFFF.toInt(), 0.94f * alphaFactor)
        }
        badgeBorderPaint.strokeWidth = dp(1f)
        badgeBorderPaint.color = when {
            inDeadZone -> withAlpha(0xFFFB7185.toInt(), 0.65f * alphaFactor)
            isDark -> withAlpha(0xFF38BDF8.toInt(), 0.55f * alphaFactor)
            else -> withAlpha(0xFF2563EB.toInt(), 0.35f * alphaFactor)
        }

        val cornerR = badgeH * 0.5f
        canvas.drawRoundRect(badgeRect, cornerR, cornerR, badgeBgPaint)
        canvas.drawRoundRect(badgeRect, cornerR, cornerR, badgeBorderPaint)

        badgeTextPaint.color = when {
            inDeadZone && isDark -> withAlpha(0xFFFDA4AF.toInt(), alphaFactor)
            inDeadZone && !isDark -> withAlpha(0xFFBE123C.toInt(), alphaFactor)
            isDark -> withAlpha(0xFFF8FAFC.toInt(), alphaFactor)
            else -> withAlpha(0xFF0F172A.toInt(), alphaFactor)
        }
        val fm = badgeTextPaint.fontMetrics
        val baseline = centerY - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(text, centerX, baseline, badgeTextPaint)
    }

    private fun buildAnnulusSectorPath(
        path: Path,
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        startAngleDeg: Float,
        sweepAngleDeg: Float
    ) {
        path.reset()
        outerRect.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        innerRect.set(cx - innerR, cy - innerR, cx + innerR, cy + innerR)

        val startRad = Math.toRadians(startAngleDeg.toDouble())
        val endRad = Math.toRadians((startAngleDeg + sweepAngleDeg).toDouble())

        path.moveTo(
            cx + (cos(startRad) * outerR).toFloat(),
            cy + (sin(startRad) * outerR).toFloat()
        )
        path.arcTo(outerRect, startAngleDeg, sweepAngleDeg, false)
        path.lineTo(
            cx + (cos(endRad) * innerR).toFloat(),
            cy + (sin(endRad) * innerR).toFloat()
        )
        path.arcTo(innerRect, startAngleDeg + sweepAngleDeg, -sweepAngleDeg, false)
        path.close()
    }

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val a = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun dp(value: Float): Float = value * density

    private fun sp(value: Float): Float = value * scaledDensity
}
