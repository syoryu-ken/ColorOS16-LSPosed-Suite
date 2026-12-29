package io.github.colorosnova.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.lockzen.ConfigMapper
import io.github.colorosnova.model.lockzen.KeyguardClockFilter
import io.github.colorosnova.model.lockzen.LockZenConfig
import io.github.colorosnova.model.lockzen.LockZenPrefKeys
import io.github.colorosnova.model.lockzen.ZenQuotes
import io.github.colorosnova.render.BatteryBarView
import io.github.colorosnova.render.ClockStyleHelper
import io.github.colorosnova.render.EdgeAuraView
import io.github.colorosnova.render.ZenQuoteBannerView
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

internal class LockZenEngine(
    private val xposed: XposedInterface,
    private val classLoader: ClassLoader
) {

    companion object {
        private const val FEATURE = "LockZen"
        private const val HOST_PRIORITY_TAG_KEY = 0x4E565A02 // "NVZ\x02"
        private const val HIDDEN_BY_LOCKZEN_TAG_KEY = 0x4E565A03 // "NVZ\x03"
        private const val SHORTCUT_MODIFIED_TAG_KEY = 0x4E565A04 // "NVZ\x04"
        private const val ORIG_VISIBILITY_TAG_KEY = 0x4E565A09 // "NVZ\x09"

        private const val PRIORITY_KEYGUARD_STATUS = 30
        private const val PRIORITY_KEYGUARD_CLOCK_OR_ROOT = 20
        private const val PRIORITY_KEYGUARD_BOTTOM = 10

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
    private val hookedExecutables = ConcurrentHashMap.newKeySet<String>()

    private val applyingVisibilityGuard = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private val applyingAlphaGuard = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    @Volatile
    private var config: LockZenConfig = LockZenConfig()

    @Volatile
    private var pendingAnimateQuote: Boolean = false

    private val coalescedRefreshRunnable = Runnable {
        val animate = pendingAnimateQuote
        pendingAnimateQuote = false
        refreshAllOnMainThread(animateQuote = animate)
    }

    // Strong references prevent GC of RemotePreferences and its change listener.
    private var remotePrefs: SharedPreferences? = null
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        runCatching {
            val updated = ConfigMapper.fromPreferences(prefs)
            if (updated == config) return@runCatching
            config = updated
            NovaLog.i(
                FEATURE,
                "Config updated (key=$key): enabled=${config.moduleEnabled}, quote=${config.quoteEnabled}, style=${config.cardStyle.key}, preset=${config.clockGradientPreset.key}"
            )
            postRefreshAll(animateQuote = false)
        }.onFailure { t ->
            NovaLog.w(FEATURE, "Failed reloading remote preferences: ${t.message}")
        }
    }

    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                if (!config.moduleEnabled) return
                val count = screenOnCount.incrementAndGet()
                NovaLog.i(FEATURE, "Screen ON #$count — refreshing Zen lockscreen")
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
        NovaLog.i(FEATURE, "Initialization complete: ${installedHookCount.get()} protective hooks installed in com.android.systemui")
    }

    private fun initRemotePreferences() {
        runCatching {
            val prefs = xposed.getRemotePreferences(LockZenPrefKeys.PREF_GROUP)
            remotePrefs = prefs
            config = ConfigMapper.fromPreferences(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            NovaLog.i(
                FEATURE,
                "RemotePreferences('${LockZenPrefKeys.PREF_GROUP}') connected: enabled=${config.moduleEnabled}, category=${config.quoteCategory.key}, policy=${config.rotationPolicy.key}"
            )
        }.onFailure { t ->
            NovaLog.w(FEATURE, "RemotePreferences unavailable, using defaults: ${t.message}")
        }
    }

    private fun ensureScreenOnReceiver(context: Context?) {
        val appCtx = context?.applicationContext ?: return
        if (!receiverRegistered.compareAndSet(false, true)) return
        runCatching {
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(screenOnReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appCtx.registerReceiver(screenOnReceiver, filter)
            }
            NovaLog.i(FEATURE, "Registered ACTION_SCREEN_ON receiver for quote rotation")
        }.onFailure { t ->
            receiverRegistered.set(false)
            NovaLog.w(FEATURE, "Failed registering ACTION_SCREEN_ON receiver: ${t.message}")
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
        val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: return
        var hookedAny = false
        for (methodName in listOf("onFinishInflate", "onAttachedToWindow", "refreshTime", "updateClock")) {
            val methods = NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)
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
                            scanSubtreeForClocksAndShortcuts(vg, inClockContainer = isClockContainerView(vg))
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
                        val vg = chain.thisObject as? ViewGroup ?: return@runCatching
                        ensureScreenOnReceiver(vg.context)
                        vg.post {
                            attachOrUpdateBanner(vg, priority)
                            scanSubtreeForClocksAndShortcuts(vg, inClockContainer = isClockContainerView(vg))
                        }
                    }
                    res
                }
            }
        }
    }

    private fun installPanelDiscoveryHooks() {
        for (className in PANEL_CONTROLLERS) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onViewAttached", "onFinishInflate", "updateResources")) {
                for (method in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val controller = chain.thisObject ?: return@runCatching
                            val statusView = NovaReflectionUtil.getFieldValue(controller, "mKeyguardStatusView") as? ViewGroup
                                ?: NovaReflectionUtil.getFieldValue(controller, "mKeyguardStatusViewController")
                                    ?.let { NovaReflectionUtil.getFieldValue(it, "mView") as? ViewGroup }
                            val bottomArea = NovaReflectionUtil.getFieldValue(controller, "mKeyguardBottomArea") as? ViewGroup

                            val ctx = statusView?.context ?: bottomArea?.context
                            ensureScreenOnReceiver(ctx)

                            statusView?.post {
                                attachOrUpdateBanner(statusView, PRIORITY_KEYGUARD_STATUS)
                                scanSubtreeForClocksAndShortcuts(statusView, inClockContainer = false)
                            }
                            bottomArea?.post {
                                attachOrUpdateBanner(bottomArea, PRIORITY_KEYGUARD_BOTTOM)
                                scanSubtreeForClocksAndShortcuts(bottomArea, inClockContainer = false)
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
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            // Never hook onMeasure (hot layout pass); stick to inflation/attach/clock-update hooks (LZ-03A).
            val candidateMethods = listOf(
                "onFinishInflate",
                "onAttachedToWindow",
                "refreshTime",
                "updateClock",
                "animateDoze",
                "animateAppearOnLockscreen"
            )
            var hookedAny = false
            for (methodName in candidateMethods) {
                for (method in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    hookedAny = true
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            ensureScreenOnReceiver(view.context)
                            if (view is TextView) {
                                if (!config.moduleEnabled && !ClockStyleHelper.hasActiveModification(view)) {
                                    return@runCatching
                                }
                                trackAndStyleClockView(view)
                            } else if (view is ViewGroup) {
                                if (!config.moduleEnabled) return@runCatching
                                scanSubtreeForClocksAndShortcuts(view, inClockContainer = true)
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
                                    if (!config.moduleEnabled && !ClockStyleHelper.hasActiveModification(view)) {
                                        return@post
                                    }
                                    trackAndStyleClockView(view)
                                } else if (view is ViewGroup) {
                                    if (!config.moduleEnabled) return@post
                                    scanSubtreeForClocksAndShortcuts(view, inClockContainer = true)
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
        for (className in CARRIER_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onFinishInflate", "onAttachedToWindow", "setVisibility", "setText")) {
                for (method in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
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

        for (className in INDICATION_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onFinishInflate", "onAttachedToWindow", "setVisibility", "switchIndication", "setText")) {
                for (method in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    safeHook(method, "${cls.simpleName}.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            ensureScreenOnReceiver(view.context)
                            trackUnique(trackedIndicationViews, view)
                            applyIndicationDeclutter(view)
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

        for (className in SHORTCUT_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            for (methodName in listOf("onFinishInflate", "onAttachedToWindow")) {
                for (method in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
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
            for (method in NovaReflectionUtil.findDeclaredMethodsByName(cls, "setAlpha")) {
                if (method.parameterTypes.size == 1 && method.parameterTypes[0] == Float::class.javaPrimitiveType) {
                    safeHook(method, "${cls.simpleName}.setAlpha") { chain ->
                        val view = chain.thisObject as? View
                        if (view != null && applyingAlphaGuard.get() != true) {
                            trackUnique(trackedShortcutViews, view)
                            val cfg = config.sanitized()
                            if (cfg.moduleEnabled && cfg.shortcutOpacity < 100) {
                                val incoming = (chain.getArg(0) as? Float) ?: 1f
                                val scaled = (incoming * (cfg.shortcutOpacity / 100f)).coerceIn(0f, 1f)
                                view.setTag(SHORTCUT_MODIFIED_TAG_KEY, true)
                                return@safeHook chain.proceed(arrayOf<Any?>(scaled))
                            } else if (view.getTag(SHORTCUT_MODIFIED_TAG_KEY) == true) {
                                view.setTag(SHORTCUT_MODIFIED_TAG_KEY, false)
                            }
                        }
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun attachOrUpdateBanner(host: ViewGroup, priority: Int) {
        // Require host to be attached to window so rootView represents the real window hierarchy (LZ-02).
        if (!host.isAttachedToWindow) return

        val root = host.rootView
        val allBanners = mutableListOf<ZenQuoteBannerView>()
        if (root != null) {
            collectAllBanners(root, allBanners)
        }

        if (allBanners.isNotEmpty()) {
            // Keep only the single highest-priority banner across the window and purge duplicates (LZ-02).
            var keeper = allBanners.first()
            var keeperPriority = (keeper.getTag(HOST_PRIORITY_TAG_KEY) as? Int) ?: 0
            for (i in 1 until allBanners.size) {
                val candidate = allBanners[i]
                val p = (candidate.getTag(HOST_PRIORITY_TAG_KEY) as? Int) ?: 0
                if (p > keeperPriority) {
                    keeper = candidate
                    keeperPriority = p
                }
            }
            for (banner in allBanners) {
                if (banner !== keeper) {
                    (banner.parent as? ViewGroup)?.removeView(banner)
                }
            }
            trackUnique(trackedBanners, keeper)

            if (keeper.parent === host || isDescendantOf(keeper, host)) {
                NovaReflectionUtil.ensureUniqueViewId(keeper, keeper.parent as? ViewGroup)
                updateBannerView(keeper, animateChange = false)
                return
            }
            if (keeperPriority >= priority) {
                NovaReflectionUtil.ensureUniqueViewId(keeper, keeper.parent as? ViewGroup)
                updateBannerView(keeper, animateChange = false)
                return
            }
            (keeper.parent as? ViewGroup)?.removeView(keeper)
            if (addBannerToHost(host, keeper, priority)) {
                updateBannerView(keeper, animateChange = false)
                NovaLog.i(FEATURE, "Upgraded ZenQuoteBannerView host to ${host.javaClass.simpleName} (priority=$priority, id=${keeper.id})")
            }
            return
        }

        if (!config.moduleEnabled || !config.quoteEnabled) return

        val banner = ZenQuoteBannerView(host.context, previewMode = false)
        if (addBannerToHost(host, banner, priority)) {
            trackUnique(trackedBanners, banner)
            updateBannerView(banner, animateChange = false)
            NovaLog.i(FEATURE, "Injected ZenQuoteBannerView into ${host.javaClass.simpleName} (priority=$priority, id=${banner.id})")
        }
    }

    private fun collectAllBanners(node: View, out: MutableList<ZenQuoteBannerView>) {
        if (node is ZenQuoteBannerView) {
            out.add(node)
            return
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val child = node.getChildAt(i) ?: continue
                collectAllBanners(child, out)
            }
        }
    }

    private fun isDescendantOf(view: View, ancestor: ViewGroup): Boolean {
        var cur = view.parent
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur === ancestor) return true
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun addBannerToHost(host: ViewGroup, banner: ZenQuoteBannerView, priority: Int): Boolean {
        banner.setTag(HOST_PRIORITY_TAG_KEY, priority)
        banner.setPadding(0, 0, 0, 0)
        val dm = host.resources.displayMetrics
        val dp = { value: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, dm).roundToInt()
        }
        val sideMargin = dp(20f)
        val safeClockClearTopMargin = (dm.heightPixels * 0.34f).roundToInt().coerceAtLeast(dp(220f))

        // GridLayout (KeyguardStatusView) — prefer a vertical LinearLayout child inside it,
        // else span all columns so the banner is not crammed into column 0 (LZ-01).
        if (host is GridLayout) {
            val verticalChild = findVerticalLinearChild(host)
            if (verticalChild != null) {
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    leftMargin = sideMargin
                    rightMargin = sideMargin
                    topMargin = dp(12f)
                    bottomMargin = dp(6f)
                }
                NovaReflectionUtil.ensureUniqueViewId(banner, verticalChild)
                return runCatching {
                    verticalChild.addView(banner, lp)
                    true
                }.onFailure { err ->
                    NovaLog.w(FEATURE, "Failed adding banner to GridLayout child: ${err.message}")
                }.getOrDefault(false)
            }
            val span = host.columnCount.coerceAtLeast(1)
            val glp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(0, span, GridLayout.FILL)
            ).apply {
                width = 0
                height = ViewGroup.LayoutParams.WRAP_CONTENT
                setGravity(Gravity.CENTER_HORIZONTAL)
                leftMargin = sideMargin
                rightMargin = sideMargin
                topMargin = dp(12f)
                bottomMargin = dp(6f)
            }
            NovaReflectionUtil.ensureUniqueViewId(banner, host)
            return runCatching {
                host.addView(banner, glp)
                true
            }.onFailure { err ->
                NovaLog.w(FEATURE, "Failed adding banner to GridLayout host: ${err.message}")
            }.getOrDefault(false)
        }

        val isConstraintLayout = NovaReflectionUtil.isInstanceOf(
            host,
            "androidx.constraintlayout.widget.ConstraintLayout"
        )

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
                buildConstraintLayoutParams(host, banner, sideMargin, safeClockClearTopMargin)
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
                        bottomMargin = dp(220f)
                    } else {
                        topMargin = safeClockClearTopMargin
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
                        topMargin = safeClockClearTopMargin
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

        // CRITICAL: ConstraintLayout (e.g. Android 16 KeyguardRootView) runs ConstraintSet.clone()
        // which fatally throws if ANY direct child has id == View.NO_ID (-1).
        NovaReflectionUtil.ensureUniqueViewId(banner, host)
        // Preserve host's native clipChildren / clipToPadding (LZ-06).
        return runCatching {
            host.addView(banner, lp)
            true
        }.onFailure { err ->
            NovaLog.w(FEATURE, "Failed adding banner to ${host.javaClass.simpleName}: ${err.message}")
        }.getOrDefault(false)
    }

    private fun findVerticalLinearChild(parent: ViewGroup): LinearLayout? {
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (child is LinearLayout && child.orientation == LinearLayout.VERTICAL && child !is ZenQuoteBannerView) {
                return child
            }
        }
        return null
    }

    private fun buildConstraintLayoutParams(
        host: ViewGroup,
        banner: ZenQuoteBannerView,
        sideMargin: Int,
        topMarginPx: Int
    ): ViewGroup.LayoutParams {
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
            val horizontalBound = applyHorizontalParentConstraints(lp)
            val topBound = NovaReflectionUtil.setIntField(lp, "topToTop", 0)
            if (horizontalBound) {
                // Only use MATCH_CONSTRAINT (0) when horizontal constraints actually bound (R8-safe).
                lp.width = 0
                lp.leftMargin = sideMargin
                lp.rightMargin = sideMargin
                lp.marginStart = sideMargin
                lp.marginEnd = sideMargin
            } else {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            }
            if (topBound) {
                lp.topMargin = topMarginPx
            }
            if (!horizontalBound || !topBound) {
                banner.setPadding(
                    if (horizontalBound) 0 else sideMargin,
                    if (topBound) 0 else topMarginPx,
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

    private fun applyHorizontalParentConstraints(lp: Any): Boolean {
        val startOk = NovaReflectionUtil.setIntField(lp, "startToStart", 0) ||
            NovaReflectionUtil.setIntField(lp, "leftToLeft", 0)
        val endOk = NovaReflectionUtil.setIntField(lp, "endToEnd", 0) ||
            NovaReflectionUtil.setIntField(lp, "rightToRight", 0)
        return startOk && endOk
    }

    private fun isClockContainerView(view: View): Boolean {
        val lowerClass = view.javaClass.simpleName.lowercase()
        val lowerEntry = NovaReflectionUtil.safeResourceEntryName(view)?.lowercase().orEmpty()
        return lowerClass.contains("clock") || lowerEntry.contains("clock")
    }

    private fun scanSubtreeForClocksAndShortcuts(root: View?, inClockContainer: Boolean = false) {
        if (root == null) return
        // Never traverse into our own ColorOSNova injected views!
        if (root is ZenQuoteBannerView || root is BatteryBarView || root is EdgeAuraView) return

        val entryName = NovaReflectionUtil.safeResourceEntryName(root).orEmpty()
        // Never descend into bouncer / PIN / password / QS / status bar / notification subtrees (LZ-03B).
        if (KeyguardClockFilter.isExcludedSubtree(root.javaClass.name, entryName)) return

        val nextInClock = inClockContainer ||
            root.javaClass.simpleName.lowercase().contains("clock") ||
            entryName.lowercase().contains("clock")

        if (root is TextView && isLikelyKeyguardClockView(root, entryName, nextInClock)) {
            if (config.moduleEnabled || ClockStyleHelper.hasActiveModification(root)) {
                trackAndStyleClockView(root)
            }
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
                if (child.tag == ZenQuoteBannerView.VIEW_TAG ||
                    child.tag == BatteryBarView.VIEW_TAG ||
                    child.tag == EdgeAuraOverlayController.VIEW_TAG
                ) continue
                scanSubtreeForClocksAndShortcuts(child, nextInClock)
            }
        }
    }

    private fun isLikelyKeyguardClockView(tv: TextView, entryName: String, inClockContainer: Boolean): Boolean {
        val textSizeSp = tv.textSize / tv.resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
        val text = tv.text?.toString().orEmpty()
        return KeyguardClockFilter.isLikelyKeyguardClock(
            fullClassName = tv.javaClass.name,
            simpleClassName = tv.javaClass.simpleName,
            entryName = entryName,
            text = text,
            textSizeSp = textSizeSp,
            inClockContainer = inClockContainer
        )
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
        if (config.moduleEnabled) {
            ClockStyleHelper.ensureBoundsSyncListener(tv) { config }
        }
        ClockStyleHelper.applyStyle(tv, config, applyTransform = true)
    }

    private fun applyCarrierDeclutter(view: View) {
        if (applyingVisibilityGuard.get() == true) return
        val hide = config.moduleEnabled && config.hideCarrier
        applyingVisibilityGuard.set(true)
        try {
            if (hide) {
                if (view.getTag(HIDDEN_BY_LOCKZEN_TAG_KEY) != true) {
                    view.setTag(ORIG_VISIBILITY_TAG_KEY, view.visibility)
                    view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, true)
                }
                view.alpha = 0f
                if (view.visibility != View.GONE) {
                    view.visibility = View.GONE
                }
            } else if (view.getTag(HIDDEN_BY_LOCKZEN_TAG_KEY) == true) {
                val origVis = (view.getTag(ORIG_VISIBILITY_TAG_KEY) as? Int) ?: View.VISIBLE
                view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, false)
                view.alpha = 1f
                view.visibility = origVis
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
                if (view.getTag(HIDDEN_BY_LOCKZEN_TAG_KEY) != true) {
                    view.setTag(ORIG_VISIBILITY_TAG_KEY, view.visibility)
                    view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, true)
                }
                view.alpha = 0f
                if (view.visibility != View.GONE) {
                    view.visibility = View.GONE
                }
            } else if (view.getTag(HIDDEN_BY_LOCKZEN_TAG_KEY) == true) {
                val origVis = (view.getTag(ORIG_VISIBILITY_TAG_KEY) as? Int) ?: View.VISIBLE
                view.setTag(HIDDEN_BY_LOCKZEN_TAG_KEY, false)
                view.alpha = 1f
                view.visibility = origVis
            }
        } finally {
            applyingVisibilityGuard.set(false)
        }
    }

    private fun applyShortcutOpacity(view: View) {
        if (applyingAlphaGuard.get() == true) return
        val cfg = config.sanitized()
        val customAlpha = cfg.moduleEnabled && cfg.shortcutOpacity < 100
        applyingAlphaGuard.set(true)
        try {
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
        } finally {
            applyingAlphaGuard.set(false)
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
        if (animateQuote) {
            pendingAnimateQuote = true
        }
        mainHandler.removeCallbacks(coalescedRefreshRunnable)
        mainHandler.post(coalescedRefreshRunnable)
    }

    private fun refreshAllOnMainThread(animateQuote: Boolean) {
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

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ) {
        val key = "${executable.declaringClass.name}#${executable.name}(${executable.parameterTypes.joinToString(",") { it.name }})"
        if (!hookedExecutables.add(key)) return
        try {
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            installedHookCount.incrementAndGet()
            NovaLog.i(FEATURE, "Hooked $label")
        } catch (t: Throwable) {
            hookedExecutables.remove(key)
            NovaLog.w(FEATURE, "Hook skipped for $label: ${t.message}")
        }
    }
}
