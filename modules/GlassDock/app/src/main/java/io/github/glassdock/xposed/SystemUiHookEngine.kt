package io.github.glassdock.xposed

import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.glassdock.model.ColorOsClassMatcher
import io.github.glassdock.model.GlassConfig
import io.github.glassdock.model.GlassStyleCalculator
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min

/**
 * ColorOS 15/16 SystemUI hook engine (`com.android.systemui`).
 *
 * Features:
 * 1) Notification card background translucency (60%–100%) + crisp 1dp adaptive glass rim border
 * 2) Control Center / Notification Shade scrim dim scaling (30%–100%) so wallpaper glows through
 *    (strictly preserves AOD / screen-off black scrims)
 */
internal class SystemUiHookEngine(
    private val xposed: XposedInterface,
    private val classLoader: ClassLoader,
    private val configStore: RemoteConfigStore
) {

    companion object {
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

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hookedMethods = ConcurrentHashMap.newKeySet<String>()

    private val trackedNotifBgViews = Collections.synchronizedMap(WeakHashMap<View, Boolean>())
    private val trackedNotifRows = Collections.synchronizedMap(WeakHashMap<View, Boolean>())

    @Volatile
    private var scrimControllerRef: WeakReference<Any>? = null

    @Volatile
    private var lastKnownDarkMode: Boolean? = null

    // Reusable UI-thread drawing helpers for zero-allocation glass rim rendering on notification cards
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rimRect = RectF()

    fun install() {
        configStore.addOnChangeListener { updated ->
            applyConfigLive(updated, reason = "remote_pref_update")
        }

        installNotificationCardHooks()
        installScrimControllerHooks()
        installShadeWindowHooks()

        GlassLog.i("[SystemUI] Installed ${hookedMethods.size} protective hooks")
    }

    private fun installNotificationCardHooks() {
        // 1) NotificationBackgroundView: direct card background alpha + subtle 1dp glass border
        for (className in NOTIFICATION_BG_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[SystemUI] Matched NotificationBackgroundView: $className")

            for (methodName in listOf("onFinishInflate", "setCustomBackground", "setTint")) {
                for (m in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(m, "$className.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val bgView = chain.thisObject as? View ?: return@runCatching
                            trackedNotifBgViews[bgView] = true
                            applyNotificationBgStyle(bgView, configStore.current)
                        }
                        res
                    }
                }
            }

            // Draw crisp 1dp adaptive glass rim border cleanly on top of notification card background
            val onDrawMethod = ReflectionUtil.findMethodExact(cls, "onDraw", Canvas::class.java)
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

        // 2) ActivatableNotificationView: re-apply after SystemUI updates theme/background colors
        for (className in ACTIVATABLE_VIEW_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[SystemUI] Matched ActivatableNotificationView: $className")

            for (methodName in listOf("onFinishInflate", "updateBackgroundColors")) {
                for (m in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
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

        // 3) ExpandableNotificationRow: ensure freshly inflated rows get styled immediately
        for (className in NOTIFICATION_ROW_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[SystemUI] Matched ExpandableNotificationRow: $className")

            for (methodName in listOf("onFinishInflate", "updateBackgroundColors")) {
                for (m in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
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
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[SystemUI] Matched ScrimController: $className")

            for (m in ReflectionUtil.findMethodsByName(cls, "updateScrimColor")) {
                val params = m.parameterTypes
                // Standard signature: updateScrimColor(View scrim, float alpha, int tint)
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

                        if (shouldScaleScrim(controller, scrimView, origAlpha)) {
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
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[SystemUI] Matched NotificationShadeWindowView: $className")

            for (m in ReflectionUtil.findMethodsByName(cls, "onAttachedToWindow")) {
                safeHook(m, "$className.onAttachedToWindow") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        lastKnownDarkMode = ReflectionUtil.isDarkMode(view.context)
                    }
                    res
                }
            }

            for (m in ReflectionUtil.findMethodsByName(cls, "onConfigurationChanged")) {
                safeHook(m, "$className.onConfigurationChanged") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val newConfig = chain.args.firstOrNull { it is Configuration } as? Configuration
                        if (newConfig != null) {
                            val darkNow = ReflectionUtil.isDarkMode(newConfig)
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

    private fun shouldScaleScrim(controller: Any, scrimView: View?, origAlpha: Float): Boolean {
        if (origAlpha <= 0.01f) return false

        // Guard against dimming AOD / screen-off / pulsing blackouts
        val stateName = ReflectionUtil.getFieldValue(controller, "mState")?.toString()
        if (!ColorOsClassMatcher.isDimAdjustableScrimState(stateName)) {
            return false
        }

        val scrimBehind = ReflectionUtil.getFieldValue(controller, "mScrimBehind")
        val notifScrim = ReflectionUtil.getFieldValue(controller, "mNotificationsScrim")
        val scrimInFront = ReflectionUtil.getFieldValue(controller, "mScrimInFront")

        if (scrimBehind != null || notifScrim != null) {
            if (scrimView === scrimInFront) return false
            return scrimView === scrimBehind || scrimView === notifScrim
        }

        // Conservative fallback if OEM renamed fields: never scale full-opaque 1.0f screen-off curtains
        return origAlpha < 0.96f
    }

    private fun applyRowBackgroundAlpha(rowView: View, cfg: GlassConfig) {
        val bgNormal = ReflectionUtil.getFieldValue(rowView, "mBackgroundNormal") as? View
        val bgDimmed = ReflectionUtil.getFieldValue(rowView, "mBackgroundDimmed") as? View

        if (bgNormal != null) {
            trackedNotifBgViews[bgNormal] = true
            applyNotificationBgStyle(bgNormal, cfg)
        }
        if (bgDimmed != null) {
            trackedNotifBgViews[bgDimmed] = true
            applyNotificationBgStyle(bgDimmed, cfg)
        }

        // Graceful fallback if OEM row lacks mBackgroundNormal
        if (bgNormal == null && bgDimmed == null) {
            val alpha = GlassStyleCalculator.resolveNotificationCardAlpha(cfg)
            val bg = rowView.background
            if (bg != null) {
                bg.mutate().alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            }
        }
    }

    private fun applyNotificationBgStyle(bgView: View, cfg: GlassConfig) {
        val alpha = GlassStyleCalculator.resolveNotificationCardAlpha(cfg)
        if (kotlin.math.abs(bgView.alpha - alpha) > 0.005f) {
            bgView.alpha = alpha
        }
        bgView.invalidate()
    }

    private fun drawNotificationGlassRimIfEnabled(bgView: View, canvas: Canvas, cfg: GlassConfig) {
        if (!cfg.masterEnabled || !cfg.systemUiEnabled || !cfg.notificationGlassBorderEnabled) return

        val width = bgView.width
        if (width <= 8) return

        // Use NotificationBackgroundView's actual animated clip height (mActualHeight) when available
        val actualHeight = (ReflectionUtil.getFieldValue(bgView, "mActualHeight") as? Int)
            ?.takeIf { it > 8 }
            ?: bgView.height
        val clipTop = (ReflectionUtil.getFieldValue(bgView, "mClipTopAmount") as? Int)?.coerceAtLeast(0) ?: 0
        val clipBottom = (ReflectionUtil.getFieldValue(bgView, "mClipBottomAmount") as? Int)?.coerceAtLeast(0) ?: 0
        val top = clipTop.toFloat()
        val bottom = (actualHeight - clipBottom).toFloat()
        if (bottom - top <= 8f) return

        val isDark = lastKnownDarkMode ?: ReflectionUtil.isDarkMode(bgView.context)
        val borderColor = GlassStyleCalculator.resolveNotificationBorderArgb(cfg, isDark)
        if (borderColor == 0) return

        val density = bgView.resources.displayMetrics.density
        val strokePx = (1.0f * density).coerceAtLeast(1f)
        val halfStroke = strokePx * 0.5f

        val radiusArr = ReflectionUtil.getFieldValue(bgView, "mRadius") as? FloatArray
        val radiusPx = if (radiusArr != null && radiusArr.isNotEmpty() && radiusArr[0] > 0f) {
            radiusArr[0]
        } else {
            (20f * density)
        }
        val clampedRadius = min(radiusPx, (bottom - top) * 0.5f)

        rimPaint.color = borderColor
        rimPaint.strokeWidth = strokePx
        rimRect.set(halfStroke, top + halfStroke, width - halfStroke, bottom - halfStroke)
        canvas.drawRoundRect(rimRect, clampedRadius, clampedRadius, rimPaint)
    }

    private fun applyConfigLive(cfg: GlassConfig, reason: String) {
        mainHandler.post {
            val bgs = synchronized(trackedNotifBgViews) { trackedNotifBgViews.keys.toList() }
            for (bg in bgs) {
                runCatching { applyNotificationBgStyle(bg, cfg) }
            }

            val rows = synchronized(trackedNotifRows) { trackedNotifRows.keys.toList() }
            for (row in rows) {
                runCatching { applyRowBackgroundAlpha(row, cfg) }
            }

            val controller = scrimControllerRef?.get()
            if (controller != null) {
                runCatching {
                    val schedule = ReflectionUtil.findMethodExact(controller.javaClass, "scheduleUpdate")
                    schedule?.invoke(controller)
                }
            }

            GlassLog.i(
                "[SystemUI] Live updated ($reason): bgViews=${bgs.size}, rows=${rows.size}, " +
                    "scrimController=${controller != null}"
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
            GlassLog.w("[SystemUI] Hook skipped for $label: ${t.message}")
        }
    }
}
