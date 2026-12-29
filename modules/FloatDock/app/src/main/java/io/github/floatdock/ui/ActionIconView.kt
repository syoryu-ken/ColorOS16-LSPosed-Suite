package io.github.floatdock.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.util.AttributeSet
import android.view.View
import io.github.floatdock.model.DockAction
import io.github.floatdock.render.ActionIconRenderer
import kotlin.math.min

/**
 * Lightweight View rendering any [DockAction] via [ActionIconRenderer], ensuring the settings
 * UI displays the exact same geometric icons rendered on the live radial pie wheel.
 */
class ActionIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var action: DockAction = DockAction.NOTIFICATIONS
    private var iconTint: Int = Color.WHITE

    fun setAction(dockAction: DockAction, tintColor: Int = iconTint) {
        action = dockAction
        iconTint = tintColor
        invalidate()
    }

    fun setIconTint(tintColor: Int) {
        iconTint = tintColor
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        val size = min(availW, availH)
        if (size <= 0f) return
        val cx = paddingLeft + availW * 0.5f
        val cy = paddingTop + availH * 0.5f
        ActionIconRenderer.drawActionIcon(canvas, action, cx, cy, size, iconTint)
    }
}
