package io.github.edgeaura.xposed

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import io.github.edgeaura.model.AuraStyle
import io.github.edgeaura.model.EdgeAuraConfig
import io.github.edgeaura.render.EdgeAuraView
import java.lang.ref.WeakReference

/**
 * Manages the full-screen non-touchable, non-focusable EdgeAuraView overlay inside SystemUI.
 *
 * Strategy:
 *  1) Attaches an EdgeAuraView cleanly into SystemUI's hooked root window
 *     (NotificationShadeWindowView / StatusBarWindowView) on onAttachedToWindow.
 *  2) Maintains a safe WindowManager overlay fallback (using SystemUI privileged overlay types)
 *     so edge lighting still spans 100% of the physical screen even when the notification shade
 *     window is collapsed to status-bar height (e.g., unlocked home screen / inside apps / charging).
 */
internal class EdgeAuraOverlayController(
    private val logger: (String) -> Unit
) {
    companion object {
        private const val VIEW_TAG = "edgeaura_root_overlay_view"

        // WindowManager.LayoutParams privileged SystemUI window types tried in priority order
        private const val TYPE_SECURE_SYSTEM_OVERLAY = 2015
        private const val TYPE_NAVIGATION_BAR_PANEL = 2024
        private const val TYPE_SYSTEM_OVERLAY = 2006
        private const val TYPE_APPLICATION_OVERLAY = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    }

    private var appContext: Context? = null
    private var rootContainerRef: WeakReference<ViewGroup>? = null
    private var rootAuraView: EdgeAuraView? = null

    private var wmAuraView: EdgeAuraView? = null
    private var wmAttached: Boolean = false
    private var activeWmWindowType: Int = 0

    fun setContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext ?: context
        }
    }

    /**
     * Attaches (or re-attaches) the non-touchable EdgeAuraView into NotificationShadeWindowView
     * or StatusBarWindowView when SystemUI attaches its root window. Must run on Main thread.
     */
    fun attachToRootWindow(rootView: ViewGroup, sourceLabel: String) {
        setContext(rootView.context)
        rootContainerRef = WeakReference(rootView)

        val existing = rootView.findViewWithTag<View>(VIEW_TAG) as? EdgeAuraView
        if (existing != null) {
            rootAuraView = existing
            return
        }

        // Remove stale view from any previous parent cleanly
        rootAuraView?.let { old ->
            (old.parent as? ViewGroup)?.removeView(old)
        }

        val aura = EdgeAuraView(rootView.context).apply {
            tag = VIEW_TAG
            visibility = View.GONE
            elevation = 1000f
            translationZ = 1000f
        }

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        runCatching {
            if (aura.id <= 0) {
                aura.id = View.generateViewId()
            }
            rootView.addView(aura, lp)
            rootAuraView = aura
            logger("Attached EdgeAuraView into $sourceLabel (${rootView.width}x${rootView.height}, id=${aura.id})")
        }.onFailure { err ->
            logger("Root window attach failed for $sourceLabel: ${err.message}; will rely on WindowManager overlay")
        }
    }

    /**
     * Plays an edge lighting aura on the Main thread.
     * Uses the attached root-window EdgeAuraView when full-screen visible, and automatically falls
     * back to the full-screen SystemUI WindowManager overlay when the shade window is collapsed or absent.
     */
    fun playAura(
        config: EdgeAuraConfig,
        styleOverride: AuraStyle? = null,
        paletteOverride: IntArray? = null,
        reason: String
    ) {
        val rootView = rootContainerRef?.get()
        val rootOverlay = rootAuraView

        if (rootView != null && rootOverlay != null && isRootFullScreenVisible(rootView)) {
            wmAuraView?.stopAndHide()
            runCatching {
                rootOverlay.bringToFront()
                rootOverlay.playOneShot(config, styleOverride, paletteOverride)
                logger("Playing via RootWindow [$reason] style=${styleOverride ?: config.style}")
            }.onFailure { err ->
                logger("RootWindow play failed ($reason): ${err.message}; trying WM fallback")
                playViaWindowManager(config, styleOverride, paletteOverride, reason)
            }
            return
        }

        if (!playViaWindowManager(config, styleOverride, paletteOverride, reason)) {
            // Final fallback: play on root window even if partially sized
            if (rootOverlay != null && rootView != null && rootView.isAttachedToWindow) {
                runCatching {
                    rootOverlay.bringToFront()
                    rootOverlay.playOneShot(config, styleOverride, paletteOverride)
                    logger("Playing via RootWindow fallback [$reason]")
                }
            } else {
                logger("Unable to display aura [$reason]: no attached overlay surface available yet")
            }
        }
    }

    fun stopAll() {
        rootAuraView?.stopAndHide()
        wmAuraView?.stopAndHide()
    }

    private fun isRootFullScreenVisible(rootView: ViewGroup): Boolean {
        if (!rootView.isAttachedToWindow || !rootView.isShown) return false
        val dm = rootView.resources.displayMetrics
        val minExpectedH = (dm.heightPixels * 0.85f).toInt()
        val minExpectedW = (dm.widthPixels * 0.85f).toInt()
        return rootView.width >= minExpectedW && rootView.height >= minExpectedH
    }

    private fun playViaWindowManager(
        config: EdgeAuraConfig,
        styleOverride: AuraStyle?,
        paletteOverride: IntArray?,
        reason: String
    ): Boolean {
        val overlay = ensureWindowManagerOverlay() ?: return false
        rootAuraView?.stopAndHide()
        return runCatching {
            overlay.playOneShot(config, styleOverride, paletteOverride)
            logger("Playing via WindowManager(type=$activeWmWindowType) [$reason] style=${styleOverride ?: config.style}")
            true
        }.getOrElse { err ->
            logger("WindowManager play failed ($reason): ${err.message}")
            false
        }
    }

    private fun ensureWindowManagerOverlay(): EdgeAuraView? {
        if (wmAttached && wmAuraView != null && wmAuraView!!.isAttachedToWindow) {
            return wmAuraView
        }
        val ctx = appContext ?: rootContainerRef?.get()?.context ?: return null
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return null

        val candidateTypes = intArrayOf(
            TYPE_SECURE_SYSTEM_OVERLAY,
            TYPE_NAVIGATION_BAR_PANEL,
            TYPE_SYSTEM_OVERLAY,
            TYPE_APPLICATION_OVERLAY
        )

        val view = wmAuraView ?: EdgeAuraView(ctx).apply {
            visibility = View.GONE
        }

        // Detach cleanly if somehow stale
        if (view.parent != null) {
            runCatching { wm.removeViewImmediate(view) }
        }

        for (type in candidateTypes) {
            val lp = buildOverlayLayoutParams(type)
            val added = runCatching {
                wm.addView(view, lp)
                true
            }.getOrElse { false }

            if (added) {
                wmAuraView = view
                wmAttached = true
                activeWmWindowType = type
                logger("Attached WindowManager full-screen overlay (type=$type)")
                return view
            }
        }

        logger("All WindowManager overlay types rejected in SystemUI")
        return null
    }

    @Suppress("DEPRECATION")
    private fun buildOverlayLayoutParams(windowType: Int): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "EdgeAuraOverlay"
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }
    }
}
