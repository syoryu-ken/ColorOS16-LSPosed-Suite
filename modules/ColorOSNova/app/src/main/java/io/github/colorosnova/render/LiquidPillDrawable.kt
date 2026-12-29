package io.github.colorosnova.render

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
import io.github.colorosnova.model.liquidnav.LiquidNavConfig
import io.github.colorosnova.model.liquidnav.MusicWaveMath
import io.github.colorosnova.model.liquidnav.MutablePillRect
import io.github.colorosnova.model.liquidnav.OledBurnInCalculator
import io.github.colorosnova.model.liquidnav.PillColorMath
import io.github.colorosnova.model.liquidnav.PillGeometry
import io.github.colorosnova.model.liquidnav.PillStyle
import io.github.colorosnova.model.liquidnav.StylePalette
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

class LiquidPillDrawable(
    private var density: Float = 3f
) : Drawable() {

    companion object {
        private const val FLOW_CYCLE_MS = 4400f
        private const val MUSIC_MORPH_IN_MS = 420f
        private const val MUSIC_MORPH_OUT_MS = 480f
        private const val TOUCH_GLOW_DURATION_MS = 520L
        private const val MUSIC_PHASE_RAD_PER_SEC = 4.6f
        private const val FLOW_IDLE_HIBERNATE_MS = 10_000L
        private const val OLED_IDLE_DIM_DELAY_MS = 20_000L
        private const val OLED_IDLE_DIM_FACTOR = 0.45f
    }

    var config: LiquidNavConfig = LiquidNavConfig.DEFAULT
        set(value) {
            val clean = value.sanitized()
            if (field != clean) {
                field = clean
                shaderDirty = true
                lastInteractionUptimeMs = SystemClock.uptimeMillis()
                invalidateSelf()
            }
        }

    var darkIntensity: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (abs(field - clamped) > 0.002f) {
                field = clamped
                shaderDirty = true
                lastInteractionUptimeMs = SystemClock.uptimeMillis()
                invalidateSelf()
            }
        }

    var isMusicActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                val now = SystemClock.uptimeMillis()
                lastStepUptimeMs = now
                lastInteractionUptimeMs = now
                invalidateSelf()
            }
        }

    var showStealthPreviewGuide: Boolean = false
    var enablePowerSavingPolicies: Boolean = false
    var isPowerSaveMode: Boolean = false
    var horizontalMarginDp: Float = 8f

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val touchSpotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stealthGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }

    private val workRect = RectF()
    private val glowRect = RectF()
    private val barRect = RectF()
    private val shaderMatrix = Matrix()
    private val touchSpotMatrix = Matrix()

    // Pre-allocated hot-path buffers (zero heap allocation inside draw())
    private val shiftBuf = FloatArray(2)
    private val pillBuf = MutablePillRect()
    private val waveHeightsBuf = FloatArray(MusicWaveMath.DEFAULT_SEGMENTS)

    private var cachedShader: LinearGradient? = null
    private var cachedPalette: StylePalette = PillColorMath.resolveStylePalette(config.style, darkIntensity)
    private var cachedShaderWidth: Float = -1f
    private var cachedShaderLeft: Float = -1f
    private var shaderDirty: Boolean = true
    private var shaderMatrixTranslated: Boolean = false

    // Cached unit RadialGradient for touch glow (scaled/translated via touchSpotMatrix each frame)
    private var cachedTouchSpotShader: RadialGradient? = null
    private var cachedTouchSpotGlowColor: Int = 0

    // Cached DashPathEffect for stealth preview guide
    private var cachedDashEffect: DashPathEffect? = null
    private var cachedDashDensity: Float = -1f

    private var lastStepUptimeMs: Long = 0L
    private var lastInteractionUptimeMs: Long = SystemClock.uptimeMillis()
    private var flowProgress: Float = 0f
    private var musicMorph: Float = 0f
    private var musicPhaseRad: Float = 0f

    private var touchGlowStartMs: Long = 0L
    private var touchNormX: Float = 0.5f

    private var externalAlpha: Int = 255

    fun setDensity(newDensity: Float) {
        val safe = newDensity.coerceAtLeast(0.5f)
        if (abs(density - safe) > 0.01f) {
            density = safe
            shaderDirty = true
        }
    }

    fun triggerTouchGlow(normalizedX: Float = 0.5f) {
        val now = SystemClock.uptimeMillis()
        lastInteractionUptimeMs = now
        if (!config.touchGlowEnabled || !config.enabled || config.isEffectivelyInvisible()) return
        touchNormX = normalizedX.coerceIn(0.05f, 0.95f)
        touchGlowStartMs = now
        lastStepUptimeMs = now
        invalidateSelf()
    }

    fun markActive(nowUptimeMs: Long = SystemClock.uptimeMillis()) {
        lastInteractionUptimeMs = nowUptimeMs
    }

    fun resetAnimationClock() {
        val now = SystemClock.uptimeMillis()
        lastStepUptimeMs = now
        lastInteractionUptimeMs = now
    }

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
            lastInteractionUptimeMs = nowUptimeMs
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

        val flowAllowed = shouldAnimateFlowNow(palette, nowUptimeMs)
        if (flowAllowed || musicMorph > 0.001f) {
            flowProgress = (flowProgress + dtFloat / FLOW_CYCLE_MS) % 1f
        }

        return needsContinuousAnimation(screenInteractive = true, nowUptimeMs = nowUptimeMs)
    }

    fun isTouchGlowActive(nowUptimeMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (!config.touchGlowEnabled || touchGlowStartMs <= 0L) return false
        val elapsed = nowUptimeMs - touchGlowStartMs
        return elapsed in 0L..TOUCH_GLOW_DURATION_MS
    }

    private fun shouldAnimateFlowNow(palette: StylePalette, nowUptimeMs: Long): Boolean {
        if (!palette.animatedFlow) return false
        if (!enablePowerSavingPolicies) return true
        if (isPowerSaveMode) return false
        val idleMs = nowUptimeMs - lastInteractionUptimeMs
        return idleMs < FLOW_IDLE_HIBERNATE_MS
    }

    fun needsContinuousAnimation(
        screenInteractive: Boolean,
        nowUptimeMs: Long = SystemClock.uptimeMillis()
    ): Boolean {
        if (!screenInteractive || !config.enabled || config.isEffectivelyInvisible()) {
            return false
        }
        val palette = resolveCachedPalette()
        if (shouldAnimateFlowNow(palette, nowUptimeMs)) return true
        if ((config.musicRhythmEnabled && isMusicActive) || musicMorph > 0.001f) return true
        if (isTouchGlowActive(nowUptimeMs)) return true
        return false
    }

    fun isOledIdleDimmed(nowUptimeMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (!enablePowerSavingPolicies || !config.oledBurnInProtection) return false
        if (isMusicActive || musicMorph > 0.01f || isTouchGlowActive(nowUptimeMs)) return false
        return (nowUptimeMs - lastInteractionUptimeMs) >= OLED_IDLE_DIM_DELAY_MS
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        shaderDirty = true
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        val nowUptime = SystemClock.uptimeMillis()
        OledBurnInCalculator.computeShiftInto(
            nowMs = System.currentTimeMillis(),
            enabled = config.oledBurnInProtection,
            outXy = shiftBuf
        )
        PillGeometry.computeBoundsInto(
            viewWidthPx = b.width().toFloat(),
            viewHeightPx = b.height().toFloat(),
            density = density,
            config = config,
            shiftDxPx = shiftBuf[0],
            shiftDyPx = shiftBuf[1],
            horizontalMarginDp = horizontalMarginDp,
            out = pillBuf
        )

        val idleDimFactor = if (isOledIdleDimmed(nowUptime)) OLED_IDLE_DIM_FACTOR else 1f
        val alphaFraction = PillColorMath.effectiveAlphaFraction(config) *
            (externalAlpha / 255f) *
            idleDimFactor
        if (alphaFraction <= 0.001f) {
            if (showStealthPreviewGuide) {
                drawStealthPreviewGuide(canvas, b, pillBuf)
            }
            return
        }

        val palette = resolveCachedPalette()
        val shader = ensureShader(palette, b.left + pillBuf.left, pillBuf.width)

        val needsDynamicMatrix = shouldAnimateFlowNow(palette, nowUptime) || musicMorph > 0.001f
        if (needsDynamicMatrix) {
            val span = max(pillBuf.width, 1f)
            shaderMatrix.setTranslate(flowProgress * span * 2f, 0f)
            shader.setLocalMatrix(shaderMatrix)
            shaderMatrixTranslated = true
        } else if (shaderMatrixTranslated) {
            shaderMatrix.reset()
            shader.setLocalMatrix(shaderMatrix)
            shaderMatrixTranslated = false
        }

        val offsetLeft = b.left.toFloat()
        val offsetTop = b.top.toFloat()

        if (config.style != PillStyle.AUTO || musicMorph > 0.05f) {
            drawAmbientGlow(canvas, offsetLeft, offsetTop, pillBuf, palette, alphaFraction)
        }

        if (isTouchGlowActive(nowUptime)) {
            val t = ((nowUptime - touchGlowStartMs).toFloat() / TOUCH_GLOW_DURATION_MS).coerceIn(0f, 1f)
            drawTouchGlow(canvas, offsetLeft, offsetTop, pillBuf, palette, alphaFraction, t)
        }

        val staticPillAlpha = (alphaFraction * (1f - musicMorph * 0.74f)).coerceIn(0f, 1f)
        if (staticPillAlpha > 0.01f) {
            drawCorePill(canvas, offsetLeft, offsetTop, pillBuf, shader, palette, staticPillAlpha)
        }

        if (musicMorph > 0.01f) {
            drawMusicWave(
                canvas = canvas,
                offsetLeft = offsetLeft,
                offsetTop = offsetTop,
                viewHeight = b.height().toFloat(),
                pill = pillBuf,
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
        pill: MutablePillRect,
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
        pill: MutablePillRect,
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

    private fun ensureTouchSpotShader(glowColor: Int): RadialGradient {
        val existing = cachedTouchSpotShader
        if (existing != null && cachedTouchSpotGlowColor == glowColor) {
            return existing
        }
        val brightColor = PillColorMath.withAlpha(0xFFFFFFFF.toInt(), 185)
        val midColor = PillColorMath.scaleAlpha(glowColor, 0.50f)
        val created = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(brightColor, midColor, 0x00000000),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        cachedTouchSpotShader = created
        cachedTouchSpotGlowColor = glowColor
        return created
    }

    private fun drawTouchGlow(
        canvas: Canvas,
        offsetLeft: Float,
        offsetTop: Float,
        pill: MutablePillRect,
        palette: StylePalette,
        alphaFraction: Float,
        progress: Float
    ) {
        val easeOut = 1f - (1f - progress).pow(3)
        val intensity = sin(PI * progress).toFloat().coerceIn(0f, 1f) * alphaFraction
        if (intensity <= 0.01f) return

        val expandX = (4f + 20f * easeOut) * density
        val expandY = (2f + 7.5f * easeOut) * density

        glowPaint.shader = null
        glowPaint.color = PillColorMath.scaleAlpha(palette.glowColor, intensity * 0.42f)
        glowRect.set(
            offsetLeft + pill.left - expandX,
            offsetTop + pill.top - expandY,
            offsetLeft + pill.right + expandX,
            offsetTop + pill.bottom + expandY
        )
        val outerR = pill.cornerRadius + expandY
        canvas.drawRoundRect(glowRect, outerR, outerR, glowPaint)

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

        val spotX = offsetLeft + pill.left + pill.width * touchNormX
        val spotY = offsetTop + pill.centerY
        val spotRadius = max(14f * density, pill.width * (0.22f + 0.16f * easeOut))
        val spotShader = ensureTouchSpotShader(palette.glowColor)
        touchSpotMatrix.setScale(spotRadius, spotRadius)
        touchSpotMatrix.postTranslate(spotX, spotY)
        spotShader.setLocalMatrix(touchSpotMatrix)
        touchSpotPaint.shader = spotShader
        touchSpotPaint.alpha = (255f * intensity).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(glowRect, innerR, innerR, touchSpotPaint)
    }

    private fun drawMusicWave(
        canvas: Canvas,
        offsetLeft: Float,
        offsetTop: Float,
        viewHeight: Float,
        pill: MutablePillRect,
        shader: LinearGradient,
        palette: StylePalette,
        alphaFraction: Float
    ) {
        val segments = waveHeightsBuf.size
        MusicWaveMath.computeSegmentHeightsInto(
            out = waveHeightsBuf,
            phaseRad = musicPhaseRad,
            sensitivity = config.musicSensitivity,
            morphProgress = musicMorph
        )

        val totalWidth = pill.width
        val slotWidth = totalWidth / segments.toFloat()
        val barWidth = (slotWidth * 0.56f).coerceIn(2f * density, 6f * density)
        val centerY = offsetTop + pill.centerY

        val availableAbove = max(2f, pill.centerY - 1.5f)
        val availableBelow = max(2f, viewHeight - pill.centerY - 1.5f)
        val maxHalfHeight = min(
            max(pill.height * 1.45f, 6.2f * density),
            min(availableAbove, availableBelow)
        )
        val minHalfHeight = max(pill.height * 0.36f, 1.4f * density)

        glowPaint.shader = null
        glowPaint.color = PillColorMath.scaleAlpha(palette.glowColor, alphaFraction * musicMorph * 0.34f)
        glowRect.set(
            offsetLeft + pill.left - 3f * density,
            centerY - maxHalfHeight * 0.65f,
            offsetLeft + pill.right + 3f * density,
            centerY + maxHalfHeight * 0.65f
        )
        canvas.drawRoundRect(glowRect, maxHalfHeight * 0.65f, maxHalfHeight * 0.65f, glowPaint)

        pillPaint.shader = shader
        pillPaint.alpha = (255 * alphaFraction * (0.35f + 0.65f * musicMorph)).toInt().coerceIn(0, 255)
        val barRadius = barWidth * 0.5f

        for (i in 0 until segments) {
            val hNorm = waveHeightsBuf[i]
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

    private fun drawStealthPreviewGuide(canvas: Canvas, b: Rect, pill: MutablePillRect) {
        stealthGuidePaint.color = PillColorMath.lerpColor(0x55FFFFFF, 0x55334155, darkIntensity)
        stealthGuidePaint.strokeWidth = 1.4f * density
        if (cachedDashEffect == null || abs(cachedDashDensity - density) > 0.01f) {
            cachedDashEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
            cachedDashDensity = density
            stealthGuidePaint.pathEffect = cachedDashEffect
        }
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
            abs(cachedShaderWidth - safeWidth) < 0.5f &&
            abs(cachedShaderLeft - left) < 0.5f
        ) {
            return existing
        }
        val colors = if (palette.colors.size >= 2) {
            palette.colors
        } else {
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt())
        }
        val grad = LinearGradient(
            left, 0f, left + safeWidth * 2f, 0f,
            colors, null, Shader.TileMode.REPEAT
        )
        cachedShader = grad
        cachedShaderWidth = safeWidth
        cachedShaderLeft = left
        shaderDirty = false
        shaderMatrixTranslated = false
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
