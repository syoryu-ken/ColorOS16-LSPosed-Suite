package io.github.lockzen.view

import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.view.View
import android.widget.TextView
import io.github.lockzen.model.ClockGradientPreset
import io.github.lockzen.model.LockZenConfig

/**
 * Shared lockscreen clock typography & gradient shader applier.
 * Used identically inside SystemUI keyguard clock hooks and the app's Live Preview clock.
 */
object ClockStyleHelper {

    private const val LAYOUT_TAG_KEY = 0x5A454E01 // "ZEN\x01"
    private const val TRANSFORM_TAG_KEY = 0x5A454E05 // "ZEN\x05"

    fun applyStyle(
        textView: TextView,
        config: LockZenConfig,
        applyTransform: Boolean = true
    ) {
        val safe = config.sanitized()
        if (!safe.moduleEnabled) {
            clearStyle(textView, applyTransform)
            return
        }

        if (safe.clockGradientEnabled) {
            applyGradientOrShadow(textView, safe.clockGradientPreset)
        } else {
            textView.paint.shader = null
            textView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }

        if (applyTransform) {
            val customTransform = safe.clockScalePercent != 100 || safe.clockOpacity != 100
            val wasModified = textView.getTag(TRANSFORM_TAG_KEY) == true
            if (customTransform) {
                val scale = safe.clockScalePercent / 100f
                val w = textView.width
                val h = textView.height
                if (w > 0 && h > 0) {
                    textView.pivotX = w / 2f
                    textView.pivotY = h / 2f
                }
                textView.scaleX = scale
                textView.scaleY = scale
                textView.alpha = safe.clockOpacity / 100f
                textView.setTag(TRANSFORM_TAG_KEY, true)
            } else if (wasModified) {
                textView.scaleX = 1f
                textView.scaleY = 1f
                textView.alpha = 1f
                textView.setTag(TRANSFORM_TAG_KEY, false)
            }
        }

        textView.invalidate()
    }

    fun applyGradientOrShadow(textView: TextView, preset: ClockGradientPreset) {
        if (preset.isPureWhiteShadow) {
            textView.paint.shader = null
            textView.setTextColor(Color.WHITE)
            textView.setShadowLayer(14f, 0f, 3.5f, preset.shadowColor)
            return
        }

        val width = textView.width.toFloat().takeIf { it > 1f }
            ?: textView.measuredWidth.toFloat().takeIf { it > 1f }
            ?: 240f
        val height = textView.height.toFloat().takeIf { it > 1f }
            ?: textView.measuredHeight.toFloat().takeIf { it > 1f }
            ?: (textView.textSize * 1.25f).coerceAtLeast(80f)

        val shader = LinearGradient(
            0f,
            0f,
            width * 0.45f,
            height,
            preset.colorsArray(),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        textView.paint.shader = shader
        textView.setShadowLayer(8f, 0f, 2f, preset.shadowColor)
    }

    fun clearStyle(textView: TextView, resetTransform: Boolean = true) {
        textView.paint.shader = null
        textView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        if (resetTransform) {
            textView.scaleX = 1f
            textView.scaleY = 1f
            textView.alpha = 1f
        }
        textView.invalidate()
    }

    /**
     * Ensures a single non-duplicating OnLayoutChangeListener is attached to [textView]
     * so gradient bounds & transform pivots stay synced whenever clock digits change width.
     */
    fun ensureBoundsSyncListener(textView: TextView, configProvider: () -> LockZenConfig) {
        val existing = textView.getTag(LAYOUT_TAG_KEY) as? View.OnLayoutChangeListener
        if (existing != null) return

        val listener = View.OnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val tv = v as? TextView ?: return@OnLayoutChangeListener
            val sizeChanged = (right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)
            val cfg = configProvider()
            if (sizeChanged || (cfg.moduleEnabled && cfg.clockGradientEnabled && !cfg.clockGradientPreset.isPureWhiteShadow && tv.paint.shader == null)) {
                applyStyle(tv, cfg, applyTransform = true)
            }
        }
        textView.setTag(LAYOUT_TAG_KEY, listener)
        textView.addOnLayoutChangeListener(listener)
    }
}
