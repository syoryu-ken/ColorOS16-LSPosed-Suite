package io.github.liquidnav.render

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import io.github.liquidnav.model.LiquidNavConfig
import io.github.liquidnav.model.MusicWaveMath
import io.github.liquidnav.model.OledBurnInCalculator
import io.github.liquidnav.model.PillColorMath
import io.github.liquidnav.model.PillGeometry
import io.github.liquidnav.model.PillRect
import io.github.liquidnav.model.PillStyle
import io.github.liquidnav.model.StylePalette
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Shared high-precision gesture pill Drawable rendered identically inside both:
 * 1) SystemUI's NavigationHandle / OplusNavigationHandle via LSPosed hooks
 * 2) LiquidNavView inside the Module Manager's interactive live preview
 *
 * Uses reusable Paints, RectFs, and Matrix-translated LinearGradients to ensure zero
 * per-frame allocations and 100% hardware-accelerated drawing.
 */
class LiquidPillDrawable(
    private var density: Float = 3f
) : Drawable() {

    companion object {
        private const val FLOW_CYCLE_MS = 4400f
        private const val MUSIC_MORPH_IN_MS = 420f
        private const val MUSIC_MORPH_OUT_MS = 480f
        private const val TOUCH_GLOW_DURATION_MS = 520L
        private const val MUSIC_PHASE_RAD_PER_SEC = 4.6f
    }

    var config: LiquidNavConfig = LiquidNavConfig.DEFAULT
        set(value) {
            val clean = value.sanitized()
            if (field != clean) {
                field = clean
                shaderDirty = true
                invalidateSelf()
            }
        }

    var darkIntensity: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (kotlin.math.abs(field - clamped) > 0.002f) {
                field = clamped
                shaderDirty = true
                invalidateSelf()
            }
        }

    var isMusicActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                lastStepUptimeMs = SystemClock.uptimeMillis()
                invalidateSelf()
            }
        }

    /**
     * Only enabled in the in-app preview so users can visualize Stealth / 0% opacity bounds.
     * Always false in SystemUI so stealth mode is genuinely 100% invisible.
     */
    var showStealthPreviewGuide: Boolean = false

    var horizontalMarginDp: Float = 8f

    // Reusable drawing primitives (no allocations in draw())
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val touchSpotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val stealthGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private val workRect = RectF()
    private val glowRect = RectF()
    private val barRect = RectF()
    private val shaderMatrix = Matrix()

    private var cachedShader: LinearGradient? = null
    private var cachedPalette: StylePalette = PillColorMath.resolveStylePalette(config.style, darkIntensity)
    private var cachedShaderWidth: Float = -1f
    private var cachedShaderLeft: Float = -1f
    private var shaderDirty: Boolean = true

    // Animation state
    private var lastStepUptimeMs: Long = 0L
    private var flowProgress: Float = 0f
    private var musicMorph: Float = 0f
    private var musicPhaseRad: Float = 0f

    private var touchGlowStartMs: Long = 0L
    private var touchNormX: Float = 0.5f

    private var externalAlpha: Int = 255

    fun setDensity(newDensity: Float) {
        val safe = newDensity.coerceAtLeast(0.5f)
        if (kotlin.math.abs(density - safe) > 0.01f) {
            density = safe
            shaderDirty = true
        }
    }

    fun triggerTouchGlow(normalizedX: Float = 0.5f) {
        if (!config.touchGlowEnabled || !config.enabled || config.isEffectivelyInvisible()) return
        touchNormX = normalizedX.coerceIn(0.05f, 0.95f)
        touchGlowStartMs = SystemClock.uptimeMillis()
        lastStepUptimeMs = touchGlowStartMs
        invalidateSelf()
    }

    fun resetAnimationClock() {
        lastStepUptimeMs = SystemClock.uptimeMillis()
    }

    /**
     * Advances internal animation timers cleanly using real elapsed uptime.
     * Call before drawing when animating.
     */
    fun stepAnimation(nowUptimeMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (lastStepUptimeMs == 0L) {
            lastStepUptimeMs = nowUptimeMs
        }
        val dtMs = (nowUptimeMs - lastStepUptimeMs).coerceIn(0L, 64L)
        lastStepUptimeMs = nowUptimeMs

        if (!config.enabled || config.isEffectivelyInvisible()) {
            musicMorph = 0f
            return false
        }

        val dtFloat = dtMs.toFloat()
        val palette = resolveCachedPalette()

        val wantMusic = config.musicRhythmEnabled && isMusicActive
        if (wantMusic) {
            if (musicMorph < 1f) {
                musicMorph = (musicMorph + dtFloat / MUSIC_MORPH_IN_MS).coerceAtMost(1f)
            }
        } else {
            if (musicMorph > 0f) {
                musicMorph = (musicMorph - dtFloat / MUSIC_MORPH_OUT_MS).coerceAtLeast(0f)
            }
        }

        if (musicMorph > 0.001f) {
            musicPhaseRad += (dtFloat / 1000f) * MUSIC_PHASE_RAD_PER_SEC
            if (musicPhaseRad > 6283f) musicPhaseRad -= 6283f
        }

        if (palette.animatedFlow || musicMorph > 0.001f) {
            flowProgress = (flowProgress + dtFloat / FLOW_CYCLE_MS) % 1f
        }

        return needsContinuousAnimation(screenInteractive = true, nowUptimeMs = nowUptimeMs)
    }

    fun isTouchGlowActive(nowUptimeMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (!config.touchGlowEnabled || touchGlowStartMs <= 0L) return false
        val elapsed = nowUptimeMs - touchGlowStartMs
        return elapsed in 0L..TOUCH_GLOW_DURATION_MS
    }

    fun needsContinuousAnimation(
        screenInteractive: Boolean,
        nowUptimeMs: Long = SystemClock.uptimeMillis()
    ): Boolean {
        if (!screenInteractive || !config.enabled || config.isEffectivelyInvisible()) {
            return false
        }
        val palette = resolveCachedPalette()
        if (palette.animatedFlow) return true
        if ((config.musicRhythmEnabled && isMusicActive) || musicMorph > 0.001f) return true
        if (isTouchGlowActive(nowUptimeMs)) return true
        return false
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        shaderDirty = true
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        val nowUptime = SystemClock.uptimeMillis()
        val shift = OledBurnInCalculator.computeShift(
            nowMs = System.currentTimeMillis(),
            enabled = config.oledBurnInProtection
        )
        val pill = PillGeometry.computeBounds(
            viewWidthPx = b.width().toFloat(),
            viewHeightPx = b.height().toFloat(),
            density = density,
            config = config,
            shift = shift,
            horizontalMarginDp = horizontalMarginDp
        )

        val alphaFraction = PillColorMath.effectiveAlphaFraction(config) * (externalAlpha / 255f)
        if (alphaFraction <= 0.001f) {
            if (showStealthPreviewGuide) {
                drawStealthPreviewGuide(canvas, b, pill)
            }
            return
        }

        val palette = resolveCachedPalette()
        val shader = ensureShader(palette, b.left + pill.left, pill.width)

        // Translate linear gradient seamlessly for flowing styles or active music rhythm
        if (palette.animatedFlow || musicMorph > 0.001f) {
            val span = max(pill.width, 1f)
            shaderMatrix.setTranslate(flowProgress * span * 2f, 0f)
            shader.setLocalMatrix(shaderMatrix)
        } else {
            shaderMatrix.reset()
            shader.setLocalMatrix(shaderMatrix)
        }

        val offsetLeft = b.left.toFloat()
        val offsetTop = b.top.toFloat()

        // Layer 1: Subtle ambient luminous bloom for vivid styles (hardware accelerated concentric layers)
        if (config.style != PillStyle.AUTO || musicMorph > 0.05f) {
            drawAmbientGlow(canvas, offsetLeft, offsetTop, pill, palette, alphaFraction)
        }

        // Layer 2: Touch glow ripple halo
        if (isTouchGlowActive(nowUptime)) {
            val t = ((nowUptime - touchGlowStartMs).toFloat() / TOUCH_GLOW_DURATION_MS).coerceIn(0f, 1f)
            drawTouchGlow(canvas, offsetLeft, offsetTop, pill, palette, alphaFraction, t)
        }

        // Layer 3: Base pill capsule (fades smoothly while morphing into music wave)
        val staticPillAlpha = (alphaFraction * (1f - musicMorph * 0.74f)).coerceIn(0f, 1f)
        if (staticPillAlpha > 0.01f) {
            drawCorePill(canvas, offsetLeft, offsetTop, pill, shader, palette, staticPillAlpha)
        }

        // Layer 4: Music Rhythm multi-segment luminous wave
        if (musicMorph > 0.01f) {
            drawMusicWave(
                canvas = canvas,
                offsetLeft = offsetLeft,
                offsetTop = offsetTop,
                viewHeight = b.height().toFloat(),
                pill = pill,
                shader = shader,
                palette = palette,
                alphaFraction = alphaFraction
            )
        }
    }

    private fun drawCorePill(
        canvas: Canvas,
        offsetLeft: Float,
        offsetTop: Float,
        pill: PillRect,
        shader: LinearGradient,
        palette: StylePalette,
        alphaFraction: Float
    ) {
        workRect.set(
            offsetLeft + pill.left,
            offsetTop + pill.top,
            offsetLeft + pill.right,
            offsetTop + pill.bottom
        )
        pillPaint.shader = shader
        pillPaint.alpha = (255 * alphaFraction).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(workRect, pill.cornerRadius, pill.cornerRadius, pillPaint)

        // Delicate top glass specular sheen for liquid depth
        if (pill.height >= 3f * (density / 3f) && PillColorMath.alpha(palette.highlightColor) > 0) {
            val insetX = min(pill.cornerRadius * 0.6f, pill.width * 0.08f)
            val sheenHeight = max(1f, pill.height * 0.34f)
            val insetTop = max(0.5f, pill.height * 0.12f)
            glowRect.set(
                workRect.left + insetX,
                workRect.top + insetTop,
                workRect.right - insetX,
                workRect.top + insetTop + sheenHeight
            )
            if (glowRect.width() > 2f) {
                sheenPaint.shader = null
                sheenPaint.color = PillColorMath.scaleAlpha(palette.highlightColor, alphaFraction * 0.75f)
                canvas.drawRoundRect(glowRect, sheenHeight * 0.5f, sheenHeight * 0.5f, sheenPaint)
            }
        }
    }

    private fun drawAmbientGlow(
        canvas: Canvas,
        offsetLeft: Float,
        offsetTop: Float,
        pill: PillRect,
        palette: StylePalette,
        alphaFraction: Float
    ) {
        val baseGlowStrength = if (config.style == PillStyle.AUTO) {
            0.35f * musicMorph
        } else {
            0.28f + 0.22f * musicMorph
        }
        val effective = (baseGlowStrength * alphaFraction).coerceIn(0f, 0.65f)
        if (effective <= 0.01f) return

        glowPaint.shader = null
        val layers = 3
        for (i in layers downTo 1) {
            val spreadX = i * 2.2f * density
            val spreadY = i * 1.4f * density
            val layerAlpha = effective * (1f - (i - 1f) / (layers + 0.6f)) * 0.32f
            glowPaint.color = PillColorMath.scaleAlpha(palette.glowColor, layerAlpha)
            glowRect.set(
                offsetLeft + pill.left - spreadX,
                offsetTop + pill.top - spreadY,
                offsetLeft + pill.right + spreadX,
                offsetTop + pill.bottom + spreadY
            )
            val r = pill.cornerRadius + spreadY
            canvas.drawRoundRect(glowRect, r, r, glowPaint)
        }
    }

    private fun drawTouchGlow(
        canvas: Canvas,
        offsetLeft: Float,
        offsetTop: Float,
        pill: PillRect,
        palette: StylePalette,
        alphaFraction: Float,
        progress: Float
    ) {
        // Cubic ease-out expansion + smooth bell-curve alpha fade
        val easeOut = 1f - (1f - progress).pow(3)
        val intensity = sin(PI * progress).toFloat().coerceIn(0f, 1f) * alphaFraction
        if (intensity <= 0.01f) return

        val expandX = (4f + 20f * easeOut) * density
        val expandY = (2f + 7.5f * easeOut) * density

        glowPaint.shader = null
        // Outer soft halo
        glowPaint.color = PillColorMath.scaleAlpha(palette.glowColor, intensity * 0.42f)
        glowRect.set(
            offsetLeft + pill.left - expandX,
            offsetTop + pill.top - expandY,
            offsetLeft + pill.right + expandX,
            offsetTop + pill.bottom + expandY
        )
        val outerR = pill.cornerRadius + expandY
        canvas.drawRoundRect(glowRect, outerR, outerR, glowPaint)

        // Inner brighter ripple ring
        val innerX = expandX * 0.45f
        val innerY = expandY * 0.48f
        glowPaint.color = PillColorMath.scaleAlpha(palette.glowColor, intensity * 0.58f)
        glowRect.set(
            offsetLeft + pill.left - innerX,
            offsetTop + pill.top - innerY,
            offsetLeft + pill.right + innerX,
            offsetTop + pill.bottom + innerY
        )
        val innerR = pill.cornerRadius + innerY
        canvas.drawRoundRect(glowRect, innerR, innerR, glowPaint)

        // Localized radial highlight around touch coordinate
        val spotX = offsetLeft + pill.left + pill.width * touchNormX
        val spotY = offsetTop + pill.centerY
        val spotRadius = max(14f * density, pill.width * (0.22f + 0.16f * easeOut))
        val brightColor = PillColorMath.withAlpha(0xFFFFFFFF.toInt(), (165 * intensity).toInt())
        val midColor = PillColorMath.scaleAlpha(palette.glowColor, intensity * 0.45f)
        touchSpotPaint.shader = RadialGradient(
            spotX,
            spotY,
            spotRadius,
            intArrayOf(brightColor, midColor, 0x00000000),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        glowRect.set(
            offsetLeft + pill.left - innerX,
            offsetTop + pill.top - innerY,
            offsetLeft + pill.right + innerX,
            offsetTop + pill.bottom + innerY
        )
        canvas.drawRoundRect(glowRect, innerR, innerR, touchSpotPaint)
    }

    private fun drawMusicWave(
        canvas: Canvas,
        offsetLeft: Float,
        offsetTop: Float,
        viewHeight: Float,
        pill: PillRect,
        shader: LinearGradient,
        palette: StylePalette,
        alphaFraction: Float
    ) {
        val segments = MusicWaveMath.DEFAULT_SEGMENTS
        val heights = MusicWaveMath.computeSegmentHeights(
            segmentCount = segments,
            phaseRad = musicPhaseRad,
            sensitivity = config.musicSensitivity,
            morphProgress = musicMorph
        )

        val totalWidth = pill.width
        val slotWidth = totalWidth / segments.toFloat()
        val barWidth = (slotWidth * 0.56f).coerceIn(2f * density, 6f * density)
        val centerY = offsetTop + pill.centerY

        // Bound wave height cleanly inside viewHeight so bars never clip off top/bottom
        val availableAbove = max(2f, pill.centerY - 1.5f)
        val availableBelow = max(2f, viewHeight - pill.centerY - 1.5f)
        val maxHalfHeight = min(
            max(pill.height * 1.45f, 6.2f * density),
            min(availableAbove, availableBelow)
        )
        val minHalfHeight = max(pill.height * 0.36f, 1.4f * density)

        // Subtle luminous wave glow strip behind segments
        glowPaint.shader = null
        glowPaint.color = PillColorMath.scaleAlpha(palette.glowColor, alphaFraction * musicMorph * 0.34f)
        glowRect.set(
            offsetLeft + pill.left - 3f * density,
            centerY - maxHalfHeight * 0.65f,
            offsetLeft + pill.right + 3f * density,
            centerY + maxHalfHeight * 0.65f
        )
        canvas.drawRoundRect(glowRect, maxHalfHeight * 0.65f, maxHalfHeight * 0.65f, glowPaint)

        // Multi-segment luminous rhythm bars using the style's animated gradient shader
        pillPaint.shader = shader
        pillPaint.alpha = (255 * alphaFraction * (0.35f + 0.65f * musicMorph)).toInt().coerceIn(0, 255)
        val barRadius = barWidth * 0.5f

        for (i in 0 until segments) {
            val hNorm = heights[i]
            val halfH = minHalfHeight + (maxHalfHeight - minHalfHeight) * hNorm
            val cx = offsetLeft + pill.left + slotWidth * (i + 0.5f)
            barRect.set(
                cx - barWidth * 0.5f,
                centerY - halfH,
                cx + barWidth * 0.5f,
                centerY + halfH
            )
            canvas.drawRoundRect(barRect, barRadius, barRadius, pillPaint)
        }
    }

    private fun drawStealthPreviewGuide(canvas: Canvas, b: Rect, pill: PillRect) {
        stealthGuidePaint.color = PillColorMath.lerpColor(0x55FFFFFF, 0x55334155, darkIntensity)
        stealthGuidePaint.strokeWidth = 1.4f * density
        stealthGuidePaint.pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
        workRect.set(
            b.left + pill.left,
            b.top + pill.top,
            b.left + pill.right,
            b.top + pill.bottom
        )
        canvas.drawRoundRect(workRect, pill.cornerRadius, pill.cornerRadius, stealthGuidePaint)
    }

    private fun resolveCachedPalette(): StylePalette {
        if (shaderDirty) {
            cachedPalette = PillColorMath.resolveStylePalette(config.style, darkIntensity)
        }
        return cachedPalette
    }

    private fun ensureShader(palette: StylePalette, left: Float, width: Float): LinearGradient {
        val safeWidth = max(width, 4f)
        val existing = cachedShader
        if (!shaderDirty &&
            existing != null &&
            kotlin.math.abs(cachedShaderWidth - safeWidth) < 0.5f &&
            kotlin.math.abs(cachedShaderLeft - left) < 0.5f
        ) {
            return existing
        }
        val colors = if (palette.colors.size >= 2) {
            palette.colors
        } else {
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt())
        }
        val grad = LinearGradient(
            left,
            0f,
            left + safeWidth * 2f,
            0f,
            colors,
            null,
            Shader.TileMode.REPEAT
        )
        cachedShader = grad
        cachedShaderWidth = safeWidth
        cachedShaderLeft = left
        shaderDirty = false
        return grad
    }

    override fun setAlpha(alpha: Int) {
        externalAlpha = alpha.coerceIn(0, 255)
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        pillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
