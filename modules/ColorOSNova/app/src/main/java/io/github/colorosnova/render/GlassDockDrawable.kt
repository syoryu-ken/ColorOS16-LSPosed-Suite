package io.github.colorosnova.render

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.glassdock.GlassStyleCalculator
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Hardware-accelerated frosted glassmorphism capsule drawable shared between
 * the ColorOS Launcher Hotseat hook and the in-app Live Preview.
 */
class GlassDockDrawable(
    initialStyle: GlassStyleCalculator.ResolvedGlassStyle,
    private var density: Float,
    hostView: View? = null,
    private val previewScale: Float = 1.0f
) : Drawable() {

    private val hostRef = WeakReference(hostView)
    private var style: GlassStyleCalculator.ResolvedGlassStyle = initialStyle

    private val bodyDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
    }

    private val shadowPaintOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shadowPaintInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val pillRect = RectF()
    private val pillPath = Path()
    private val shadowRectOuter = RectF()
    private val shadowRectInner = RectF()
    private val specularRect = RectF()
    private var cachedRadiusPx: Float = 0f
    private var specularShaderTop: Float = Float.NaN
    private var specularShaderBottom: Float = Float.NaN
    private var lastSpecularColor: Int = 0
    private var drawableAlpha: Int = 255
    private var baseOuterShadowAlpha: Int = 0
    private var baseInnerShadowAlpha: Int = 0

    init {
        applyStyleToDrawable()
    }

    fun updateStyle(
        newStyle: GlassStyleCalculator.ResolvedGlassStyle,
        newDensity: Float = density
    ) {
        style = newStyle
        density = newDensity
        applyStyleToDrawable()
        recomputeGeometry(bounds)
        invalidateSelf()
    }

    fun refreshHostGeometry() {
        recomputeGeometry(bounds)
        invalidateSelf()
    }

    private fun applyStyleToDrawable() {
        val d = density * previewScale
        val strokePx = if (style.strokeWidthDp > 0f) {
            max(1, (style.strokeWidthDp * d).roundToInt())
        } else {
            0
        }

        bodyDrawable.colors = intArrayOf(style.fillTopColorArgb, style.fillBottomColorArgb)
        if (strokePx > 0 && style.strokeAlphaByte > 0) {
            bodyDrawable.setStroke(strokePx, style.strokeColorArgb)
        } else {
            bodyDrawable.setStroke(0, 0)
        }

        val shadowAlpha = GlassStyleCalculator.extractAlpha(style.shadowColorArgb)
        baseOuterShadowAlpha = (shadowAlpha * 0.45f).roundToInt().coerceIn(0, 255)
        baseInnerShadowAlpha = (shadowAlpha * 0.72f).roundToInt().coerceIn(0, 255)
        applyCombinedAlphas()

        lastSpecularColor = style.specularTopColorArgb
        specularShaderTop = Float.NaN
        specularShaderBottom = Float.NaN
    }

    private fun applyCombinedAlphas() {
        val scale = drawableAlpha / 255f
        bodyDrawable.alpha = drawableAlpha
        shadowPaintOuter.color = GlassStyleCalculator.argb(
            (baseOuterShadowAlpha * scale).roundToInt().coerceIn(0, 255),
            0x000000
        )
        shadowPaintInner.color = GlassStyleCalculator.argb(
            (baseInnerShadowAlpha * scale).roundToInt().coerceIn(0, 255),
            0x000000
        )
        specularPaint.alpha = drawableAlpha
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        recomputeGeometry(bounds)
    }

    private fun recomputeGeometry(b: Rect) {
        if (b.isEmpty) {
            pillRect.setEmpty()
            pillPath.reset()
            return
        }

        val d = density * previewScale
        val w = b.width()
        val h = b.height()
        val hMargin = (style.horizontalMarginDp * d).roundToInt().coerceIn(0, w / 4)
        val bMargin = (style.bottomMarginDp * d).roundToInt().coerceIn(0, h / 3)

        val host = hostRef.get()
        val left = (b.left + hMargin).toFloat()
        val right = (b.right - hMargin).toFloat()

        val (top, bottom) = if (host != null) {
            computeHostVerticalBounds(host, b, bMargin, d)
        } else {
            val topInset = (2f * d).roundToInt()
            val bottomInset = (bMargin * 0.35f).roundToInt().coerceIn(0, h / 4)
            Pair(
                (b.top + topInset).toFloat(),
                (b.bottom - bottomInset).coerceAtLeast(b.top + topInset + (28f * d).roundToInt()).toFloat()
            )
        }

        if (right <= left || bottom <= top) {
            pillRect.set(b)
        } else {
            pillRect.set(left, top, right, bottom)
        }

        val rawRadiusPx = style.cornerRadiusDp * d
        cachedRadiusPx = min(rawRadiusPx, pillRect.height() / 2f).coerceAtLeast(0f)

        pillPath.reset()
        pillPath.addRoundRect(pillRect, cachedRadiusPx, cachedRadiusPx, Path.Direction.CW)

        bodyDrawable.setBounds(
            pillRect.left.roundToInt(),
            pillRect.top.roundToInt(),
            pillRect.right.roundToInt(),
            pillRect.bottom.roundToInt()
        )
        bodyDrawable.cornerRadius = cachedRadiusPx

        val spreadOuter = 2.5f * d
        val offsetYOuter = 3.5f * d
        shadowRectOuter.set(
            max(b.left.toFloat(), pillRect.left - spreadOuter * 0.35f),
            max(b.top.toFloat(), pillRect.top + offsetYOuter * 0.4f),
            min(b.right.toFloat(), pillRect.right + spreadOuter * 0.35f),
            min(b.bottom.toFloat(), pillRect.bottom + offsetYOuter)
        )

        val offsetYInner = 1.8f * d
        shadowRectInner.set(
            max(b.left.toFloat(), pillRect.left + 0.5f * d),
            max(b.top.toFloat(), pillRect.top + offsetYInner * 0.35f),
            min(b.right.toFloat(), pillRect.right - 0.5f * d),
            min(b.bottom.toFloat(), pillRect.bottom + offsetYInner)
        )

        val strokeInset = max(1f, style.strokeWidthDp * d)
        val sheenHeight = (pillRect.height() * 0.42f).coerceAtLeast(4f * d)
        specularRect.set(
            pillRect.left + strokeInset,
            pillRect.top + strokeInset,
            pillRect.right - strokeInset,
            min(pillRect.bottom - strokeInset, pillRect.top + strokeInset + sheenHeight)
        )
        updateSpecularShader()
    }

    private fun computeHostVerticalBounds(
        host: View,
        b: Rect,
        bottomMarginPx: Int,
        d: Float
    ): Pair<Float, Float> {
        val h = b.height()
        val padV = (7f * d).roundToInt()
        val minPillH = (56f * d).roundToInt().coerceAtMost(h)
        val minTopClamp = b.top + (2f * d).roundToInt()
        val maxBottomClamp = (b.bottom - max(bottomMarginPx, (3f * d).roundToInt()))
            .coerceAtLeast(minTopClamp + minPillH)
            .coerceAtMost(b.bottom)

        if (host is ViewGroup && host.childCount > 0) {
            val childRange = findContentVerticalRange(host, h)
            if (childRange != null) {
                val (contentTop, contentBottom) = childRange
                var pillTop = (b.top + contentTop - padV).coerceIn(minTopClamp, max(minTopClamp, maxBottomClamp - minPillH))
                var pillBottom = (b.top + contentBottom + padV).coerceIn(pillTop + minPillH, maxBottomClamp)
                if (pillBottom - pillTop < minPillH) {
                    pillTop = (pillBottom - minPillH).coerceAtLeast(minTopClamp)
                }
                return Pair(pillTop.toFloat(), pillBottom.toFloat())
            }
        }

        val fallbackTop = (b.top + host.paddingTop).coerceIn(minTopClamp, max(minTopClamp, maxBottomClamp - minPillH))
        val effectivePadBottom = max(host.paddingBottom, bottomMarginPx)
        val fallbackBottom = (b.bottom - effectivePadBottom)
            .coerceIn(fallbackTop + minPillH, b.bottom)
        return Pair(fallbackTop.toFloat(), fallbackBottom.toFloat())
    }

    private fun isNonIconDecorationChild(view: View): Boolean {
        val simple = view.javaClass.simpleName.lowercase()
        if (simple.contains("search") || simple.contains("qsb") ||
            simple.contains("indicator") || simple.contains("dot")
        ) {
            return true
        }
        val idName = NovaReflectionUtil.safeResourceEntryName(view)?.lowercase() ?: return false
        return idName.contains("search") || idName.contains("qsb") ||
            idName.contains("indicator") || idName.contains("dot")
    }

    private fun findContentVerticalRange(container: ViewGroup, rootHeight: Int): Pair<Int, Int>? {
        var minTop = Int.MAX_VALUE
        var maxBottom = Int.MIN_VALUE

        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) ?: continue
            if (child.visibility != View.VISIBLE || child.height <= 0 || child.width <= 0) continue
            if (isNonIconDecorationChild(child)) continue

            val childSimple = child.javaClass.simpleName.lowercase()
            val shouldDrillDown = child is ViewGroup && child.childCount > 0 && (
                childSimple.contains("shortcutandwidgetcontainer") ||
                    childSimple.contains("celllayout") ||
                    child.height >= (rootHeight * 0.85f).roundToInt()
                )

            if (shouldDrillDown) {
                val vg = child as ViewGroup
                val offsetTop = vg.top
                for (j in 0 until vg.childCount) {
                    val grand = vg.getChildAt(j) ?: continue
                    if (grand.visibility != View.VISIBLE || grand.height <= 0) continue
                    if (isNonIconDecorationChild(grand)) continue
                    minTop = min(minTop, offsetTop + grand.top)
                    maxBottom = max(maxBottom, offsetTop + grand.bottom)
                }
            } else {
                minTop = min(minTop, child.top)
                maxBottom = max(maxBottom, child.bottom)
            }
        }

        return if (minTop < maxBottom && minTop != Int.MAX_VALUE) {
            Pair(minTop, maxBottom)
        } else {
            null
        }
    }

    private fun updateSpecularShader() {
        val h = specularRect.height()
        if (h <= 0f) return
        if (specularShaderTop == specularRect.top &&
            specularShaderBottom == specularRect.bottom &&
            specularPaint.shader != null
        ) {
            return
        }
        specularShaderTop = specularRect.top
        specularShaderBottom = specularRect.bottom
        specularPaint.shader = LinearGradient(
            0f, specularRect.top,
            0f, specularRect.bottom,
            lastSpecularColor,
            0x00FFFFFF,
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (pillRect.isEmpty || drawableAlpha <= 0) return

        if (style.elevationDp > 0f && GlassStyleCalculator.extractAlpha(style.shadowColorArgb) > 0) {
            // Clip out pillPath so outer/inner drop shadows never bleed through translucent glass (L-05).
            val saveCount = canvas.save()
            canvas.clipOutPath(pillPath)
            canvas.drawRoundRect(shadowRectOuter, cachedRadiusPx, cachedRadiusPx, shadowPaintOuter)
            canvas.drawRoundRect(shadowRectInner, cachedRadiusPx, cachedRadiusPx, shadowPaintInner)
            canvas.restoreToCount(saveCount)
        }

        bodyDrawable.draw(canvas)

        if (GlassStyleCalculator.extractAlpha(style.specularTopColorArgb) > 0 && !specularRect.isEmpty) {
            updateSpecularShader()
            val innerRadius = (cachedRadiusPx - density * previewScale).coerceAtLeast(0f)
            canvas.drawRoundRect(specularRect, innerRadius, innerRadius, specularPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        val clamped = alpha.coerceIn(0, 255)
        if (drawableAlpha == clamped) return
        drawableAlpha = clamped
        applyCombinedAlphas()
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bodyDrawable.colorFilter = colorFilter
        specularPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
