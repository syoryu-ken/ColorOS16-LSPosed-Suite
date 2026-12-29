package io.github.colorosnova.xposed

import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.edgeaura.AuraStyle
import io.github.colorosnova.model.edgeaura.EdgeAuraConfig
import io.github.colorosnova.render.EdgeAuraView
import java.lang.ref.WeakReference

internal class EdgeAuraOverlayController(
    private val logger: (String) -> Unit
) {
    companion object {
        const val VIEW_TAG = "nova_edgeaura_root_overlay_view"

        // TYPE_NAVIGATION_BAR_PANEL (2024) sits above apps & lockscreen wallpaper
        // while remaining below OnePlus optical UDFPS HBM light spots (EA-05).
        private const val TYPE_NAVIGATION_BAR_PANEL = 2024
        private const val TYPE_SECURE_SYSTEM_OVERLAY = 2015
        private const val TYPE_SYSTEM_OVERLAY = 2006

        private const val PRIVATE_FLAG_NO_MOVE_ANIMATION = 0x00000040
        private const val PRIVATE_FLAG_TRUSTED_OVERLAY = 0x20000000
    }

    private var appContext: Context? = null
    private var rootContainerRef: WeakReference<ViewGroup>? = null
    private var rootAuraView: EdgeAuraView? = null

    private var wmAuraView: EdgeAuraView? = null
    private var activeWm: WindowManager? = null
    private var wmAttached: Boolean = false
    private var activeWmWindowType: Int = 0

    fun setContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext ?: context
        }
    }

    fun attachToRootWindow(rootView: ViewGroup, sourceLabel: String) {
        setContext(rootView.context)
        // Prefer NotificationShadeWindowView over smaller StatusBarWindowView (EA-05)
        val existingRoot = rootContainerRef?.get()
        if (existingRoot != null &&
            existingRoot.isAttachedToWindow &&
            existingRoot !== rootView &&
            sourceLabel.contains("StatusBarWindowView", ignoreCase = true)
        ) {
            return
        }
        rootContainerRef = WeakReference(rootView)

        val existing = rootView.findViewWithTag<View>(VIEW_TAG) as? EdgeAuraView
        if (existing != null) {
            rootAuraView = existing
            return
        }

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
            NovaReflectionUtil.ensureUniqueViewId(aura, rootView)
            rootView.addView(aura, lp)
            rootAuraView = aura
            logger("Attached fallback EdgeAuraView into $sourceLabel (${rootView.width}x${rootView.height}, id=${aura.id})")
        }.onFailure { err ->
            logger("Root window attach failed for $sourceLabel: ${err.message}; using WindowManager overlay")
        }
    }

    fun playAura(
        config: EdgeAuraConfig,
        styleOverride: AuraStyle? = null,
        paletteOverride: IntArray? = null,
        reason: String
    ) {
        val keyguardLocked = isKeyguardLocked()

        // Prefer single trusted WindowManager overlay to avoid RootWindow relayout/bringToFront
        // jank (CO-01) and unlock shrink-clipping (EA-05).
        if (playViaWindowManager(config, styleOverride, paletteOverride, keyguardLocked, reason)) {
            return
        }

        val rootView = rootContainerRef?.get()
        val rootOverlay = rootAuraView
        if (rootOverlay != null && rootView != null && rootView.isAttachedToWindow) {
            runCatching {
                rootOverlay.setKeyguardLocked(keyguardLocked)
                rootOverlay.playOneShot(config, styleOverride, paletteOverride)
                logger("Playing via RootWindow fallback [$reason]")
            }.onFailure { err ->
                logger("RootWindow fallback failed ($reason): ${err.message}")
            }
        } else {
            logger("Unable to display aura [$reason]: no attached overlay surface available yet")
        }
    }

    fun stopAll() {
        rootAuraView?.stopAndHide()
        wmAuraView?.stopAndHide()
    }

    private fun isKeyguardLocked(): Boolean {
        val ctx = appContext ?: rootContainerRef?.get()?.context ?: return false
        return runCatching {
            val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.isKeyguardLocked == true
        }.getOrDefault(false)
    }

    private fun playViaWindowManager(
        config: EdgeAuraConfig,
        styleOverride: AuraStyle?,
        paletteOverride: IntArray?,
        keyguardLocked: Boolean,
        reason: String
    ): Boolean {
        val overlay = ensureWindowManagerOverlay() ?: return false
        rootAuraView?.stopAndHide()
        return runCatching {
            overlay.setKeyguardLocked(keyguardLocked)
            overlay.playOneShot(config, styleOverride, paletteOverride)
            logger("Playing via WindowManager(type=$activeWmWindowType, locked=$keyguardLocked) [$reason] style=${styleOverride ?: config.style}")
            true
        }.getOrElse { err ->
            logger("WindowManager play failed ($reason): ${err.message}")
            false
        }
    }

    private fun resolveOverlayContext(baseCtx: Context, windowType: Int): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val dm = baseCtx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                val defaultDisplay = dm?.getDisplay(Display.DEFAULT_DISPLAY)
                if (defaultDisplay != null) {
                    val displayCtx = baseCtx.createDisplayContext(defaultDisplay)
                    return displayCtx.createWindowContext(windowType, null)
                }
            }
        }
        return baseCtx
    }

    private fun ensureWindowManagerOverlay(): EdgeAuraView? {
        if (wmAttached && wmAuraView != null && wmAuraView!!.isAttachedToWindow) {
            return wmAuraView
        }
        val baseCtx = appContext ?: rootContainerRef?.get()?.context ?: return null

        // Clean up any stale WM view before retrying
        wmAuraView?.let { stale ->
            if (stale.parent != null) {
                runCatching { activeWm?.removeViewImmediate(stale) }
            }
        }
        wmAuraView = null
        wmAttached = false

        // Strictly trusted system overlay types only — no TYPE_APPLICATION_OVERLAY tapjacking fallback
        val candidateTypes = intArrayOf(
            TYPE_NAVIGATION_BAR_PANEL,
            TYPE_SECURE_SYSTEM_OVERLAY,
            TYPE_SYSTEM_OVERLAY
        )

        for (type in candidateTypes) {
            val winCtx = resolveOverlayContext(baseCtx, type)
            val wm = (winCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
                ?: (baseCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
                ?: continue
            val view = EdgeAuraView(winCtx).apply {
                tag = VIEW_TAG
                visibility = View.GONE
            }
            val lp = buildOverlayLayoutParams(type)
            val added = runCatching {
                wm.addView(view, lp)
                true
            }.getOrElse { err ->
                logger("WM addView rejected for type=$type: ${err.javaClass.simpleName}: ${err.message}")
                if (view.parent != null) {
                    runCatching { wm.removeViewImmediate(view) }
                }
                false
            }

            if (added) {
                wmAuraView = view
                activeWm = wm
                wmAttached = true
                activeWmWindowType = type
                logger("Attached trusted WindowManager full-screen overlay (type=$type)")
                return view
            }
        }

        logger("All trusted WindowManager overlay types rejected in SystemUI")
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
            title = "NovaEdgeAuraOverlay"
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
            // Mark trusted overlay to prevent Android 12-16 untrusted touch blocking (EA-05)
            runCatching {
                NovaReflectionUtil.findMethodExact(javaClass, "setTrustedOverlay")?.invoke(this)
            }
            val curPrivate = NovaReflectionUtil.getIntField(this, "privateFlags", 0)
            NovaReflectionUtil.setIntField(
                this,
                "privateFlags",
                curPrivate or PRIVATE_FLAG_TRUSTED_OVERLAY or PRIVATE_FLAG_NO_MOVE_ANIMATION
            )
        }
    }
}
