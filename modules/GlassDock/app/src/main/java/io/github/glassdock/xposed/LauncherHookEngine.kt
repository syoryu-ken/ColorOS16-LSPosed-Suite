package io.github.glassdock.xposed

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.github.glassdock.graphics.GlassDockDrawable
import io.github.glassdock.model.ColorOsClassMatcher
import io.github.glassdock.model.GlassConfig
import io.github.glassdock.model.GlassStyleCalculator
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ColorOS 15/16 Launcher hook engine (`com.android.launcher`).
 *
 * Features:
 * 1) Floating Glassmorphism Dock Pill (adaptive Light/Dark tint, radius, margins, rim highlight, shadow)
 * 2) Desktop Icon Label hiding (workspace & hotseat only; preserves App Drawer & Search labels)
 * 3) Desktop Page Indicator Dots hiding
 * 4) Desktop Icon uniform scale fine-tuning (85%–115%)
 *
 * All changes react LIVE to RemotePreferences updates and Dark/Light Configuration changes.
 */
internal class LauncherHookEngine(
    private val xposed: XposedInterface,
    private val classLoader: ClassLoader,
    private val configStore: RemoteConfigStore
) {

    companion object {
        private val HOTSEAT_CLASS_CANDIDATES = listOf(
            "com.android.launcher3.Hotseat",
            "com.android.launcher3.OplusHotseat",
            "com.oplus.launcher.Hotseat",
            "com.oplus.launcher.OplusHotseat",
            "com.android.launcher.Hotseat",
            "com.android.launcher.OplusHotseat"
        )

        private val LAUNCHER_CLASS_CANDIDATES = listOf(
            "com.android.launcher3.Launcher",
            "com.android.launcher3.OplusLauncher",
            "com.oplus.launcher.OplusLauncher",
            "com.android.launcher.Launcher"
        )

        private val BUBBLE_TEXT_CANDIDATES = listOf(
            "com.android.launcher3.BubbleTextView",
            "com.android.launcher3.views.BubbleTextView",
            "com.android.launcher3.OplusBubbleTextView",
            "com.oplus.launcher.BubbleTextView",
            "com.oplus.launcher.OplusBubbleTextView"
        )

        private val PAGE_INDICATOR_CANDIDATES = listOf(
            "com.android.launcher3.pageindicators.PageIndicatorDots",
            "com.android.launcher3.pageindicators.WorkspacePageIndicator",
            "com.oplus.launcher.pageindicators.OplusPageIndicator",
            "com.android.launcher3.OplusPageIndicator"
        )
    }

    private enum class ViewRole {
        NONE,
        HOTSEAT,
        BUBBLE_ICON,
        FOLDER_ICON,
        PAGE_INDICATOR
    }

    private class TrackedDock(
        val originalBackground: Drawable?,
        val glassDrawable: GlassDockDrawable,
        val layoutListener: View.OnLayoutChangeListener
    )

    private class TrackedIcon(
        val originalTextColors: ColorStateList?,
        val originalScaleX: Float,
        val originalScaleY: Float,
        var labelCurrentlyHidden: Boolean = false
    )

    private class TrackedIndicator(
        val originalVisibility: Int,
        val originalAlpha: Float
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val classRoleCache = ConcurrentHashMap<Class<*>, ViewRole>()
    private val hookedMethods = ConcurrentHashMap.newKeySet<String>()
    private val hookedIndicatorClasses = ConcurrentHashMap.newKeySet<Class<*>>()

    private val trackedDocks = Collections.synchronizedMap(WeakHashMap<View, TrackedDock>())
    private val trackedIcons = Collections.synchronizedMap(WeakHashMap<View, TrackedIcon>())
    private val trackedIndicators = Collections.synchronizedMap(WeakHashMap<View, TrackedIndicator>())

    private val appConfigRegistered = AtomicBoolean(false)

    @Volatile
    private var lastKnownDarkMode: Boolean? = null

    // Strong reference so Application.registerComponentCallbacks doesn't lose our observer
    private val appComponentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            handleConfigurationChanged(newConfig, "Application.ComponentCallbacks")
        }

        override fun onLowMemory() = Unit
    }

    fun install() {
        configStore.addOnChangeListener { updated ->
            applyConfigToAllTrackedViews(updated, reason = "remote_pref_update")
        }

        installUniversalViewAttachHook()
        installLauncherActivityHooks()
        installHotseatExplicitHooks()
        installBubbleTextExplicitHooks()
        installPageIndicatorExplicitHooks()

        GlassLog.i("[Launcher] Installed ${hookedMethods.size} protective hooks")
    }

    private fun installUniversalViewAttachHook() {
        val viewAttach = ReflectionUtil.findMethodExact(View::class.java, "onAttachedToWindow")
        if (viewAttach != null) {
            safeHook(viewAttach, "View.onAttachedToWindow") { chain ->
                val res = chain.proceed()
                runCatching {
                    val view = chain.thisObject as? View ?: return@runCatching
                    inspectAndTrackView(view)
                }
                res
            }
        }

        val viewConfigChanged = ReflectionUtil.findMethodExact(
            View::class.java,
            "dispatchConfigurationChanged",
            Configuration::class.java
        )
        if (viewConfigChanged != null) {
            safeHook(viewConfigChanged, "View.dispatchConfigurationChanged") { chain ->
                val res = chain.proceed()
                runCatching {
                    val view = chain.thisObject as? View ?: return@runCatching
                    if (trackedDocks.containsKey(view)) {
                        val cfg = chain.getArg(0) as? Configuration
                        if (cfg != null) {
                            handleConfigurationChanged(cfg, "Hotseat.dispatchConfigurationChanged")
                        }
                    }
                }
                res
            }
        }
    }

    private fun installLauncherActivityHooks() {
        for (className in LAUNCHER_CLASS_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[Launcher] Matched launcher class: $className")

            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "onCreate")) {
                safeHook(m, "$className.onCreate") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val ctx = chain.thisObject as? Context
                        if (ctx != null) {
                            ensureAppConfigObserver(ctx)
                            lastKnownDarkMode = ReflectionUtil.isDarkMode(ctx)
                            GlassLog.i("[Launcher] Launcher.onCreate (darkMode=$lastKnownDarkMode)")
                        }
                    }
                    res
                }
            }

            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "onConfigurationChanged")) {
                safeHook(m, "$className.onConfigurationChanged") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val cfg = chain.args.firstOrNull { it is Configuration } as? Configuration
                        if (cfg != null) {
                            handleConfigurationChanged(cfg, "$className.onConfigurationChanged")
                        }
                    }
                    res
                }
            }
        }
    }

    private fun installHotseatExplicitHooks() {
        for (className in HOTSEAT_CLASS_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[Launcher] Matched explicit Hotseat class: $className")

            for (methodName in listOf("onFinishInflate", "onAttachedToWindow")) {
                for (m in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(m, "$className.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            trackAndStyleDock(view, "explicit:$methodName")
                        }
                        res
                    }
                }
            }

            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "onLayout")) {
                safeHook(m, "$className.onLayout") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        val tracked = trackedDocks[view]
                        if (tracked != null) {
                            ensureDockDrawableAttached(view, tracked, configStore.current)
                            tracked.glassDrawable.refreshHostGeometry()
                        } else {
                            trackAndStyleDock(view, "explicit:onLayout")
                        }
                    }
                    res
                }
            }
        }
    }

    private fun installBubbleTextExplicitHooks() {
        for (className in BUBBLE_TEXT_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[Launcher] Matched BubbleTextView class: $className")

            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "setTextVisibility")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Boolean::class.javaPrimitiveType) {
                    safeHook(m, "$className.setTextVisibility") { chain ->
                        val view = chain.thisObject as? View
                        val cfg = configStore.current
                        val shouldForceHide = view != null &&
                            cfg.masterEnabled &&
                            cfg.hideDesktopIconLabels &&
                            isDesktopWorkspaceOrHotseatView(view)
                        if (shouldForceHide) {
                            chain.proceed(arrayOf<Any?>(false))
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }

            for (methodName in listOf(
                "applyFromWorkspaceItem",
                "applyFromItemInfo",
                "applyFromShortcutInfo",
                "applyLabel",
                "setTextColor"
            )) {
                for (m in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(m, "$className.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            if (view.isAttachedToWindow) {
                                trackAndStyleIcon(view)
                            }
                        }
                        res
                    }
                }
            }
        }
    }

    private fun installPageIndicatorExplicitHooks() {
        for (className in PAGE_INDICATOR_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            GlassLog.i("[Launcher] Matched PageIndicator class: $className")
            hookIndicatorClassOnce(cls)
        }
    }

    private fun hookIndicatorClassOnce(cls: Class<*>) {
        if (!hookedIndicatorClasses.add(cls)) return

        for (m in ReflectionUtil.findMethodsByName(cls, "setVisibility")) {
            if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                safeHook(m, "${cls.simpleName}.setVisibility") { chain ->
                    val view = chain.thisObject as? View
                    val cfg = configStore.current
                    if (view != null && cfg.masterEnabled && cfg.hidePageIndicator && isDesktopPageIndicator(view)) {
                        chain.proceed(arrayOf<Any?>(View.INVISIBLE))
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        for (m in ReflectionUtil.findMethodsByName(cls, "setAlpha")) {
            if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Float::class.javaPrimitiveType) {
                safeHook(m, "${cls.simpleName}.setAlpha") { chain ->
                    val view = chain.thisObject as? View
                    val cfg = configStore.current
                    if (view != null && cfg.masterEnabled && cfg.hidePageIndicator && isDesktopPageIndicator(view)) {
                        chain.proceed(arrayOf<Any?>(0f))
                    } else {
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun inspectAndTrackView(view: View) {
        val role = classifyView(view)
        when (role) {
            ViewRole.HOTSEAT -> {
                ensureAppConfigObserver(view.context)
                trackAndStyleDock(view, "attach:${view.javaClass.simpleName}")
            }
            ViewRole.BUBBLE_ICON, ViewRole.FOLDER_ICON -> {
                trackAndStyleIcon(view)
            }
            ViewRole.PAGE_INDICATOR -> {
                hookIndicatorClassOnce(view.javaClass)
                trackAndStyleIndicator(view)
            }
            ViewRole.NONE -> Unit
        }
    }

    private fun classifyView(view: View): ViewRole {
        val cls = view.javaClass
        val cached = classRoleCache[cls]
        if (cached != null) {
            if (cached != ViewRole.NONE) return cached
            // Fall through only for generic ViewGroups with explicit Hotseat/PageIndicator resource IDs
            if (view.id != View.NO_ID) {
                val idName = ReflectionUtil.safeResourceEntryName(view)
                if (ColorOsClassMatcher.isHotseatOrDockClass(cls.name, idName)) return ViewRole.HOTSEAT
                if (ColorOsClassMatcher.isPageIndicatorClass(cls.name, idName)) return ViewRole.PAGE_INDICATOR
            }
            return ViewRole.NONE
        }

        val name = cls.name
        val idName = ReflectionUtil.safeResourceEntryName(view)
        val role = when {
            view is ViewGroup && ColorOsClassMatcher.isHotseatOrDockClass(name, idName) -> ViewRole.HOTSEAT
            ColorOsClassMatcher.isBubbleTextViewClass(name) -> ViewRole.BUBBLE_ICON
            ColorOsClassMatcher.isFolderIconClass(name) -> ViewRole.FOLDER_ICON
            ColorOsClassMatcher.isPageIndicatorClass(name, idName) -> ViewRole.PAGE_INDICATOR
            else -> ViewRole.NONE
        }

        // Only cache class-based decisions (not resource-ID-only matches on generic FrameLayout/LinearLayout)
        val idOnly = role != ViewRole.NONE &&
            !ColorOsClassMatcher.isHotseatOrDockClass(name, null) &&
            !ColorOsClassMatcher.isBubbleTextViewClass(name) &&
            !ColorOsClassMatcher.isFolderIconClass(name) &&
            !ColorOsClassMatcher.isPageIndicatorClass(name, null)
        if (!idOnly) {
            classRoleCache[cls] = role
        }
        return role
    }

    private fun trackAndStyleDock(view: View, source: String) {
        if (view !is ViewGroup) return
        val cfg = configStore.current
        val isDark = resolveDarkMode(view.context)
        val density = view.resources.displayMetrics.density

        val existing = trackedDocks[view]
        if (existing == null) {
            val style = GlassStyleCalculator.resolveDockGlass(cfg, isDark)
            val drawable = GlassDockDrawable(style, density, hostView = view)
            val layoutListener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val cur = trackedDocks[v] ?: return@OnLayoutChangeListener
                cur.glassDrawable.refreshHostGeometry()
            }
            view.addOnLayoutChangeListener(layoutListener)
            val tracked = TrackedDock(
                originalBackground = view.background,
                glassDrawable = drawable,
                layoutListener = layoutListener
            )
            trackedDocks[view] = tracked
            GlassLog.i("[Launcher] Tracked Dock view: ${view.javaClass.name} (id=${ReflectionUtil.safeResourceEntryName(view)}, source=$source, dark=$isDark)")
            applyDockStyle(view, tracked, cfg, isDark)
        } else {
            applyDockStyle(view, existing, cfg, isDark)
        }
    }

    private fun applyDockStyle(view: View, tracked: TrackedDock, cfg: GlassConfig, isDark: Boolean) {
        val active = cfg.masterEnabled && cfg.dockEnabled
        if (active) {
            val density = view.resources.displayMetrics.density
            val style = GlassStyleCalculator.resolveDockGlass(cfg, isDark)
            tracked.glassDrawable.updateStyle(style, density)
            ensureDockDrawableAttached(view, tracked, cfg)
            view.post {
                tracked.glassDrawable.refreshHostGeometry()
                view.invalidate()
            }
        } else {
            if (view.background === tracked.glassDrawable) {
                view.background = tracked.originalBackground
                view.invalidate()
            }
        }
    }

    private fun ensureDockDrawableAttached(view: View, tracked: TrackedDock, cfg: GlassConfig) {
        if (cfg.masterEnabled && cfg.dockEnabled) {
            if (view.background !== tracked.glassDrawable) {
                view.background = tracked.glassDrawable
            }
            if (view.willNotDraw()) {
                view.setWillNotDraw(false)
            }
        }
    }

    private fun trackAndStyleIcon(view: View) {
        if (!isDesktopWorkspaceOrHotseatView(view)) return

        val tracked = trackedIcons.getOrPut(view) {
            val origColors = (view as? TextView)?.textColors
            val origSX = if (view.scaleX in 0.5f..1.5f) view.scaleX else 1.0f
            val origSY = if (view.scaleY in 0.5f..1.5f) view.scaleY else 1.0f
            TrackedIcon(origColors, origSX, origSY)
        }
        applyIconTweaks(view, tracked, configStore.current)
    }

    private fun applyIconTweaks(view: View, tracked: TrackedIcon, cfg: GlassConfig) {
        // 1) Desktop icon label hiding (only on workspace/hotseat TextView icons, never drawer/search)
        if (view is TextView) {
            val shouldHide = cfg.masterEnabled && cfg.hideDesktopIconLabels
            if (shouldHide) {
                if (!tracked.labelCurrentlyHidden || view.currentTextColor != Color.TRANSPARENT) {
                    tracked.labelCurrentlyHidden = true
                    invokeTextVisibilityIfPresent(view, false)
                    view.setTextColor(Color.TRANSPARENT)
                    view.invalidate()
                }
            } else if (tracked.labelCurrentlyHidden) {
                tracked.labelCurrentlyHidden = false
                if (tracked.originalTextColors != null) {
                    view.setTextColor(tracked.originalTextColors)
                }
                invokeTextVisibilityIfPresent(view, true)
                view.invalidate()
            }
        }

        // 2) Uniform desktop icon scale (85%–115%)
        val factor = GlassStyleCalculator.resolveIconScaleFactor(cfg)
        val targetSX = tracked.originalScaleX * factor
        val targetSY = tracked.originalScaleY * factor
        // Guard against interfering with 0-scale pop-in animations
        if (view.scaleX > 0.25f && view.scaleY > 0.25f) {
            if (kotlin.math.abs(view.scaleX - targetSX) > 0.004f ||
                kotlin.math.abs(view.scaleY - targetSY) > 0.004f
            ) {
                view.scaleX = targetSX
                view.scaleY = targetSY
            }
        }
    }

    private fun invokeTextVisibilityIfPresent(view: View, visible: Boolean) {
        runCatching {
            val m: Method? = ReflectionUtil.findMethodExact(
                view.javaClass,
                "setTextVisibility",
                Boolean::class.javaPrimitiveType!!
            )
            m?.invoke(view, visible)
        }
    }

    private fun trackAndStyleIndicator(view: View) {
        if (!isDesktopPageIndicator(view)) return
        val tracked = trackedIndicators.getOrPut(view) {
            TrackedIndicator(
                originalVisibility = if (view.visibility == View.GONE) View.GONE else View.VISIBLE,
                originalAlpha = if (view.alpha > 0.05f) view.alpha else 1.0f
            )
        }
        applyIndicatorTweaks(view, tracked, configStore.current)
    }

    private fun applyIndicatorTweaks(view: View, tracked: TrackedIndicator, cfg: GlassConfig) {
        val hide = cfg.masterEnabled && cfg.hidePageIndicator
        if (hide) {
            if (view.alpha != 0f) view.alpha = 0f
            if (view.visibility != View.INVISIBLE) view.visibility = View.INVISIBLE
        } else {
            if (view.alpha != tracked.originalAlpha) view.alpha = tracked.originalAlpha
            if (view.visibility != tracked.originalVisibility) view.visibility = tracked.originalVisibility
        }
    }

    private fun isDesktopWorkspaceOrHotseatView(view: View): Boolean {
        var foundWorkspaceOrHotseat = false
        var current = view.parent
        var depth = 0
        while (current is View && depth < 12) {
            val clsName = current.javaClass.name
            val idName = ReflectionUtil.safeResourceEntryName(current)
            if (ColorOsClassMatcher.isExcludedIconContainerAncestor(clsName, idName)) {
                return false
            }
            if (ColorOsClassMatcher.isWorkspaceOrHotseatAncestor(clsName, idName)) {
                foundWorkspaceOrHotseat = true
            }
            current = current.parent
            depth++
        }
        return foundWorkspaceOrHotseat
    }

    private fun isDesktopPageIndicator(view: View): Boolean {
        var current = view.parent
        var depth = 0
        while (current is View && depth < 8) {
            val clsName = current.javaClass.name
            val idName = ReflectionUtil.safeResourceEntryName(current)
            if (ColorOsClassMatcher.isExcludedIconContainerAncestor(clsName, idName)) {
                return false
            }
            current = current.parent
            depth++
        }
        return true
    }

    private fun ensureAppConfigObserver(context: Context?) {
        val appCtx = context?.applicationContext ?: return
        if (appConfigRegistered.compareAndSet(false, true)) {
            runCatching {
                appCtx.registerComponentCallbacks(appComponentCallbacks)
                GlassLog.i("[Launcher] Registered Application ComponentCallbacks for Day/Night detection")
            }
        }
    }

    private fun handleConfigurationChanged(newConfig: Configuration, source: String) {
        val darkNow = ReflectionUtil.isDarkMode(newConfig)
        val prev = lastKnownDarkMode
        if (prev != null && prev == darkNow) return
        lastKnownDarkMode = darkNow
        GlassLog.i("[Launcher] Night mode changed: $prev -> $darkNow ($source)")
        mainHandler.post {
            applyConfigToAllTrackedViews(configStore.current, reason = "config_changed:$darkNow")
        }
    }

    private fun resolveDarkMode(context: Context?): Boolean {
        val ctxDark = ReflectionUtil.isDarkMode(context)
        return lastKnownDarkMode ?: ctxDark
    }

    private fun applyConfigToAllTrackedViews(cfg: GlassConfig, reason: String) {
        val docksSnapshot: List<Pair<View, TrackedDock>> = synchronized(trackedDocks) {
            trackedDocks.entries.map { it.key to it.value }
        }
        for ((view, tracked) in docksSnapshot) {
            runCatching {
                val isDark = resolveDarkMode(view.context)
                applyDockStyle(view, tracked, cfg, isDark)
            }
        }

        val iconsSnapshot: List<Pair<View, TrackedIcon>> = synchronized(trackedIcons) {
            trackedIcons.entries.map { it.key to it.value }
        }
        for ((view, tracked) in iconsSnapshot) {
            runCatching {
                if (isDesktopWorkspaceOrHotseatView(view)) {
                    applyIconTweaks(view, tracked, cfg)
                }
            }
        }

        val indicatorsSnapshot: List<Pair<View, TrackedIndicator>> = synchronized(trackedIndicators) {
            trackedIndicators.entries.map { it.key to it.value }
        }
        for ((view, tracked) in indicatorsSnapshot) {
            runCatching {
                applyIndicatorTweaks(view, tracked, cfg)
            }
        }

        GlassLog.i(
            "[Launcher] Refreshed tracked views ($reason): " +
                "docks=${docksSnapshot.size}, icons=${iconsSnapshot.size}, indicators=${indicatorsSnapshot.size}"
        )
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
            GlassLog.w("[Launcher] Hook skipped for $label: ${t.message}")
        }
    }
}
