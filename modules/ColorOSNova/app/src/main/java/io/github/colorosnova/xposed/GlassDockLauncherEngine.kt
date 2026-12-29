package io.github.colorosnova.xposed

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.glassdock.ColorOsClassMatcher
import io.github.colorosnova.model.glassdock.GlassConfig
import io.github.colorosnova.model.glassdock.GlassStyleCalculator
import io.github.colorosnova.render.GlassDockDrawable
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class GlassDockLauncherEngine(
    private val xposed: XposedInterface,
    private val classLoader: ClassLoader,
    private val configStore: GlassDockRemoteStore
) {

    companion object {
        private const val FEATURE = "GlassDock"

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
            "com.android.launcher3.uioverrides.QuickstepLauncher",
            "com.android.launcher3.OplusLauncher",
            "com.android.launcher3.StatefulActivity",
            "com.android.launcher3.BaseActivity",
            "com.oplus.launcher.OplusLauncher",
            "com.android.launcher.Launcher",
            "com.android.launcher.OplusLauncher"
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
        val layoutListener: View.OnLayoutChangeListener,
        var lastAppliedDarkMode: Boolean
    )

    private class TrackedIcon(
        var latestSystemTextColors: ColorStateList?,
        var systemWantedTextVisible: Boolean,
        var labelCurrentlyHidden: Boolean = false,
        var scaleCurrentlyModified: Boolean = false
    )

    private class TrackedIndicator(
        val originalVisibility: Int,
        val originalAlpha: Float,
        var currentlyHidden: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val classRoleCache = ConcurrentHashMap<Class<*>, ViewRole>()
    private val viewIdRoleCache = ConcurrentHashMap<Int, ViewRole>()
    private val hookedMethods = ConcurrentHashMap.newKeySet<String>()
    private val hookedIndicatorClasses = ConcurrentHashMap.newKeySet<Class<*>>()

    private val trackedDocks = Collections.synchronizedMap(WeakHashMap<View, TrackedDock>())
    private val trackedIcons = Collections.synchronizedMap(WeakHashMap<View, TrackedIcon>())
    private val trackedIndicators = Collections.synchronizedMap(WeakHashMap<View, TrackedIndicator>())

    private val appConfigRegistered = AtomicBoolean(false)

    private val applyingIconGuard = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private val applyingIndicatorGuard = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    @Volatile
    private var lastKnownDarkMode: Boolean? = null

    private val appComponentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            handleConfigurationChanged(newConfig, "Application.ComponentCallbacks")
        }

        override fun onLowMemory() = Unit
    }

    fun install() {
        configStore.addOnChangeListener { updated ->
            applyConfigToAllTrackedViews(updated, reason = "remote_pref_update", overrideDark = null)
        }

        installUniversalViewAttachHook()
        installLauncherActivityHooks()
        installHotseatExplicitHooks()
        installBubbleTextExplicitHooks()
        installPageIndicatorExplicitHooks()

        NovaLog.i(FEATURE, "(Launcher) Installed ${hookedMethods.size} protective hooks")
    }

    private fun installUniversalViewAttachHook() {
        val viewAttach = NovaReflectionUtil.findMethodExact(View::class.java, "onAttachedToWindow")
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
        // Never hook global View.dispatchConfigurationChanged (D-02): rely on Application
        // ComponentCallbacks, Launcher Activity hooks, and Hotseat.onConfigurationChanged instead.
    }

    private fun installLauncherActivityHooks() {
        for (className in LAUNCHER_CLASS_CANDIDATES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(Launcher) Matched launcher class: $className")

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "onCreate")) {
                safeHook(m, "$className.onCreate") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val ctx = chain.thisObject as? Context
                        if (ctx != null) {
                            ensureAppConfigObserver(ctx)
                            lastKnownDarkMode = NovaReflectionUtil.isDarkMode(ctx)
                            NovaLog.i(FEATURE, "(Launcher) Launcher.onCreate (darkMode=$lastKnownDarkMode)")
                        }
                    }
                    res
                }
            }

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "onConfigurationChanged")) {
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
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(Launcher) Matched explicit Hotseat class: $className")

            for (methodName in listOf("onFinishInflate", "onAttachedToWindow")) {
                for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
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

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "onConfigurationChanged")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Configuration::class.java) {
                    safeHook(m, "$className.onConfigurationChanged") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            val cfg = chain.getArg(0) as? Configuration ?: return@runCatching
                            val darkNow = NovaReflectionUtil.isDarkMode(cfg)
                            val tracked = trackedDocks[view]
                            if (tracked != null && tracked.lastAppliedDarkMode != darkNow) {
                                lastKnownDarkMode = darkNow
                                applyDockStyle(view, tracked, configStore.current, darkNow)
                            }
                        }
                        res
                    }
                }
            }

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "onLayout")) {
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
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(Launcher) Matched BubbleTextView class: $className")

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "setTextVisibility")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Boolean::class.javaPrimitiveType) {
                    safeHook(m, "$className.setTextVisibility") { chain ->
                        val view = chain.thisObject as? View
                        val requestedVisible = (chain.getArg(0) as? Boolean) ?: true
                        if (view != null && applyingIconGuard.get() != true) {
                            val tracked = trackedIcons[view]
                            if (tracked != null) {
                                tracked.systemWantedTextVisible = requestedVisible
                            } else if (isDesktopWorkspaceOrHotseatView(view)) {
                                trackedIcons[view] = createTrackedIcon(view, initialWantedVisible = requestedVisible)
                            }
                        }

                        val cfg = configStore.current
                        val shouldForceHide = view != null &&
                            applyingIconGuard.get() != true &&
                            cfg.masterEnabled &&
                            cfg.hideDesktopIconLabels &&
                            isDesktopWorkspaceOrHotseatView(view)
                        if (shouldForceHide) {
                            trackedIcons[view]?.labelCurrentlyHidden = true
                            chain.proceed(arrayOf<Any?>(false))
                        } else {
                            chain.proceed()
                        }
                    }
                }
            }

            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "setTextColor")) {
                safeHook(m, "$className.setTextColor") { chain ->
                    val res = chain.proceed()
                    if (applyingIconGuard.get() != true) {
                        runCatching {
                            val tv = chain.thisObject as? TextView ?: return@runCatching
                            if (Color.alpha(tv.currentTextColor) > 0) {
                                trackedIcons[tv]?.latestSystemTextColors = tv.textColors
                            }
                            if (tv.isAttachedToWindow) {
                                trackAndStyleIcon(tv)
                            }
                        }
                    }
                    res
                }
            }

            for (methodName in listOf(
                "applyFromWorkspaceItem",
                "applyFromItemInfo",
                "applyFromShortcutInfo",
                "applyLabel"
            )) {
                for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(m, "$className.$methodName") { chain ->
                        val res = chain.proceed()
                        if (applyingIconGuard.get() != true) {
                            runCatching {
                                val view = chain.thisObject as? View ?: return@runCatching
                                if (view.isAttachedToWindow) {
                                    trackAndStyleIcon(view)
                                }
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
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            NovaLog.i(FEATURE, "(Launcher) Matched PageIndicator class: $className")
            hookIndicatorClassOnce(cls)
        }
    }

    /**
     * L-01 (P0): NEVER climb the superclass chain to hook global android.view.View.setVisibility /
     * View.setAlpha! Hook ONLY declared methods on the concrete PageIndicator class itself
     * (onDraw/draw for visual suppression plus declared overrides if present) with O(1) lookup.
     */
    private fun hookIndicatorClassOnce(cls: Class<*>) {
        if (cls.name.startsWith("android.view.") || cls.name.startsWith("android.widget.")) return
        if (!hookedIndicatorClasses.add(cls)) return

        for (drawName in listOf("onDraw", "draw")) {
            val drawMethod = NovaReflectionUtil.findDeclaredMethodExact(cls, drawName, Canvas::class.java)
            if (drawMethod != null) {
                safeHook(drawMethod, "${cls.simpleName}.$drawName") { chain ->
                    val view = chain.thisObject as? View
                    val cfg = configStore.current
                    if (view != null &&
                        cfg.masterEnabled &&
                        cfg.hidePageIndicator &&
                        trackedIndicators.containsKey(view)
                    ) {
                        return@safeHook null
                    }
                    chain.proceed()
                }
            }
        }

        for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "setVisibility")) {
            if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                safeHook(m, "${cls.simpleName}.setVisibility") { chain ->
                    val view = chain.thisObject as? View
                    val cfg = configStore.current
                    if (view != null &&
                        applyingIndicatorGuard.get() != true &&
                        cfg.masterEnabled &&
                        cfg.hidePageIndicator &&
                        trackedIndicators.containsKey(view)
                    ) {
                        chain.proceed(arrayOf<Any?>(View.INVISIBLE))
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "setAlpha")) {
            if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Float::class.javaPrimitiveType) {
                safeHook(m, "${cls.simpleName}.setAlpha") { chain ->
                    val view = chain.thisObject as? View
                    val cfg = configStore.current
                    if (view != null &&
                        applyingIndicatorGuard.get() != true &&
                        cfg.masterEnabled &&
                        cfg.hidePageIndicator &&
                        trackedIndicators.containsKey(view)
                    ) {
                        chain.proceed(arrayOf<Any?>(0f))
                    } else {
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun inspectAndTrackView(view: View) {
        when (classifyView(view)) {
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
            if (cached != ViewRole.NONE) {
                if (cached == ViewRole.HOTSEAT && view !is ViewGroup) return ViewRole.NONE
                return cached
            }
            val viewId = view.id
            if (viewId == View.NO_ID) return ViewRole.NONE
            // Fast skip common leaf widgets that cannot be a Dock or PageIndicator container (L-06).
            if (view is TextView || view is ImageView || view is Button || view is ProgressBar) {
                return ViewRole.NONE
            }
            val cachedById = viewIdRoleCache[viewId]
            if (cachedById != null) {
                return if (cachedById == ViewRole.HOTSEAT && view !is ViewGroup) ViewRole.NONE else cachedById
            }
            val idName = NovaReflectionUtil.safeResourceEntryName(view)
            val idRole = when {
                ColorOsClassMatcher.isHotseatOrDockClass(cls.name, idName) -> ViewRole.HOTSEAT
                ColorOsClassMatcher.isPageIndicatorClass(cls.name, idName) -> ViewRole.PAGE_INDICATOR
                else -> ViewRole.NONE
            }
            viewIdRoleCache[viewId] = idRole
            return if (idRole == ViewRole.HOTSEAT && view !is ViewGroup) ViewRole.NONE else idRole
        }

        val name = cls.name
        val idName = NovaReflectionUtil.safeResourceEntryName(view)
        val role = when {
            view is ViewGroup && ColorOsClassMatcher.isHotseatOrDockClass(name, idName) -> ViewRole.HOTSEAT
            ColorOsClassMatcher.isBubbleTextViewClass(name) -> ViewRole.BUBBLE_ICON
            ColorOsClassMatcher.isFolderIconClass(name) -> ViewRole.FOLDER_ICON
            ColorOsClassMatcher.isPageIndicatorClass(name, idName) -> ViewRole.PAGE_INDICATOR
            else -> ViewRole.NONE
        }

        val idOnly = role != ViewRole.NONE &&
            !ColorOsClassMatcher.isHotseatOrDockClass(name, null) &&
            !ColorOsClassMatcher.isBubbleTextViewClass(name) &&
            !ColorOsClassMatcher.isFolderIconClass(name) &&
            !ColorOsClassMatcher.isPageIndicatorClass(name, null)
        if (!idOnly) {
            classRoleCache[cls] = role
        } else if (view.id != View.NO_ID) {
            viewIdRoleCache[view.id] = role
        }
        return role
    }

    private fun trackAndStyleDock(view: View, source: String) {
        if (view !is ViewGroup) return
        if (hasExcludedAncestor(view, maxDepth = 8)) return

        // Deduplicate nested parent/child Dock containers so we never paint two stacked capsules (L-03).
        val existingDocks: List<Pair<View, TrackedDock>> = synchronized(trackedDocks) {
            trackedDocks.entries.map { it.key to it.value }
        }
        for ((other, otherTracked) in existingDocks) {
            if (other === view) continue
            if (isDescendantOf(other, view)) {
                // An inner Hotseat is already tracked; do not attach a second capsule to the outer wrapper.
                return
            }
            if (isDescendantOf(view, other)) {
                // This view is a more specific inner Hotseat; release the outer wrapper cleanly.
                detachTrackedDock(other, otherTracked)
            }
        }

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
                layoutListener = layoutListener,
                lastAppliedDarkMode = isDark
            )
            trackedDocks[view] = tracked
            NovaLog.i(
                FEATURE,
                "(Launcher) Tracked Dock view: ${view.javaClass.name} (id=${NovaReflectionUtil.safeResourceEntryName(view)}, source=$source, dark=$isDark)"
            )
            applyDockStyle(view, tracked, cfg, isDark)
        } else {
            applyDockStyle(view, existing, cfg, isDark)
        }
    }

    private fun detachTrackedDock(view: View, tracked: TrackedDock) {
        trackedDocks.remove(view)
        runCatching { view.removeOnLayoutChangeListener(tracked.layoutListener) }
        if (view.background === tracked.glassDrawable) {
            view.background = tracked.originalBackground
            view.invalidate()
        }
    }

    private fun isDescendantOf(candidateChild: View, candidateAncestor: View): Boolean {
        var cur = candidateChild.parent
        var depth = 0
        while (cur is View && depth < 8) {
            if (cur === candidateAncestor) return true
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun hasExcludedAncestor(view: View, maxDepth: Int): Boolean {
        var cur = view.parent
        var depth = 0
        while (cur is View && depth < maxDepth) {
            val clsName = cur.javaClass.name
            val idName = NovaReflectionUtil.safeResourceEntryName(cur)
            if (ColorOsClassMatcher.isExcludedIconContainerAncestor(clsName, idName)) {
                return true
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun applyDockStyle(view: View, tracked: TrackedDock, cfg: GlassConfig, isDark: Boolean) {
        tracked.lastAppliedDarkMode = isDark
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

    private fun createTrackedIcon(view: View, initialWantedVisible: Boolean? = null): TrackedIcon {
        val tv = view as? TextView
        val nonTransparentColors = if (tv != null && Color.alpha(tv.currentTextColor) > 0) {
            tv.textColors
        } else {
            null
        }
        val inferredWanted = initialWantedVisible ?: run {
            if (isInsideHotseat(view)) {
                false
            } else if (tv != null && Color.alpha(tv.currentTextColor) == 0) {
                false
            } else {
                true
            }
        }
        return TrackedIcon(
            latestSystemTextColors = nonTransparentColors,
            systemWantedTextVisible = inferredWanted
        )
    }

    private fun isInsideHotseat(view: View): Boolean {
        var cur = view.parent
        var depth = 0
        while (cur is View && depth < 8) {
            val simple = ColorOsClassMatcher.simpleClassName(cur.javaClass.name).lowercase()
            val idName = NovaReflectionUtil.safeResourceEntryName(cur)?.lowercase().orEmpty()
            if (simple.contains("hotseat") || simple.contains("dock") || idName.contains("hotseat")) {
                return true
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun isFolderIconLabelChild(view: View): Boolean {
        if (view !is TextView) return false
        val parent = view.parent as? View ?: return false
        if (!ColorOsClassMatcher.isFolderIconClass(parent.javaClass.name)) return false
        val folderNameField = NovaReflectionUtil.getFieldValue(parent, "mFolderName")
        if (folderNameField === view) return true
        return NovaReflectionUtil.safeResourceEntryName(view)?.lowercase() == "folder_icon_name"
    }

    private fun trackAndStyleIcon(view: View) {
        if (!isDesktopWorkspaceOrHotseatView(view)) return

        val tracked = trackedIcons.getOrPut(view) { createTrackedIcon(view) }
        applyIconTweaks(view, tracked, configStore.current)

        // For FolderIcon containers on the desktop, also style their direct mFolderName child
        // for label hiding (while preventing double-scaling on the child, L-02).
        if (ColorOsClassMatcher.isFolderIconClass(view.javaClass.name)) {
            val folderName = NovaReflectionUtil.getFieldValue(view, "mFolderName") as? TextView
            if (folderName != null) {
                val childTracked = trackedIcons.getOrPut(folderName) { createTrackedIcon(folderName) }
                applyIconTweaks(folderName, childTracked, configStore.current)
            }
        }
    }

    private fun applyIconTweaks(view: View, tracked: TrackedIcon, cfg: GlassConfig) {
        if (applyingIconGuard.get() == true) return
        applyingIconGuard.set(true)
        try {
            if (view is TextView) {
                val shouldHide = cfg.masterEnabled && cfg.hideDesktopIconLabels
                if (shouldHide) {
                    if (Color.alpha(view.currentTextColor) > 0) {
                        tracked.latestSystemTextColors = view.textColors
                    }
                    if (!tracked.labelCurrentlyHidden || view.currentTextColor != Color.TRANSPARENT) {
                        tracked.labelCurrentlyHidden = true
                        invokeTextVisibilityIfPresent(view, false)
                        view.setTextColor(Color.TRANSPARENT)
                        view.invalidate()
                    }
                } else if (tracked.labelCurrentlyHidden) {
                    tracked.labelCurrentlyHidden = false
                    if (tracked.systemWantedTextVisible) {
                        val restoreColors = tracked.latestSystemTextColors
                        if (restoreColors != null) {
                            view.setTextColor(restoreColors)
                        }
                        invokeTextVisibilityIfPresent(view, true)
                    } else {
                        // Preserve Hotseat/system-hidden labels (L-04).
                        invokeTextVisibilityIfPresent(view, false)
                    }
                    view.invalidate()
                }
            }

            // Never double-scale mFolderName inside FolderIcon; FolderIcon itself owns the scale (L-02).
            val allowScale = !isFolderIconLabelChild(view)
            if (allowScale) {
                val customScale = cfg.masterEnabled && cfg.desktopIconScalePercent != 100
                if (customScale) {
                    val target = GlassStyleCalculator.resolveIconScaleFactor(cfg)
                    if (view.scaleX > 0.25f && view.scaleY > 0.25f) {
                        if (kotlin.math.abs(view.scaleX - target) > 0.004f ||
                            kotlin.math.abs(view.scaleY - target) > 0.004f
                        ) {
                            view.scaleX = target
                            view.scaleY = target
                        }
                        tracked.scaleCurrentlyModified = true
                    }
                } else if (tracked.scaleCurrentlyModified) {
                    tracked.scaleCurrentlyModified = false
                    view.scaleX = 1.0f
                    view.scaleY = 1.0f
                }
            }
        } finally {
            applyingIconGuard.set(false)
        }
    }

    private fun invokeTextVisibilityIfPresent(view: View, visible: Boolean) {
        runCatching {
            val m: Method? = NovaReflectionUtil.findMethodExact(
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
                originalVisibility = view.visibility,
                originalAlpha = if (view.alpha > 0.05f) view.alpha else 1.0f
            )
        }
        applyIndicatorTweaks(view, tracked, configStore.current)
    }

    private fun applyIndicatorTweaks(view: View, tracked: TrackedIndicator, cfg: GlassConfig) {
        val hide = cfg.masterEnabled && cfg.hidePageIndicator
        applyingIndicatorGuard.set(true)
        try {
            if (hide) {
                tracked.currentlyHidden = true
                if (view.alpha != 0f) view.alpha = 0f
                if (view.visibility != View.INVISIBLE) view.visibility = View.INVISIBLE
                view.invalidate()
            } else if (tracked.currentlyHidden) {
                tracked.currentlyHidden = false
                if (view.alpha != tracked.originalAlpha) view.alpha = tracked.originalAlpha
                if (view.visibility != tracked.originalVisibility) view.visibility = tracked.originalVisibility
                view.invalidate()
            }
        } finally {
            applyingIndicatorGuard.set(false)
        }
    }

    private fun isDesktopWorkspaceOrHotseatView(view: View): Boolean {
        // Special case: FolderIcon's direct mFolderName title child delegates to its FolderIcon parent (L-02).
        val startNode = if (isFolderIconLabelChild(view)) {
            view.parent as? View ?: return false
        } else {
            view
        }

        var foundDesktopRoot = false
        var current = startNode.parent
        var depth = 0
        while (current is View && depth < 14) {
            val clsName = current.javaClass.name
            val idName = NovaReflectionUtil.safeResourceEntryName(current)
            if (ColorOsClassMatcher.isExcludedIconContainerAncestor(clsName, idName)) {
                return false
            }
            if (ColorOsClassMatcher.isStrictDesktopRootAncestor(clsName, idName)) {
                foundDesktopRoot = true
            }
            current = current.parent
            depth++
        }
        return foundDesktopRoot
    }

    private fun isDesktopPageIndicator(view: View): Boolean {
        val selfId = NovaReflectionUtil.safeResourceEntryName(view)
        if (!ColorOsClassMatcher.isPageIndicatorClass(view.javaClass.name, selfId)) {
            return false
        }
        return !hasExcludedAncestor(view, maxDepth = 8)
    }

    private fun ensureAppConfigObserver(context: Context?) {
        val appCtx = context?.applicationContext ?: return
        if (appConfigRegistered.compareAndSet(false, true)) {
            runCatching {
                appCtx.registerComponentCallbacks(appComponentCallbacks)
                NovaLog.i(FEATURE, "(Launcher) Registered Application ComponentCallbacks for Day/Night detection")
            }
        }
    }

    private fun handleConfigurationChanged(newConfig: Configuration, source: String) {
        val darkNow = NovaReflectionUtil.isDarkMode(newConfig)
        val prev = lastKnownDarkMode
        if (prev != null && prev == darkNow) return
        lastKnownDarkMode = darkNow
        NovaLog.i(FEATURE, "(Launcher) Night mode changed: $prev -> $darkNow ($source)")
        mainHandler.post {
            applyConfigToAllTrackedViews(configStore.current, reason = "config_changed:$darkNow", overrideDark = darkNow)
        }
    }

    private fun resolveDarkMode(context: Context?, overrideDark: Boolean? = null): Boolean {
        if (overrideDark != null) return overrideDark
        if (context != null) return NovaReflectionUtil.isDarkMode(context)
        return lastKnownDarkMode ?: false
    }

    private fun applyConfigToAllTrackedViews(
        cfg: GlassConfig,
        reason: String,
        overrideDark: Boolean? = null
    ) {
        val docksSnapshot: List<Pair<View, TrackedDock>> = synchronized(trackedDocks) {
            trackedDocks.entries.map { it.key to it.value }
        }
        for ((view, tracked) in docksSnapshot) {
            runCatching {
                val isDark = resolveDarkMode(view.context, overrideDark)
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

        NovaLog.i(
            FEATURE,
            "(Launcher) Refreshed tracked views ($reason): " +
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
            NovaLog.w(FEATURE, "(Launcher) Hook skipped for $label: ${t.message}")
        }
    }
}
