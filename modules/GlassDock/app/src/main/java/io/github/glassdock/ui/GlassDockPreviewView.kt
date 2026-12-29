package io.github.glassdock.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import io.github.glassdock.graphics.GlassDockDrawable
import io.github.glassdock.model.GlassConfig
import io.github.glassdock.model.GlassStyleCalculator
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive miniature ColorOS desktop & floating frosted-glass Dock live preview.
 *
 * Uses the exact same GlassStyleCalculator and GlassDockDrawable renderer as the real
 * Launcher hook so every slider, preset, Day/Night toggle, label toggle, page-dot toggle,
 * and icon scale change is previewed faithfully in real time.
 */
class GlassDockPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var config: GlassConfig = GlassConfig.DEFAULT
    private var previewDarkMode: Boolean = false

    private val dockDrawable = GlassDockDrawable(
        initialStyle = GlassStyleCalculator.resolveDockGlass(config, previewDarkMode),
        density = density,
        hostView = null,
        previewScale = 0.85f
    )

    private val clipPath = Path()
    private val frameRect = RectF()
    private val wavePath = Path()
    private val dockBounds = Rect()
    private val iconRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val statusTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val statusIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val iconBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val iconLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * density
        textAlign = Paint.Align.CENTER
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private data class MiniApp(val name: String, val topColor: Int, val bottomColor: Int)

    private val workspaceApps = listOf(
        MiniApp("天气", 0xFF38BDF8.toInt(), 0xFF0284C7.toInt()),
        MiniApp("相册", 0xFFF472B6.toInt(), 0xFFEC4899.toInt()),
        MiniApp("日历", 0xFFFB7185.toInt(), 0xFFE11D48.toInt()),
        MiniApp("便签", 0xFFFBBF24.toInt(), 0xFFD97706.toInt())
    )

    private val dockApps = listOf(
        MiniApp("电话", 0xFF34D399.toInt(), 0xFF059669.toInt()),
        MiniApp("信息", 0xFF60A5FA.toInt(), 0xFF2563EB.toInt()),
        MiniApp("浏览器", 0xFFA78BFA.toInt(), 0xFF6366F1.toInt()),
        MiniApp("相机", 0xFFFB923C.toInt(), 0xFFEA580C.toInt())
    )

    private var lastShaderW = -1
    private var lastShaderH = -1
    private var lastShaderDark: Boolean? = null

    fun updatePreview(newConfig: GlassConfig, darkMode: Boolean) {
        config = newConfig.clamped()
        previewDarkMode = darkMode
        val style = GlassStyleCalculator.resolveDockGlass(config, previewDarkMode)
        dockDrawable.updateStyle(style, density)
        updateDockBounds()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        frameRect.set(0f, 0f, w.toFloat(), h.toFloat())
        val corner = 18f * density
        clipPath.reset()
        clipPath.addRoundRect(frameRect, corner, corner, Path.Direction.CW)
        rebuildWavePath(w.toFloat(), h.toFloat())
        updateDockBounds()
        lastShaderW = -1
    }

    private fun rebuildWavePath(w: Float, h: Float) {
        wavePath.reset()
        wavePath.moveTo(0f, h * 0.72f)
        wavePath.cubicTo(
            w * 0.28f, h * 0.60f,
            w * 0.62f, h * 0.84f,
            w, h * 0.65f
        )
        wavePath.lineTo(w, h)
        wavePath.lineTo(0f, h)
        wavePath.close()
    }

    private fun updateDockBounds() {
        if (width <= 0 || height <= 0) return
        val dockHeight = (62f * density).roundToInt()
        val bottomPad = (8f * density).roundToInt()
        val top = (height - dockHeight - bottomPad).coerceAtLeast(0)
        dockBounds.set(0, top, width, height - bottomPad)
        dockDrawable.bounds = dockBounds
    }

    private fun ensureWallpaperShader() {
        if (lastShaderW == width && lastShaderH == height && lastShaderDark == previewDarkMode) return
        lastShaderW = width
        lastShaderH = height
        lastShaderDark = previewDarkMode

        val colors = if (previewDarkMode) {
            intArrayOf(0xFF0A1024.toInt(), 0xFF1A1F4B.toInt(), 0xFF2B1C54.toInt(), 0xFF0F2942.toInt())
        } else {
            intArrayOf(0xFF60A5FA.toInt(), 0xFF93C5FD.toInt(), 0xFFFBCFE8.toInt(), 0xFFFDE68A.toInt())
        }
        bgPaint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            colors,
            floatArrayOf(0f, 0.36f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val saveCount = canvas.save()
        canvas.clipPath(clipPath)

        // 1) Vibrant Light / Dark wallpaper backdrop
        ensureWallpaperShader()
        canvas.drawRect(frameRect, bgPaint)
        drawWallpaperOrbsAndWave(canvas)

        // 2) Mini status bar
        drawMiniStatusBar(canvas)

        // 3) Mini workspace row of 4 apps (reflects hideDesktopIconLabels & iconScale live)
        drawWorkspaceRow(canvas)

        // 4) Mini page indicator dots (reflects hidePageIndicator live)
        if (!(config.masterEnabled && config.hidePageIndicator)) {
            drawPageIndicatorDots(canvas)
        }

        // 5) Floating frosted glass capsule Dock (real GlassDockDrawable)
        if (config.masterEnabled && config.dockEnabled) {
            dockDrawable.draw(canvas)
        }

        // 6) 4 vibrant Dock app icon tiles sitting inside the capsule
        drawDockIcons(canvas)

        canvas.restoreToCount(saveCount)

        // Crisp outer hairline border around preview card
        borderPaint.color = if (previewDarkMode) 0x33FFFFFF else 0x220F172A
        val inset = 0.5f * density
        val corner = 18f * density
        canvas.drawRoundRect(
            inset,
            inset,
            width - inset,
            height - inset,
            corner,
            corner,
            borderPaint
        )
    }

    private fun drawWallpaperOrbsAndWave(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()

        if (previewDarkMode) {
            orbPaint.color = 0x4438BDF8
            canvas.drawCircle(w * 0.20f, h * 0.28f, min(w, h) * 0.28f, orbPaint)
            orbPaint.color = 0x3EC084FC
            canvas.drawCircle(w * 0.78f, h * 0.24f, min(w, h) * 0.32f, orbPaint)
            orbPaint.color = 0x382DD4BF
            canvas.drawCircle(w * 0.55f, h * 0.82f, min(w, h) * 0.30f, orbPaint)
            wavePaint.color = 0x36020617
            canvas.drawPath(wavePath, wavePaint)
        } else {
            orbPaint.color = 0x4DFFFFFF
            canvas.drawCircle(w * 0.18f, h * 0.25f, min(w, h) * 0.28f, orbPaint)
            orbPaint.color = 0x44F472B6
            canvas.drawCircle(w * 0.82f, h * 0.30f, min(w, h) * 0.30f, orbPaint)
            orbPaint.color = 0x4838BDF8
            canvas.drawCircle(w * 0.45f, h * 0.85f, min(w, h) * 0.34f, orbPaint)
            wavePaint.color = 0x261E3A8A
            canvas.drawPath(wavePath, wavePaint)
        }
    }

    private fun drawMiniStatusBar(canvas: Canvas) {
        val fg = if (previewDarkMode) 0xE6FFFFFF.toInt() else 0xE00F172A.toInt()
        statusTextPaint.color = fg
        statusIconPaint.color = fg

        val topY = 17f * density
        canvas.drawText("9:41", 16f * density, topY, statusTextPaint)

        // Mini signal bars + battery pill on right
        val rightEdge = width - 16f * density
        val battW = 16f * density
        val battH = 8f * density
        val battTop = topY - battH + 1f * density
        canvas.drawRoundRect(
            rightEdge - battW,
            battTop,
            rightEdge,
            battTop + battH,
            2.5f * density,
            2.5f * density,
            statusIconPaint
        )

        for (i in 0 until 3) {
            val barH = (3.5f + i * 2f) * density
            val bx = rightEdge - battW - (14f - i * 3.5f) * density
            canvas.drawRoundRect(
                bx,
                battTop + battH - barH,
                bx + 2.2f * density,
                battTop + battH,
                1f * density,
                1f * density,
                statusIconPaint
            )
        }
    }

    private fun drawWorkspaceRow(canvas: Canvas) {
        val scale = GlassStyleCalculator.resolveIconScaleFactor(config)
        val hideLabels = config.masterEnabled && config.hideDesktopIconLabels

        val baseSize = 36f * density
        val iconSize = baseSize * scale
        val horizontalPad = 28f * density
        val usableW = (width - horizontalPad * 2f).coerceAtLeast(1f)
        val step = usableW / workspaceApps.size
        val centerY = 66f * density

        iconLabelPaint.color = if (previewDarkMode) 0xEBFFFFFF.toInt() else 0xE60F172A.toInt()

        workspaceApps.forEachIndexed { idx, app ->
            val cx = horizontalPad + step * (idx + 0.5f)
            drawAppTile(canvas, cx, centerY, iconSize, app, idx)
            if (!hideLabels) {
                canvas.drawText(
                    app.name,
                    cx,
                    centerY + iconSize * 0.5f + 13f * density,
                    iconLabelPaint
                )
            }
        }
    }

    private fun drawPageIndicatorDots(canvas: Canvas) {
        val centerY = dockBounds.top - 12f * density
        val centerX = width * 0.5f
        val spacing = 8.5f * density
        val activeColor = if (previewDarkMode) 0xEBFFFFFF.toInt() else 0xD90F172A.toInt()
        val inactiveColor = if (previewDarkMode) 0x59FFFFFF else 0x4D0F172A

        for (i in -1..1) {
            dotPaint.color = if (i == 0) activeColor else inactiveColor
            val r = if (i == 0) 2.6f * density else 2.0f * density
            canvas.drawCircle(centerX + i * spacing, centerY, r, dotPaint)
        }
    }

    private fun drawDockIcons(canvas: Canvas) {
        val scale = GlassStyleCalculator.resolveIconScaleFactor(config)
        val baseSize = 36f * density
        val iconSize = (baseSize * scale).coerceAtMost(dockBounds.height() * 0.78f)
        val marginPx = (config.dockHorizontalMarginDp * density * 0.85f)
        val innerPad = marginPx + 14f * density
        val usableW = (width - innerPad * 2f).coerceAtLeast(1f)
        val step = usableW / dockApps.size
        val bShift = (config.dockBottomMarginDp * density * 0.85f * 0.35f) * 0.5f
        val centerY = dockBounds.exactCenterY() - bShift

        dockApps.forEachIndexed { idx, app ->
            val cx = innerPad + step * (idx + 0.5f)
            drawAppTile(canvas, cx, centerY, iconSize, app, idx + 4)
        }
    }

    private fun drawAppTile(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        app: MiniApp,
        variant: Int
    ) {
        val half = size * 0.5f
        iconRect.set(cx - half, cy - half, cx + half, cy + half)
        val corner = size * 0.27f

        iconBgPaint.shader = LinearGradient(
            iconRect.left,
            iconRect.top,
            iconRect.right,
            iconRect.bottom,
            app.topColor,
            app.bottomColor,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(iconRect, corner, corner, iconBgPaint)

        // Subtle crisp white mini symbol inside each tile for authentic launcher feel
        val r = size * 0.20f
        iconGlyphPaint.alpha = 230
        when (variant % 4) {
            0 -> canvas.drawCircle(cx, cy, r, iconGlyphPaint)
            1 -> canvas.drawRoundRect(cx - r * 1.1f, cy - r * 0.75f, cx + r * 1.1f, cy + r * 0.75f, r * 0.4f, r * 0.4f, iconGlyphPaint)
            2 -> {
                canvas.drawCircle(cx, cy, r * 0.95f, iconGlyphPaint)
                iconGlyphPaint.alpha = 120
                canvas.drawCircle(cx + r * 0.55f, cy - r * 0.55f, r * 0.35f, iconGlyphPaint)
            }
            else -> {
                canvas.drawRoundRect(cx - r, cy - r * 0.65f, cx + r, cy + r * 0.65f, r * 0.3f, r * 0.3f, iconGlyphPaint)
                iconGlyphPaint.alpha = 140
                canvas.drawCircle(cx, cy, r * 0.42f, iconGlyphPaint)
            }
        }
    }
}
