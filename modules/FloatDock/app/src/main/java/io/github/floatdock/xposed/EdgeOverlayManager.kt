package io.github.floatdock.xposed

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import io.github.floatdock.model.FloatDockConfig
import io.github.floatdock.model.PieWheelMath
import io.github.floatdock.model.WheelEdge
import io.github.floatdock.render.EdgeHandleView
import io.github.floatdock.render.PieWheelView
import kotlin.math.roundToInt

/**
 * Manages FloatDock's slim edge trigger handle window(s) and transient full-screen non-touchable
 * [PieWheelView] overlay window inside `com.android.systemui`.
 *
 * Key safety guarantees:
 * 1. Handle window(s) are strictly sized to user-configured width (10–26dp) × height (100–260dp).
 * 2. PieWheel overlay window is ALWAYS `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE` and is detached
 *    immediately once the radial gesture collapses, preventing any lingering touch interception.
 * 3. Automatically hides handles in landscape orientation when `hideInLandscape` is enabled.
 */
internal class EdgeOverlayManager(
    private val context: Context,
    private val actionExecutor: SystemActionExecutor,
    private val logger: (Int, String) -> Unit
) : EdgeHandleView.GestureCallback {

    companion object {
        private const val TYPE_NAVIGATION_BAR_PANEL = 2024
        private const val TYPE_STATUS_BAR_SUB_PANEL = 2017
        @Suppress("DEPRECATION")
        private const val TYPE_APPLICATION_OVERLAY = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        private const val PRIVATE_FLAG_TRUSTED_OVERLAY = 0x20000000
        private const val WHEEL_FAILSAFE_DETACH_MS = 380L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val displayManager = context.getSystemService(DisplayManager::class.java)

    private var config: FloatDockConfig = FloatDockConfig()
    private var leftHandle: EdgeHandleView? = null
    private var rightHandle: EdgeHandleView? = null

    private var pieWheelView: PieWheelView? = null
    private var wheelAttached: Boolean = false
    private var activeEdge: WheelEdge? = null
    private val screenLoc = IntArray(2)

    private val failsafeDetachRunnable = Runnable {
        if (pieWheelView?.isWheelActive() != true) {
            detachPieWheelOverlay()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            mainHandler.post { refreshHandles() }
        }
    }

    fun start(initialConfig: FloatDockConfig) {
        mainHandler.post {
            config = initialConfig.clamped()
            runCatching {
                displayManager?.registerDisplayListener(displayListener, mainHandler)
            }
            actionExecutor.initTorchObserver()
            refreshHandles()
            logger(Log.INFO, "EdgeOverlayManager started: side=${config.triggerSide.key}, enabled=${config.enabled}")
        }
    }

    fun applyConfig(newConfig: FloatDockConfig) {
        mainHandler.post {
            config = newConfig.clamped()
            pieWheelView?.updateConfig(config)
            refreshHandles()
            logger(
                Log.INFO,
                "Config synced live: enabled=${config.enabled}, side=${config.triggerSide.key}, " +
                    "w=${config.handleWidthDp}dp, h=${config.handleHeightDp}dp, y=${config.verticalPosPercent}%, " +
                    "r=${config.wheelRadiusDp}dp, style=${config.glassStyle.key}"
            )
        }
    }

    fun onConfigurationChanged() {
        mainHandler.post {
            refreshHandles()
            pieWheelView?.invalidate()
        }
    }

    private fun isCurrentlyLandscape(): Boolean {
        val (w, h) = getDisplayBoundsPx()
        val cfgLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return cfgLandscape || (w > h && w > 0 && h > 0)
    }

    private fun refreshHandles() {
        val wm = windowManager ?: return
        val shouldShow = config.enabled && !(config.hideInLandscape && isCurrentlyLandscape())

        if (!shouldShow) {
            removeHandle(WheelEdge.LEFT)
            removeHandle(WheelEdge.RIGHT)
            detachPieWheelOverlay()
            return
        }

        if (config.triggerSide.includesLeft()) {
            ensureHandle(wm, WheelEdge.LEFT)
        } else {
            removeHandle(WheelEdge.LEFT)
        }

        if (config.triggerSide.includesRight()) {
            ensureHandle(wm, WheelEdge.RIGHT)
        } else {
            removeHandle(WheelEdge.RIGHT)
        }
    }

    private fun ensureHandle(wm: WindowManager, edge: WheelEdge) {
        val lp = buildHandleLayoutParams(edge)
        val existing = if (edge == WheelEdge.LEFT) leftHandle else rightHandle
        if (existing != null) {
            existing.updateConfig(config)
            runCatching {
                wm.updateViewLayout(existing, lp)
            }.onFailure {
                // Re-attach cleanly if window token invalidated
                removeHandle(edge)
                attachNewHandle(wm, edge, lp)
            }
            return
        }
        attachNewHandle(wm, edge, lp)
    }

    private fun attachNewHandle(wm: WindowManager, edge: WheelEdge, lp: WindowManager.LayoutParams) {
        val handle = EdgeHandleView(context, edge, this).apply {
            updateConfig(config)
        }
        val attached = addViewWithTypeFallback(wm, handle, lp, "FloatDockHandle_${edge.name}")
        if (attached) {
            if (edge == WheelEdge.LEFT) leftHandle = handle else rightHandle = handle
        }
    }

    private fun removeHandle(edge: WheelEdge) {
        val wm = windowManager ?: return
        val view = if (edge == WheelEdge.LEFT) {
            leftHandle.also { leftHandle = null }
        } else {
            rightHandle.also { rightHandle = null }
        } ?: return
        runCatching { wm.removeViewImmediate(view) }
    }

    private fun buildHandleLayoutParams(edge: WheelEdge): WindowManager.LayoutParams {
        val density = context.resources.displayMetrics.density
        val widthPx = (config.handleWidthDp * density).roundToInt().coerceAtLeast(16)
        val heightPx = (config.handleHeightDp * density).roundToInt().coerceAtLeast(120)
        val (_, displayHeight) = getDisplayBoundsPx()
        val topY = PieWheelMath.computeHandleTopY(displayHeight, heightPx, config.verticalPosPercent)

        val gravity = (if (edge == WheelEdge.RIGHT) Gravity.RIGHT else Gravity.LEFT) or Gravity.TOP

        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        return WindowManager.LayoutParams(
            widthPx,
            heightPx,
            TYPE_NAVIGATION_BAR_PANEL,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            this.x = 0
            this.y = topY
            this.title = "FloatDockHandle_${edge.name}"
            configureCutoutAndTrust(this)
        }
    }

    private fun buildWheelOverlayLayoutParams(): WindowManager.LayoutParams {
        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            TYPE_NAVIGATION_BAR_PANEL,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = Gravity.TOP or Gravity.LEFT
            this.title = "FloatDockPieOverlay"
            configureCutoutAndTrust(this)
        }
    }

    private fun configureCutoutAndTrust(lp: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val existingPrivate = ReflectionUtil.getIntField(lp, "privateFlags", 0)
        ReflectionUtil.setIntField(lp, "privateFlags", existingPrivate or PRIVATE_FLAG_TRUSTED_OVERLAY)
    }

    private fun addViewWithTypeFallback(
        wm: WindowManager,
        view: View,
        lp: WindowManager.LayoutParams,
        label: String
    ): Boolean {
        val candidateTypes = intArrayOf(
            TYPE_NAVIGATION_BAR_PANEL,
            TYPE_STATUS_BAR_SUB_PANEL,
            TYPE_APPLICATION_OVERLAY
        )
        for (winType in candidateTypes) {
            lp.type = winType
            val ok = runCatching {
                wm.addView(view, lp)
            }.onFailure { err ->
                logger(Log.WARN, "$label addView failed with type=$winType: ${err.message}")
            }.isSuccess
            if (ok) {
                logger(Log.DEBUG, "$label attached with window type=$winType")
                return true
            }
        }
        return false
    }

    private fun ensurePieWheelAttached(): PieWheelView? {
        val wm = windowManager ?: return null
        mainHandler.removeCallbacks(failsafeDetachRunnable)
        val existing = pieWheelView
        if (existing != null && wheelAttached) {
            existing.updateConfig(config)
            return existing
        }

        val view = existing ?: PieWheelView(context).apply {
            updateConfig(config)
            listener = object : PieWheelView.Listener {
                override fun onWheelDismissed() {
                    detachPieWheelOverlay()
                }
            }
        }
        pieWheelView = view

        if (!wheelAttached) {
            val lp = buildWheelOverlayLayoutParams()
            wheelAttached = addViewWithTypeFallback(wm, view, lp, "FloatDockPieOverlay")
            if (!wheelAttached) return null
        }
        return view
    }

    private fun detachPieWheelOverlay() {
        mainHandler.removeCallbacks(failsafeDetachRunnable)
        val wm = windowManager ?: return
        val view = pieWheelView ?: return
        if (wheelAttached) {
            view.forceReset()
            runCatching { wm.removeViewImmediate(view) }
            wheelAttached = false
        }
        activeEdge = null
    }

    override fun onWheelGestureStart(
        edge: WheelEdge,
        downRawX: Float,
        downRawY: Float,
        curRawX: Float,
        curRawY: Float
    ) {
        val wheel = ensurePieWheelAttached() ?: return
        activeEdge = edge
        val (displayW, _) = getDisplayBoundsPx()
        val (ox, oy) = getWheelWindowOffset(wheel)
        val anchorLocalX = if (edge == WheelEdge.LEFT) 0f else (displayW.toFloat() - ox)
        val anchorLocalY = downRawY - oy
        wheel.beginGesture(
            wheelEdge = edge,
            rawAnchorX = anchorLocalX,
            rawAnchorY = anchorLocalY,
            initialTouchX = curRawX - ox,
            initialTouchY = curRawY - oy
        )
    }

    override fun onWheelGestureMove(edge: WheelEdge, curRawX: Float, curRawY: Float) {
        if (activeEdge != edge || !wheelAttached) return
        val wheel = pieWheelView ?: return
        val (ox, oy) = getWheelWindowOffset(wheel)
        wheel.updateTouch(curRawX - ox, curRawY - oy)
    }

    override fun onWheelGestureEnd(edge: WheelEdge, commit: Boolean) {
        if (activeEdge != edge || !wheelAttached) return
        val wheel = pieWheelView ?: return
        val triggeredAction = wheel.endGesture(commit)
        mainHandler.removeCallbacks(failsafeDetachRunnable)
        mainHandler.postDelayed(failsafeDetachRunnable, WHEEL_FAILSAFE_DETACH_MS)
        if (triggeredAction != null) {
            actionExecutor.execute(triggeredAction)
        }
    }

    private fun getWheelWindowOffset(view: View): Pair<Float, Float> {
        return if (view.isAttachedToWindow && view.width > 0) {
            view.getLocationOnScreen(screenLoc)
            screenLoc[0].toFloat() to screenLoc[1].toFloat()
        } else {
            0f to 0f
        }
    }

    private fun getDisplayBoundsPx(): Pair<Int, Int> {
        val wm = windowManager
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val dm = context.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }
}
