package io.github.lockzen.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.lockzen.model.ConfigMapper
import io.github.lockzen.model.LockZenConfig
import io.github.lockzen.model.PrefKeys
import io.github.lockzen.model.ZenQuotes
import io.github.lockzen.view.ClockStyleHelper
import io.github.lockzen.view.ZenQuoteBannerView
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Defensive Keyguard hook engine for ColorOS 16 / Android 16 SystemUI.
 *
 * Responsibilities:
 * 1. Live RemotePreferences("lockzen_config") synchronization via strong listener reference.
 * 2. Screen-on broadcast rotation for LockZen quotes.
 * 3. Single-instance, fingerprint-safe ZenQuoteBannerView injection into Keyguard containers.
 * 4. Lockscreen clock LinearGradient shader, scale, and opacity styling.
 * 5. Lockscreen declutter: CarrierText, KeyguardIndicationTextView, and shortcut opacity.
 */
internal class LockZenEngine(
    private val module: LockZenModule,
    private val classLoader: ClassLoader
) {

    companion object {
        private const val TAG = LockZenModule.LOG_TAG
        private const val HOST_PRIORITY_TAG_KEY = 0x5A454E02 // "ZEN\x02"
        private const val HIDDEN_BY_LOCKZEN_TAG_KEY = 0x5A454E03 // "ZEN\x03"
        private const val SHORTCUT_MODIFIED_TAG_KEY = 0x5A454E04 // "ZEN\x04"

        private const val PRIORITY_KEYGUARD_STATUS = 30
        private const val PRIORITY_KEYGUARD_CLOCK_OR_ROOT = 20
        private const val PRIORITY_KEYGUARD_BOTTOM = 10

        private val CLOCK_DIGIT_REGEX = Regex("^[0-9:\\s\\n·.-]{1,8}$")

        private val STATUS_CONTAINERS = listOf(
            "com.android.keyguard.KeyguardStatusView",
            "com.oplus.systemui.keyguard.OplusKeyguardStatusView",
            "com.oplus.systemui.keyguard.clock.OplusKeyguardStatusView"
        )

        private val CLOCK_AND_ROOT_CONTAINERS = listOf(
            "com.android.keyguard.KeyguardClockSwitch",
            "com.oplus.systemui.keyguard.clock.OplusKeyguardClockSwitch",
            "com.oplus.systemui.keyguard.clock.OplusKeyguardClockContainer",
            "com.android.systemui.keyguard.ui.view.KeyguardRootView"
        )

        private val BOTTOM_CONTAINERS = listOf(
            "com.android.systemui.statusbar.phone.KeyguardBottomAreaView",
            "com.oplus.systemui.keyguard.OplusKeyguardBottomAreaView"
        )

        private val PANEL_CONTROLLERS = listOf(
            "com.android.systemui.shade.NotificationPanelViewController",
            "com.android.systemui.statusbar.phone.NotificationPanelViewController"
        )

        private val CLOCK_TEXT_CLASSES = listOf(
            "com.android.systemui.shared.clocks.AnimatableClockView",
            "com.android.keyguard.AnimatableClockView",
            "com.oplus.systemui.keyguard.clock.OplusKeyguardClockView",
            "com.oplus.systemui.keyguard.clock.OplusKeyguardSingleClockView",
            "com.oplus.systemui.keyguard.clock.OplusKeyguardDualClockView",
            "com.oplus.systemui.keyguard.clock.OplusKeyguardDefaultClock",
            "com.oplus.systemui.keyguard.clock.RedHorizontalDualClockView"
        )

        private val CARRIER_CLASSES = listOf(
            "com.android.keyguard.CarrierText",
            "com.oplus.systemui.keyguard.OplusCarrierText"
        )

        private val INDICATION_CLASSES = listOf(
            "com.android.systemui.statusbar.phone.KeyguardIndicationTextView",
            "com.oplus.systemui.keyguard.OplusKeyguardIndicationTextView"
        )

        private val SHORTCUT_CLASSES = listOf(
            "com.android.systemui.statusbar.KeyguardAffordanceView",
            "com.oplus.systemui.keyguard.OplusKeyguardAffordanceView"
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val screenOnCount = AtomicInteger(0)
    private val installedHookCount = AtomicInteger(0)
    private val receiverRegistered = AtomicBoolean(false)

    private val applyingVisibilityGuard = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    @Volatile
    private var config: LockZenConfig = LockZenConfig()

    // Strong references prevent GC of RemotePreferences and its change listener!
    private var remotePrefs: SharedPreferences? = null
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        runCatching {
            config = ConfigMapper.fromPreferences(prefs)
            logInfo("Config updated (key=$key): enabled=${config.moduleEnabled}, quote=${config.quoteEnabled}, style=${config.cardStyle.key}, preset=${config.clockGradientPreset.key}")
            postRefreshAll(animateQuote = false)
        }.onFailure { t ->
            logWarn("Failed reloading remote preferences: ${t.message}")
        }
    }

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                val count = screenOnCount.incrementAndGet()
                logInfo("Screen ON #$count — refreshing Zen lockscreen")
                postRefreshAll(animateQuote = true)
            }
        }
    }

    private val trackedBanners = CopyOnWriteArrayList<WeakReference<ZenQuoteBannerView>>()
    private val trackedClockViews = CopyOnWriteArrayList<WeakReference<TextView>>()
    private val trackedCarrierViews = CopyOnWriteArrayList<WeakReference<View>>()
    private val trackedIndicationViews = CopyOnWriteArrayList<WeakReference<View>>()
    private val trackedShortcutViews = CopyOnWriteArrayList<WeakReference<View>>()

    fun installAllHooks() {
        initRemotePreferences()
        installKeyguardQuoteHooks()
        installPanelDiscoveryHooks()
        installClockHooks()
        installDeclutterHooks()
        logInfo("Initialization complete: ${installedHookCount.get()} protective hooks installed in com.android.systemui")
    }

    private fun initRemotePreferences() {
        runCatching {
            val prefs = module.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            config = ConfigMapper.fromPreferences(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            logInfo("RemotePreferences('${PrefKeys.PREF_GROUP}') connected: enabled=${config.moduleEnabled}, category=${config.quoteCategory.key}, policy=${config.rotationPolicy.key}")
        }.onFailure { t ->
            logWarn("RemotePreferences unavailable, using defaults: ${t.message}")
        }
    }

    private fun ensureScreenOnReceiver(context: Context?) {
        val appCtx = context?.applicationContext ?: return
        if (!receiverRegistered.compareAndSet(false, true)) return
        runCatching {
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(screenOnReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appCtx.registerReceiver(screenOnReceiver, filter)
            }
            logInfo("Registered ACTION_SCREEN_ON receiver for quote rotation")
        }.onFailure { t ->
            receiverRegistered.set(false)
            logWarn("Failed registering ACTION_SCREEN_ON receiver: ${t.message}")
        }
    }

    private fun installKeyguardQuoteHooks() {
        for (className in STATUS_CONTAINERS) {
            hookViewContainer(className, PRIORITY_KEYGUARD_STATUS)
        }
        for (className in CLOCK_AND_ROOT_CONTAINERS) {
            hookViewContainer(className, PRIORITY_KEYGUARD_CLOCK_OR_ROOT)
        }
        for (className in BOTTOM_CONTAINERS) {
            hookViewContainer(className, PRIORITY_KEYGUARD_BOTTOM)
        }
    }

    private fun hookViewContainer(className: String, priority: Int) {
        val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: return
        var hookedAny = false
        for (methodName in listOf("onFinishInflate", "onAttachedToWindow", "refreshTime", "updateClock")) {
            val methods = ReflectionUtil.findDeclaredMethodsByName(cls, methodName)
            for (method in methods) {
                if (method.declaringClass == View::class.java || method.declaringClass == ViewGroup::class.java) {
                    continue
                }
                hookedAny = true
                safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val vg = chain.thisObject as? ViewGroup ?: return@runCatching
                        ensureScreenOnReceiver(vg.context)
                        vg.post {
                            attachOrUpdateBanner(vg, priority)
                            scanSubtreeForClocksAndShortcuts(vg)
                        }
                    }
                    res
                }
            }
        }
        // If subclass didn't override lifecycle methods, hook its constructors safely
        if (!hookedAny) {
            for (ctor in cls.declaredConstructors) {
                ctor.isAccessible = true
                safeHook(ctor, "${cls.simpleName}.<init>") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val vg = chain.thisObject as? ViewGroup ?: return@runCatching
                        ensureScreenOnReceiver(vg.context)
                        vg.post {
                            attachOrUpdateBanner(vg, priority)
                            scanSubtreeForClocksAndShortcuts(vg)
                        }
                    }
                    res
                }
            }
        }
    }

    private fun installPanelDiscoveryHooks() {
        for (className in PANEL_CONTROLLERS) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onViewAttached", "onFinishInflate", "updateResources")) {
                for (method in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val controller = chain.thisObject ?: return@runCatching
                            val statusView = ReflectionUtil.getFieldValue(controller, "mKeyguardStatusView") as? ViewGroup
                                ?: ReflectionUtil.getFieldValue(controller, "mKeyguardStatusViewController")
                                    ?.let { ReflectionUtil.getFieldValue(it, "mView") as? ViewGroup }
                            val bottomArea = ReflectionUtil.getFieldValue(controller, "mKeyguardBottomArea") as? ViewGroup
                            val panelView = ReflectionUtil.getFieldValue(controller, "mView") as? ViewGroup

                            val ctx = statusView?.context ?: bottomArea?.context ?: panelView?.context
                            ensureScreenOnReceiver(ctx)

                            statusView?.post {
                                attachOrUpdateBanner(statusView, PRIORITY_KEYGUARD_STATUS)
                                scanSubtreeForClocksAndShortcuts(statusView)
                            }
                            bottomArea?.post {
                                attachOrUpdateBanner(bottomArea, PRIORITY_KEYGUARD_BOTTOM)
                                scanSubtreeForClocksAndShortcuts(bottomArea)
                            }
                            if (statusView == null && panelView != null) {
                                panelView.post {
                                    scanSubtreeForClocksAndShortcuts(panelView)
                                }
                            }
                        }
                        res
                    }
                }
            }
        }
    }

    private fun installClockHooks() {
        for (className in CLOCK_TEXT_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            val candidateMethods = listOf(
                "onFinishInflate",
                "onAttachedToWindow",
                "refreshTime",
                "updateClock",
                "animateDoze",
                "animateAppearOnLockscreen",
                "onMeasure"
            )
            var hookedAny = false
            for (methodName in candidateMethods) {
                for (method in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    hookedAny = true
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            ensureScreenOnReceiver(view.context)
                            if (view is TextView) {
                                trackAndStyleClockView(view)
                            } else if (view is ViewGroup) {
                                scanSubtreeForClocksAndShortcuts(view)
                            }
                        }
                        res
                    }
                }
            }
            if (!hookedAny) {
                for (ctor in cls.declaredConstructors) {
                    ctor.isAccessible = true
                    safeHook(ctor, "${cls.simpleName}.<init>") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            ensureScreenOnReceiver(view.context)
                            view.post {
                                if (view is TextView) {
                                    trackAndStyleClockView(view)
                                } else if (view is ViewGroup) {
                                    scanSubtreeForClocksAndShortcuts(view)
                                }
                            }
                        }
                        res
                    }
                }
            }
        }
    }

    private fun installDeclutterHooks() {
        // 1. CarrierText
        for (className in CARRIER_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onFinishInflate", "onAttachedToWindow", "setVisibility", "setText")) {
                for (method in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            trackUnique(trackedCarrierViews, view)
                            applyCarrierDeclutter(view)
                        }
                        res
                    }
                }
            }
            // Fallback constructor hook if subclass relies on superclass setVisibility/onAttachedToWindow
            for (ctor in cls.declaredConstructors) {
                ctor.isAccessible = true
                safeHook(ctor, "${cls.simpleName}.<init>") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        trackUnique(trackedCarrierViews, view)
                        view.post { applyCarrierDeclutter(view) }
                    }
                    res
                }
            }
        }

        // 2. KeyguardIndicationTextView
        for (className in INDICATION_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onFinishInflate", "onAttachedToWindow", "setVisibility", "switchIndication", "setText")) {
                for (method in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            ensureScreenOnReceiver(view.context)
                            trackUnique(trackedIndicationViews, view)
                            applyIndicationDeclutter(view)
                            // Opportunistically probe parent lockscreen hierarchy on ColorOS
                            val parent = view.parent as? ViewGroup
                            if (parent != null && trackedBanners.isEmpty()) {
                                parent.post { scanSubtreeForClocksAndShortcuts(parent.rootView) }
                            }
                        }
                        res
                    }
                }
            }
            for (ctor in cls.declaredConstructors) {
                ctor.isAccessible = true
                safeHook(ctor, "${cls.simpleName}.<init>") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        trackUnique(trackedIndicationViews, view)
                        view.post { applyIndicationDeclutter(view) }
                    }
                    res
                }
            }
        }

        // 3. Keyguard Affordance / Shortcut Icons
        for (className in SHORTCUT_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onFinishInflate", "onAttachedToWindow", "setAlpha")) {
                for (method in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            trackUnique(trackedShortcutViews, view)
                            applyShortcutOpacity(view)
                        }
                        res
                    }
                }
            }
        }
    }

    private fun attachOrUpdateBanner(host: ViewGroup, priority: Int) {
        if (!host.isAttachedToWindow && host.windowToken == null && host.childCount == 0) {
            // Still allow inflation-time injection, just avoid detached orphan containers if a better banner exists
        }

        val root = host.rootView
        val existingInWindow = root?.findViewWithTag<View>(ZenQuoteBannerView.VIEW_TAG) as? ZenQuoteBannerView
        if (existingInWindow != null) {
            val existingPriority = (existingInWindow.getTag(HOST_PRIORITY_TAG_KEY) as? Int) ?: 0
            if (existingInWindow.parent === host) {
                updateBannerView(existingInWindow, animateChange = false)
                return
            }
            if (existingPriority >= priority) {
                // Higher or equal priority container already hosts our single banner
                updateBannerView(existingInWindow, animateChange = false)
                return
            }
            // Upgrade from lower-priority container (e.g. bottom fallback) to higher-priority KeyguardStatusView
            (existingInWindow.parent as? ViewGroup)?.removeView(existingInWindow)
            addBannerToHost(host, existingInWindow, priority)
            updateBannerView(existingInWindow, animateChange = false)
            logInfo("Upgraded ZenQuoteBannerView host to ${host.javaClass.simpleName} (priority=$priority)")
            return
        }

        val banner = ZenQuoteBannerView(host.context, previewMode = false)
        addBannerToHost(host, banner, priority)
        trackUnique(trackedBanners, banner)
        updateBannerView(banner, animateChange = false)
        logInfo("Injected ZenQuoteBannerView into ${host.javaClass.simpleName} (priority=$priority)")
    }

    private fun addBannerToHost(host: ViewGroup, banner: ZenQuoteBannerView, priority: Int) {
        banner.setTag(HOST_PRIORITY_TAG_KEY, priority)
        val dm = host.resources.displayMetrics
        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, dm).roundToInt()
        }
        val sideMargin = dp(20f)
        val isConstraintLayout = isConstraintLayoutInstance(host)

        val lp: ViewGroup.LayoutParams = when {
            host is LinearLayout -> {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    leftMargin = sideMargin
                    rightMargin = sideMargin
                    topMargin = dp(12f)
                    bottomMargin = dp(6f)
                }
            }

            isConstraintLayout -> {
                buildConstraintLayoutParams(host, banner, sideMargin, dp(280f))
            }

            host is FrameLayout -> {
                val isBottom = priority == PRIORITY_KEYGUARD_BOTTOM
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    if (isBottom) {
                        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    } else {
                        Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    }
                ).apply {
                    leftMargin = sideMargin
                    rightMargin = sideMargin
                    if (isBottom) {
                        // Well above OnePlus Ace 5 Pro optical fingerprint sensor (~120-165dp from bottom)
                        bottomMargin = dp(220f)
                    } else {
                        topMargin = if (priority == PRIORITY_KEYGUARD_STATUS) dp(14f) else dp(275f)
                    }
                }
            }

            host is RelativeLayout -> {
                RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    addRule(RelativeLayout.CENTER_HORIZONTAL)
                    if (priority == PRIORITY_KEYGUARD_BOTTOM) {
                        addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
                        bottomMargin = dp(220f)
                    } else {
                        addRule(RelativeLayout.ALIGN_PARENT_TOP)
                        topMargin = dp(275f)
                    }
                    leftMargin = sideMargin
                    rightMargin = sideMargin
                }
            }

            else -> {
                ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = sideMargin
                    rightMargin = sideMargin
                    topMargin = dp(12f)
                }
            }
        }

        ensureUniqueViewId(banner, host)
        runCatching {
            host.addView(banner, lp)
        }.onFailure { err ->
            logWarn("Failed adding banner to ${host.javaClass.simpleName}: ${err.message}")
        }
    }

    private fun isConstraintLayoutInstance(view: View): Boolean {
        var cur: Class<*>? = view.javaClass
        while (cur != null && cur != Any::class.java) {
            if (cur.name == "androidx.constraintlayout.widget.ConstraintLayout" ||
                cur.simpleName == "ConstraintLayout"
            ) {
                return true
            }
            cur = cur.superclass
        }
        return false
    }

    private fun ensureUniqueViewId(view: View, host: ViewGroup) {
        val siblingIds = HashSet<Int>(host.childCount)
        for (i in 0 until host.childCount) {
            val child = host.getChildAt(i)
            if (child != null && child !== view && child.id > 0) {
                siblingIds.add(child.id)
            }
        }
        var candidate = view.id
        var attempts = 0
        while ((candidate <= 0 || candidate in siblingIds) && attempts < 64) {
            candidate = View.generateViewId()
            attempts++
        }
        view.id = if (candidate > 0) candidate else 0x00FE0001
    }

    private fun buildConstraintLayoutParams(
        host: ViewGroup,
        banner: ZenQuoteBannerView,
        sideMargin: Int,
        topMarginPx: Int
    ): ViewGroup.LayoutParams {
        banner.setPadding(0, 0, 0, 0)
        return runCatching {
            val clpClass = Class.forName(
                "androidx.constraintlayout.widget.ConstraintLayout\$LayoutParams",
                false,
                host.javaClass.classLoader
            )
            val ctor = clpClass.getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            val lp = ctor.newInstance(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ) as ViewGroup.MarginLayoutParams
            // ConstraintLayout.LayoutParams.PARENT_ID == 0
            val startOk = ReflectionUtil.setIntField(lp, "startToStart", 0) ||
                ReflectionUtil.setIntField(lp, "leftToLeft", 0)
            val endOk = ReflectionUtil.setIntField(lp, "endToEnd", 0) ||
                ReflectionUtil.setIntField(lp, "rightToRight", 0)
            val topOk = ReflectionUtil.setIntField(lp, "topToTop", 0)
            val horizontalBound = startOk && endOk
            if (horizontalBound) {
                lp.width = 0
                lp.leftMargin = sideMargin
                lp.rightMargin = sideMargin
                lp.marginStart = sideMargin
                lp.marginEnd = sideMargin
            }
            if (topOk) {
                lp.topMargin = topMarginPx
            }
            if (!horizontalBound || !topOk) {
                banner.setPadding(
                    if (horizontalBound) 0 else sideMargin,
                    if (topOk) 0 else topMarginPx,
                    if (horizontalBound) 0 else sideMargin,
                    0
                )
            }
            lp
        }.getOrElse {
            banner.setPadding(sideMargin, topMarginPx, sideMargin, 0)
            ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun scanSubtreeForClocksAndShortcuts(root: View?) {
        if (root == null) return
        if (root is ZenQuoteBannerView) return

        val entryName = safeResourceEntryName(root)
        if (root is TextView && isLikelyKeyguardClockView(root, entryName)) {
            trackAndStyleClockView(root)
        } else if (isLikelyShortcutButton(root, entryName)) {
            trackUnique(trackedShortcutViews, root)
            applyShortcutOpacity(root)
        } else if (isLikelyCarrierView(root, entryName)) {
            trackUnique(trackedCarrierViews, root)
            applyCarrierDeclutter(root)
        } else if (isLikelyIndicationView(root, entryName)) {
            trackUnique(trackedIndicationViews, root)
            applyIndicationDeclutter(root)
        }

        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i) ?: continue
                if (child.tag == ZenQuoteBannerView.VIEW_TAG) continue
                scanSubtreeForClocksAndShortcuts(child)
            }
        }
    }

    private fun isLikelyKeyguardClockView(tv: TextView, entryName: String): Boolean {
        val simpleName = tv.javaClass.simpleName.lowercase()
        val lowerEntry = entryName.lowercase()

        // Exclude known non-clock text elements
        val excluded = listOf("date", "carrier", "indication", "battery", "owner", "alarm", "weather", "zen")
        if (excluded.any { lowerEntry.contains(it) || simpleName.contains(it) }) {
            return false
        }

        if (simpleName.contains("clock") || lowerEntry.contains("clock_view") ||
            lowerEntry.contains("lockscreen_clock") || lowerEntry.contains("keyguard_clock")
        ) {
            return true
        }

        // Large numeric time readout (e.g. >= 34sp displaying "12:34" or "12\n34")
        val textSizeSp = tv.textSize / tv.resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
        val text = tv.text?.toString()?.trim().orEmpty()
        if (textSizeSp >= 34f && text.isNotEmpty() && CLOCK_DIGIT_REGEX.matches(text)) {
            return true
        }
        return false
    }

    private fun isLikelyShortcutButton(view: View, entryName: String): Boolean {
        val simpleName = view.javaClass.simpleName.lowercase()
        val lowerEntry = entryName.lowercase()
        if (simpleName.contains("keyguardaffordance")) return true
        return lowerEntry == "start_button" ||
            lowerEntry == "end_button" ||
            lowerEntry == "left_button" ||
            lowerEntry == "right_button" ||
            lowerEntry == "camera_button" ||
            lowerEntry == "wallet_button" ||
            lowerEntry.contains("keyguard_shortcut") ||
            lowerEntry.contains("lockscreen_shortcut")
    }

    private fun isLikelyCarrierView(view: View, entryName: String): Boolean {
        val simpleName = view.javaClass.simpleName.lowercase()
        return simpleName.contains("carriertext") || entryName.lowercase() == "keyguard_carrier_text"
    }

    private fun isLikelyIndicationView(view: View, entryName: String): Boolean {
        val simpleName = view.javaClass.simpleName.lowercase()
        return simpleName.contains("keyguardindicationtext") || entryName.lowercase() == "keyguard_indication_text"
    }

    private fun trackAndStyleClockView(tv: TextView) {
        trackUnique(trackedClockViews, tv)
        ClockStyleHelper.ensureBoundsSyncListener(tv) { config }
        ClockStyleHelper.applyStyle(tv, config, applyTransform = true)
    }

    private fun applyCarrierDeclutter(view: View) {
        if (applyingVisibilityGuard.get() == true) return
        val hide = config.moduleEnabled && config.hideCarrier
        applyingVisibilityGuard.set(true)
        try {
            if (hide) {
                view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, true)
                view.alpha = 0f
                if (view.visibility != View.GONE) {
                    view.visibility = View.GONE
                }
            } else if (view.getTag(HIDDEN_BY_LOCKZEN_TAG_KEY) == true) {
                view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, false)
                view.alpha = 1f
                view.visibility = View.VISIBLE
            }
        } finally {
            applyingVisibilityGuard.set(false)
        }
    }

    private fun applyIndicationDeclutter(view: View) {
        if (applyingVisibilityGuard.get() == true) return
        val hide = config.moduleEnabled && config.hideIndication
        applyingVisibilityGuard.set(true)
        try {
            if (hide) {
                view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, true)
                view.alpha = 0f
                if (view.visibility != View.GONE) {
                    view.visibility = View.GONE
                }
            } else if (view.getTag(HIDDEN_BY_LOCKZEN_TAG_KEY) == true) {
                view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, false)
                view.alpha = 1f
                view.visibility = View.VISIBLE
            }
        } finally {
            applyingVisibilityGuard.set(false)
        }
    }

    private fun applyShortcutOpacity(view: View) {
        val cfg = config.sanitized()
        val customAlpha = cfg.moduleEnabled && cfg.shortcutOpacity < 100
        if (customAlpha) {
            view.setTag(SHORTCUT_MODIFIED_TAG_KEY, true)
            val targetAlpha = cfg.shortcutOpacity / 100f
            if (view.alpha != targetAlpha) {
                view.alpha = targetAlpha
            }
        } else if (view.getTag(SHORTCUT_MODIFIED_TAG_KEY) == true) {
            view.setTag(SHORTCUT_MODIFIED_TAG_KEY, false)
            view.alpha = 1f
        }
    }

    private fun updateBannerView(banner: ZenQuoteBannerView, animateChange: Boolean) {
        val cfg = config.sanitized()
        val now = System.currentTimeMillis()
        val quote = ZenQuotes.selectQuote(
            config = cfg,
            nowEpochMillis = now,
            screenOnCount = screenOnCount.get()
        )
        banner.applyState(
            config = cfg,
            quote = quote,
            nowEpochMillis = now,
            animateChange = animateChange
        )
    }

    private fun postRefreshAll(animateQuote: Boolean) {
        mainHandler.post {
            pruneAndForEach(trackedBanners) { banner ->
                updateBannerView(banner, animateChange = animateQuote)
            }
            pruneAndForEach(trackedClockViews) { tv ->
                ClockStyleHelper.applyStyle(tv, config, applyTransform = true)
            }
            pruneAndForEach(trackedCarrierViews) { view ->
                applyCarrierDeclutter(view)
            }
            pruneAndForEach(trackedIndicationViews) { view ->
                applyIndicationDeclutter(view)
            }
            pruneAndForEach(trackedShortcutViews) { view ->
                applyShortcutOpacity(view)
            }
        }
    }

    private fun <T : Any> trackUnique(list: CopyOnWriteArrayList<WeakReference<T>>, item: T) {
        var found = false
        for (ref in list) {
            val v = ref.get()
            if (v == null) {
                list.remove(ref)
            } else if (v === item) {
                found = true
            }
        }
        if (!found) {
            list.add(WeakReference(item))
        }
    }

    private fun <T : Any> pruneAndForEach(list: CopyOnWriteArrayList<WeakReference<T>>, block: (T) -> Unit) {
        for (ref in list) {
            val item = ref.get()
            if (item == null) {
                list.remove(ref)
            } else {
                runCatching { block(item) }
            }
        }
    }

    private fun safeResourceEntryName(view: View): String {
        val id = view.id
        if (id == View.NO_ID || id == 0) return ""
        return try {
            view.resources.getResourceEntryName(id)
        } catch (_: Throwable) {
            ""
        }
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ) {
        try {
            module.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            installedHookCount.incrementAndGet()
            logInfo("Hooked $label")
        } catch (t: Throwable) {
            logWarn("Hook skipped for $label: ${t.message}")
        }
    }

    private fun logInfo(msg: String) {
        runCatching { module.log(Log.INFO, TAG, msg) }
        Log.i(TAG, msg)
    }

    private fun logWarn(msg: String) {
        runCatching { module.log(Log.WARN, TAG, msg) }
        Log.w(TAG, msg)
    }
}
