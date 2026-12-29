package io.github.colorosnova.xposed

import android.app.Notification
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import android.view.View
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.glassdock.ColorOsClassMatcher
import io.github.colorosnova.model.glassdock.GlassConfig
import io.github.colorosnova.model.glassdock.GlassStyleCalculator
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal class GlassDockSystemUiEngine(
    private val xposed: XposedInterface,
    private val classLoader: ClassLoader,
    private val configStore: GlassDockRemoteStore
) {

    companion object {
        private const val FEATURE = "GlassDock"

        private val NOTIFICATION_ROW_CLASSES = listOf(
            "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow",
            "com.oplus.systemui.statusbar.notification.row.OplusExpandableNotificationRow"
        )

        private val ACTIVATABLE_VIEW_CLASSES = listOf(
            "com.android.systemui.statusbar.notification.row.ActivatableNotificationView"
        )

        private val NOTIFICATION_BG_CLASSES = listOf(
            "com.android.systemui.statusbar.notification.row.NotificationBackgroundView",
            "com.oplus.systemui.statusbar.notification.row.OplusNotificationBackgroundView"
        )

        private val SCRIM_CONTROLLER_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.ScrimController",
            "com.oplus.systemui.statusbar.phone.OplusScrimController"
        )

        private val SHADE_WINDOW_CLASSES = listOf(
            "com.android.systemui.shade.NotificationShadeWindowView",
            "com.android.systemui.statusbar.phone.NotificationShadeWindowView"
        )
    }

    private class TrackedNormalBg(
        var modifiedDrawableAlpha: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hookedMethods = ConcurrentHashMap.newKeySet<String>()

    private val trackedNotifBgViews = Collections.synchronizedMap(WeakHashMap<View, TrackedNormalBg>())
    private val trackedNotifRows = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    @Volatile
    private var scrimControllerRef: WeakReference<Any>? = null

    @Volatile
    private var lastKnownDarkMode: Boolean? = null

    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rimRect = RectF()
    private val rimPath = Path()
    private val rimRadii = FloatArray(8)

    fun install() {
        configStore.addOnChangeListener { updated ->
            applyConfigLive(updated, reason = "remote_pref_update")
        }

        installNotificationCardHooks()
        installScrimControllerHooks()
        installShadeWindowHooks()

        NovaLog.i(FEATURE, "(SystemUI) Installed ${hookedMethods.size} protective hooks")
    }

    private fun installNotificationCardHooks() {
        for (className in NOTIFICATION_BG_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(SystemUI) Matched NotificationBackgroundView: $className")

            for (methodName in listOf("onFinishInflate", "setCustomBackground", "setTint", "setDrawableAlpha")) {
                for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(m, "$className.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val bgView = chain.thisObject as? View ?: return@runCatching
                            if (isDimmedBackgroundView(bgView)) return@runCatching
                            val tracked = trackedNotifBgViews.getOrPut(bgView) { TrackedNormalBg() }
                            applyNotificationBgStyle(bgView, tracked, configStore.current)
                        }
                        res
                    }
                }
            }

            val onDrawMethod = NovaReflectionUtil.findDeclaredMethodExact(cls, "onDraw", Canvas::class.java)
                ?: NovaReflectionUtil.findMethodExact(cls, "onDraw", Canvas::class.java)?.takeIf {
                    !it.declaringClass.name.startsWith("android.view.")
                }
            if (onDrawMethod != null) {
                safeHook(onDrawMethod, "$className.onDraw") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val bgView = chain.thisObject as? View ?: return@runCatching
                        val canvas = chain.getArg(0) as? Canvas ?: return@runCatching
                        drawNotificationGlassRimIfEnabled(bgView, canvas, configStore.current)
                    }
                    res
                }
            }
        }

        for (className in ACTIVATABLE_VIEW_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(SystemUI) Matched ActivatableNotificationView: $className")

            for (methodName in listOf("onFinishInflate", "updateBackgroundColors")) {
                for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(m, "$className.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val rowView = chain.thisObject as? View ?: return@runCatching
                            trackedNotifRows[rowView] = true
                            applyRowBackgroundAlpha(rowView, configStore.current)
                        }
                        res
                    }
                }
            }
        }

        for (className in NOTIFICATION_ROW_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(SystemUI) Matched ExpandableNotificationRow: $className")

            for (methodName in listOf("onFinishInflate", "updateBackgroundColors")) {
                for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(m, "$className.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val rowView = chain.thisObject as? View ?: return@runCatching
                            trackedNotifRows[rowView] = true
                            applyRowBackgroundAlpha(rowView, configStore.current)
                        }
                        res
                    }
                }
            }
        }
    }

    private fun installScrimControllerHooks() {
        for (className in SCRIM_CONTROLLER_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(SystemUI) Matched ScrimController: $className")

            for (m in NovaReflectionUtil.findMethodsByName(cls, "updateScrimColor")) {
                val params = m.parameterTypes
                if (params.size >= 2 &&
                    View::class.java.isAssignableFrom(params[0]) &&
                    params[1] == Float::class.javaPrimitiveType
                ) {
                    safeHook(m, "$className.updateScrimColor") { chain ->
                        val controller = chain.thisObject
                        if (controller != null && scrimControllerRef?.get() !== controller) {
                            scrimControllerRef = WeakReference(controller)
                        }

                        val cfg = configStore.current
                        val scale = GlassStyleCalculator.resolveScrimScale(cfg)
                        if (scale >= 0.999f || controller == null) {
                            return@safeHook chain.proceed()
                        }

                        val scrimView = chain.getArg(0) as? View
                        val origAlpha = (chain.getArg(1) as? Float) ?: return@safeHook chain.proceed()
                        val tintColor = if (params.size >= 3) (chain.getArg(2) as? Int) else null

                        if (shouldScaleScrim(controller, scrimView, origAlpha, tintColor)) {
                            val newAlpha = GlassStyleCalculator.applyScrimScale(origAlpha, scale)
                            val args = chain.args.toTypedArray()
                            args[1] = newAlpha
                            chain.proceed(args)
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }
        }
    }

    private fun installShadeWindowHooks() {
        for (className in SHADE_WINDOW_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(SystemUI) Matched NotificationShadeWindowView: $className")

            // Strictly hook only declared SystemUI methods (never climb to android.view.View, D-03).
            val attachMethod = NovaReflectionUtil.findDeclaredMethodExact(cls, "onAttachedToWindow")
            if (attachMethod != null) {
                safeHook(attachMethod, "$className.onAttachedToWindow") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        if (cls.isInstance(view)) {
                            lastKnownDarkMode = NovaReflectionUtil.isDarkMode(view.context)
                        }
                    }
                    res
                }
            }

            val cfgMethod = NovaReflectionUtil.findDeclaredMethodExact(
                cls,
                "onConfigurationChanged",
                Configuration::class.java
            )
            if (cfgMethod != null) {
                safeHook(cfgMethod, "$className.onConfigurationChanged") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View
                        if (view == null || !cls.isInstance(view)) return@runCatching
                        val newConfig = chain.args.firstOrNull { it is Configuration } as? Configuration
                        if (newConfig != null) {
                            val darkNow = NovaReflectionUtil.isDarkMode(newConfig)
                            if (lastKnownDarkMode != darkNow) {
                                lastKnownDarkMode = darkNow
                                applyConfigLive(configStore.current, reason = "systemui_config:$darkNow")
                            }
                        }
                    }
                    res
                }
            }
        }
    }

    /**
     * 5-fuse fail-closed OLED AOD / screen-off scrim safety guard (S-01 / S-02).
     * Never scales opaque (alpha >= 0.95f) or pure-black (alpha >= 0.92f) curtains,
     * never runs during AOD / OFF / PULSING / DREAMING / KEYGUARD / BOUNCER / non-interactive
     * / blank-screen states, and never touches mScrimInFront.
     */
    private fun shouldScaleScrim(
        controller: Any,
        scrimView: View?,
        origAlpha: Float,
        tintColor: Int?
    ): Boolean {
        // Fuse 1: Hard alpha ceiling applied unconditionally BEFORE checking mScrimBehind!
        if (!origAlpha.isFinite() || origAlpha <= 0.01f || origAlpha >= 0.95f) return false
        if (tintColor == Color.BLACK && origAlpha >= 0.92f) return false

        // Fuse 2: Strict allowlist (UNLOCKED or SHADE_LOCKED only; null/unknown fails closed).
        val stateName = NovaReflectionUtil.getFieldValue(controller, "mState")?.toString()
        if (!ColorOsClassMatcher.isDimAdjustableScrimState(stateName)) {
            return false
        }

        // Fuse 3: Hardware screen-on, blank-screen & proximity/wake-lock curtains.
        if (NovaReflectionUtil.getBooleanField(controller, "mBlankScreen") == true) return false
        if (NovaReflectionUtil.getBooleanField(controller, "mScreenOn") == false) return false
        if (NovaReflectionUtil.getBooleanField(controller, "mWakeLockScreenSensorActive") == true) return false
        val pm = scrimView?.context?.getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return false

        // Fuse 4: In UNLOCKED state, only dim when notification shade / QS is actually expanded.
        if (stateName.equals("UNLOCKED", ignoreCase = true)) {
            val expansion = (NovaReflectionUtil.getFieldValue(controller, "mRawPanelExpansionFraction") as? Float)
                ?: (NovaReflectionUtil.getFieldValue(controller, "mPanelExpansionFraction") as? Float)
            if (expansion != null && expansion <= 0.02f) {
                return false
            }
        }

        // Fuse 5: Never touch mScrimInFront; only allow mScrimBehind / mNotificationsScrim.
        val scrimBehind = NovaReflectionUtil.getFieldValue(controller, "mScrimBehind")
        val notifScrim = NovaReflectionUtil.getFieldValue(controller, "mNotificationsScrim")
        val scrimInFront = NovaReflectionUtil.getFieldValue(controller, "mScrimInFront")

        if (scrimBehind != null || notifScrim != null) {
            if (scrimView === scrimInFront) return false
            return scrimView === scrimBehind || scrimView === notifScrim
        }

        return origAlpha < 0.92f
    }

    private fun isDimmedBackgroundView(bgView: View): Boolean {
        val parent = bgView.parent as? View ?: return false
        val dimmed = NovaReflectionUtil.getFieldValue(parent, "mBackgroundDimmed")
        return dimmed === bgView
    }

    private fun resolveOwningRow(bgView: View): View? {
        var cur = bgView.parent
        var depth = 0
        while (cur is View && depth < 3) {
            val simple = ColorOsClassMatcher.simpleClassName(cur.javaClass.name).lowercase()
            if (simple.contains("expandablenotificationrow") || simple.contains("activatablenotificationview")) {
                return cur
            }
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun invokeNoArgBoolean(target: Any, methodName: String): Boolean? {
        val m = NovaReflectionUtil.findMethodExact(target.javaClass, methodName) ?: return null
        return runCatching { m.invoke(target) as? Boolean }.getOrNull()
    }

    private fun isExemptNotificationRow(rowView: View?, bgView: View): Boolean {
        if (rowView == null) return false

        // Exempt floating Heads-Up banners so foreground readability is never degraded (N-01).
        if (invokeNoArgBoolean(rowView, "isPinned") == true ||
            invokeNoArgBoolean(rowView, "isHeadsUp") == true
        ) {
            return true
        }

        // Exempt collapsed or hidden grouped child rows to avoid double-layered dark blocks (N-01).
        if (invokeNoArgBoolean(rowView, "isChildInGroup") == true) {
            val drawableAlpha = (NovaReflectionUtil.getFieldValue(bgView, "mDrawableAlpha") as? Int) ?: 255
            if (bgView.visibility != View.VISIBLE || bgView.alpha < 0.05f || drawableAlpha < 12) {
                return true
            }
        }

        // Exempt colorized, promoted ongoing (Live Alerts / Fluid Cloud), and MediaStyle cards (N-03).
        if (invokeNoArgBoolean(rowView, "isColorized") == true ||
            invokeNoArgBoolean(rowView, "isPromotedOngoing") == true
        ) {
            return true
        }

        val entry = runCatching {
            NovaReflectionUtil.findMethodExact(rowView.javaClass, "getEntry")?.invoke(rowView)
        }.getOrNull() ?: NovaReflectionUtil.getFieldValue(rowView, "mEntry")
        if (entry != null) {
            val sbn = (runCatching {
                NovaReflectionUtil.findMethodExact(entry.javaClass, "getSbn")?.invoke(entry)
            }.getOrNull() ?: NovaReflectionUtil.getFieldValue(entry, "mSbn")) as? StatusBarNotification
            val notification = sbn?.notification
            if (notification != null) {
                val extras = notification.extras
                val template = extras?.getString(Notification.EXTRA_TEMPLATE).orEmpty()
                if (template.contains("MediaStyle", ignoreCase = true) ||
                    template.contains("DecoratedMediaCustomViewStyle", ignoreCase = true)
                ) {
                    return true
                }
                if (extras?.getBoolean(Notification.EXTRA_COLORIZED, false) == true) {
                    return true
                }
            }
        }

        return false
    }

    private fun applyRowBackgroundAlpha(rowView: View, cfg: GlassConfig) {
        // Strictly ONLY style mBackgroundNormal — NEVER touch mBackgroundDimmed (N-01).
        val bgNormal = NovaReflectionUtil.getFieldValue(rowView, "mBackgroundNormal") as? View
        if (bgNormal != null) {
            val tracked = trackedNotifBgViews.getOrPut(bgNormal) { TrackedNormalBg() }
            applyNotificationBgStyle(bgNormal, tracked, cfg)
        }
    }

    private fun applyNotificationBgStyle(bgView: View, tracked: TrackedNormalBg, cfg: GlassConfig) {
        if (isDimmedBackgroundView(bgView)) return

        val drawable = NovaReflectionUtil.getFieldValue(bgView, "mBackground") as? Drawable ?: return
        val systemDrawableAlpha = ((NovaReflectionUtil.getFieldValue(bgView, "mDrawableAlpha") as? Int) ?: 255)
            .coerceIn(0, 255)

        val alphaScale = GlassStyleCalculator.resolveNotificationCardAlpha(cfg)
        val owningRow = resolveOwningRow(bgView)
        val shouldApply = alphaScale < 0.999f &&
            bgView.visibility == View.VISIBLE &&
            bgView.alpha >= 0.05f &&
            systemDrawableAlpha >= 12 &&
            !isExemptNotificationRow(owningRow, bgView)

        if (shouldApply) {
            // Adjust mBackground Drawable alpha directly (never View.setAlpha) so ColorOS 16
            // hardware Backdrop Blur is never forced into an offscreen saveLayer (N-03).
            val targetByte = (systemDrawableAlpha * alphaScale).roundToInt().coerceIn(0, 255)
            if (drawable.alpha != targetByte) {
                drawable.alpha = targetByte
            }
            tracked.modifiedDrawableAlpha = true
            bgView.invalidate()
        } else if (tracked.modifiedDrawableAlpha) {
            tracked.modifiedDrawableAlpha = false
            if (drawable.alpha != systemDrawableAlpha) {
                drawable.alpha = systemDrawableAlpha
            }
            bgView.invalidate()
        }
    }

    private fun drawNotificationGlassRimIfEnabled(bgView: View, canvas: Canvas, cfg: GlassConfig) {
        if (!cfg.masterEnabled || !cfg.systemUiEnabled || !cfg.notificationGlassBorderEnabled) return
        if (isDimmedBackgroundView(bgView)) return
        if (bgView.visibility != View.VISIBLE || bgView.alpha < 0.05f) return

        // Do not draw a ghost border on placeholder/no-background rows (N-02).
        if (NovaReflectionUtil.getFieldValue(bgView, "mBackground") == null) return

        val width = bgView.width
        if (width <= 8) return

        // If mActualHeight is present and collapsed (<= 8px), do NOT fall back to full bgView.height (N-02).
        val rawActualHeight = NovaReflectionUtil.getFieldValue(bgView, "mActualHeight") as? Int
        if (rawActualHeight != null && rawActualHeight <= 8) return
        val actualHeight = rawActualHeight ?: bgView.height

        // Honor system swipe/fade mDrawableAlpha (0..255) (N-02).
        val drawableAlpha = ((NovaReflectionUtil.getFieldValue(bgView, "mDrawableAlpha") as? Int) ?: 255)
            .coerceIn(0, 255)
        if (drawableAlpha <= 4) return

        val clipTop = (NovaReflectionUtil.getFieldValue(bgView, "mClipTopAmount") as? Int)?.coerceAtLeast(0) ?: 0
        val clipBottom = (NovaReflectionUtil.getFieldValue(bgView, "mClipBottomAmount") as? Int)?.coerceAtLeast(0) ?: 0
        val bgTop = (NovaReflectionUtil.getFieldValue(bgView, "mBackgroundTop") as? Int)?.coerceAtLeast(0) ?: 0

        val top = max(clipTop, bgTop).toFloat()
        val bottom = (actualHeight - clipBottom).toFloat()
        val height = bottom - top
        if (height <= 8f) return

        // Prefer live View context dark mode over cached process dark mode (D-03).
        val isDark = NovaReflectionUtil.isDarkMode(bgView.context)
        val borderColor = GlassStyleCalculator.resolveNotificationBorderArgb(cfg, isDark)
        if (borderColor == 0) return

        val density = bgView.resources.displayMetrics.density
        val strokePx = (1.0f * density).coerceAtLeast(1f)
        val halfStroke = strokePx * 0.5f

        // Read AOSP Android 14-16 mCornerRadii[8] first, fallback to OEM mRadius, preserving 0f square corners (N-02).
        val cornerRadii = (NovaReflectionUtil.getFieldValue(bgView, "mCornerRadii") as? FloatArray)
            ?: (NovaReflectionUtil.getFieldValue(bgView, "mRadius") as? FloatArray)
        val maxRadius = min(width.toFloat(), height) * 0.5f

        if (cornerRadii != null && cornerRadii.size >= 8) {
            for (i in 0 until 8) {
                val r = cornerRadii[i]
                rimRadii[i] = if (r.isFinite() && r >= 0f) min(r, maxRadius) else 0f
            }
        } else if (cornerRadii != null && cornerRadii.isNotEmpty() && cornerRadii[0].isFinite() && cornerRadii[0] >= 0f) {
            val uniform = min(cornerRadii[0], maxRadius)
            for (i in 0 until 8) rimRadii[i] = uniform
        } else {
            val fallback = min(20f * density, maxRadius)
            for (i in 0 until 8) rimRadii[i] = fallback
        }

        val baseAlpha = Color.alpha(borderColor)
        val scaledAlpha = (baseAlpha * (drawableAlpha / 255f)).roundToInt().coerceIn(0, 255)
        if (scaledAlpha <= 0) return

        rimPaint.color = (borderColor and 0x00FFFFFF) or (scaledAlpha shl 24)
        rimPaint.strokeWidth = strokePx
        rimRect.set(halfStroke, top + halfStroke, width - halfStroke, bottom - halfStroke)
        rimPath.reset()
        rimPath.addRoundRect(rimRect, rimRadii, Path.Direction.CW)
        canvas.drawPath(rimPath, rimPaint)
    }

    private fun applyConfigLive(cfg: GlassConfig, reason: String) {
        mainHandler.post {
            val bgs: List<Pair<View, TrackedNormalBg>> = synchronized(trackedNotifBgViews) {
                trackedNotifBgViews.entries.map { it.key to it.value }
            }
            for ((bg, tracked) in bgs) {
                runCatching { applyNotificationBgStyle(bg, tracked, cfg) }
            }

            val rows = synchronized(trackedNotifRows) { trackedNotifRows.keys.toList() }
            for (row in rows) {
                runCatching { applyRowBackgroundAlpha(row, cfg) }
            }

            val controller = scrimControllerRef?.get()
            if (controller != null) {
                runCatching {
                    val schedule = NovaReflectionUtil.findMethodExact(controller.javaClass, "scheduleUpdate")
                    schedule?.invoke(controller)
                }
            }

            NovaLog.i(
                FEATURE,
                "(SystemUI) Live updated ($reason): bgViews=${bgs.size}, rows=${rows.size}, scrimController=${controller != null}"
            )
        }
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ) {
        val key = "${executable.declaringClass.name}#${executable.name}(${executable.parameterTypes.joinToString(",") { it.name }})"
        if (!hookedMethods.add(key)) return
        try {
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
        } catch (t: Throwable) {
            hookedMethods.remove(key)
            NovaLog.w(FEATURE, "(SystemUI) Hook skipped for $label: ${t.message}")
        }
    }
}
