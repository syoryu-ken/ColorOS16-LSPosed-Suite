package io.github.colorosnova.render

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.view.View
import android.widget.TextView
import io.github.colorosnova.model.lockzen.ClockGradientPreset
import io.github.colorosnova.model.lockzen.LockZenConfig

/**
 * Shared lockscreen clock typography & gradient shader applier for LockZen.
 */
object ClockStyleHelper {

    private const val LAYOUT_TAG_KEY = 0x4E565A01 // "NVZ\x01"
    private const val TRANSFORM_TAG_KEY = 0x4E565A05 // "NVZ\x05"
    private const val SHADER_MODIFIED_TAG_KEY = 0x4E565A06 // "NVZ\x06"
    private const val ORIG_TEXT_COLORS_TAG_KEY = 0x4E565A07 // "NVZ\x07"
    private const val GRADIENT_SIG_TAG_KEY = 0x4E565A08 // "NVZ\x08"

    fun hasActiveModification(textView: TextView): Boolean =
        textView.getTag(SHADER_MODIFIED_TAG_KEY) == true ||
            textView.getTag(TRANSFORM_TAG_KEY) == true

    fun applyStyle(
        textView: TextView,
        config: LockZenConfig,
        applyTransform: Boolean = true
    ) {
        val safe = config.sanitized()
        if (!safe.moduleEnabled) {
            clearIfModified(textView, resetTransform = applyTransform)
            detachBoundsSyncListener(textView)
            return
        }

        var changed = false
        if (safe.clockGradientEnabled) {
            changed = applyGradientOrShadow(textView, safe.clockGradientPreset)
        } else if (textView.getTag(SHADER_MODIFIED_TAG_KEY) == true) {
            clearShaderAndRestoreColors(textView)
            changed = true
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
                changed = true
            } else if (wasModified) {
                textView.scaleX = 1f
                textView.scaleY = 1f
                textView.alpha = 1f
                textView.setTag(TRANSFORM_TAG_KEY, false)
                changed = true
            }
        }

        if (changed) {
            textView.invalidate()
        }
    }

    fun applyGradientOrShadow(textView: TextView, preset: ClockGradientPreset): Boolean {
        if (textView.getTag(ORIG_TEXT_COLORS_TAG_KEY) == null && textView.textColors != null) {
            textView.setTag(ORIG_TEXT_COLORS_TAG_KEY, textView.textColors)
        }

        if (preset.isPureWhiteShadow) {
            val sig = "PW|${preset.ordinal}"
            if (textView.getTag(SHADER_MODIFIED_TAG_KEY) == true &&
                textView.getTag(GRADIENT_SIG_TAG_KEY) == sig &&
                textView.paint.shader == null
            ) {
                return false
            }
            textView.paint.shader = null
            textView.setTextColor(Color.WHITE)
            textView.setShadowLayer(14f, 0f, 3.5f, preset.shadowColor)
            textView.setTag(SHADER_MODIFIED_TAG_KEY, true)
            textView.setTag(GRADIENT_SIG_TAG_KEY, sig)
            return true
        }

        val width = textView.width.toFloat().takeIf { it > 1f }
            ?: textView.measuredWidth.toFloat().takeIf { it > 1f }
            ?: 240f
        val height = textView.height.toFloat().takeIf { it > 1f }
            ?: textView.measuredHeight.toFloat().takeIf { it > 1f }
            ?: (textView.textSize * 1.25f).coerceAtLeast(80f)

        val sig = "G|${preset.ordinal}|${width.toInt()}|${height.toInt()}"
        if (textView.getTag(SHADER_MODIFIED_TAG_KEY) == true &&
            textView.getTag(GRADIENT_SIG_TAG_KEY) == sig &&
            textView.paint.shader != null
        ) {
            return false
        }

        val shader = LinearGradient(
            0f, 0f,
            width * 0.45f, height,
            preset.colorsArray(),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        textView.paint.shader = shader
        textView.setShadowLayer(8f, 0f, 2f, preset.shadowColor)
        textView.setTag(SHADER_MODIFIED_TAG_KEY, true)
        textView.setTag(GRADIENT_SIG_TAG_KEY, sig)
        return true
    }

    private fun clearShaderAndRestoreColors(textView: TextView) {
        textView.paint.shader = null
        textView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        val origColors = textView.getTag(ORIG_TEXT_COLORS_TAG_KEY) as? ColorStateList
        if (origColors != null) {
            textView.setTextColor(origColors)
        }
        textView.setTag(SHADER_MODIFIED_TAG_KEY, false)
        textView.setTag(GRADIENT_SIG_TAG_KEY, null)
    }

    fun clearIfModified(textView: TextView, resetTransform: Boolean = true) {
        var changed = false
        if (textView.getTag(SHADER_MODIFIED_TAG_KEY) == true) {
            clearShaderAndRestoreColors(textView)
            changed = true
        }
        if (resetTransform && textView.getTag(TRANSFORM_TAG_KEY) == true) {
            textView.scaleX = 1f
            textView.scaleY = 1f
            textView.alpha = 1f
            textView.setTag(TRANSFORM_TAG_KEY, false)
            changed = true
        }
        if (changed) {
            textView.invalidate()
        }
    }

    fun clearStyle(textView: TextView, resetTransform: Boolean = true) {
        clearShaderAndRestoreColors(textView)
        if (resetTransform) {
            textView.scaleX = 1f
            textView.scaleY = 1f
            textView.alpha = 1f
            textView.setTag(TRANSFORM_TAG_KEY, false)
        }
        textView.invalidate()
    }

    fun detachBoundsSyncListener(textView: TextView) {
        val existing = textView.getTag(LAYOUT_TAG_KEY) as? View.OnLayoutChangeListener ?: return
        textView.removeOnLayoutChangeListener(existing)
        textView.setTag(LAYOUT_TAG_KEY, null)
    }

    fun ensureBoundsSyncListener(textView: TextView, configProvider: () -> LockZenConfig) {
        val existing = textView.getTag(LAYOUT_TAG_KEY) as? View.OnLayoutChangeListener
        if (existing != null) return

        val listener = View.OnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val tv = v as? TextView ?: return@OnLayoutChangeListener
            val cfg = configProvider().sanitized()
            if (!cfg.moduleEnabled) {
                clearIfModified(tv, resetTransform = true)
                detachBoundsSyncListener(tv)
                return@OnLayoutChangeListener
            }
            val sizeChanged = (right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)
            val missingShader = cfg.clockGradientEnabled &&
                !cfg.clockGradientPreset.isPureWhiteShadow &&
                tv.paint.shader == null
            if (sizeChanged || missingShader) {
                applyStyle(tv, cfg, applyTransform = true)
            }
        }
        textView.setTag(LAYOUT_TAG_KEY, listener)
        textView.addOnLayoutChangeListener(listener)
    }
}
