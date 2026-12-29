package io.github.liquidnav.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface
import io.github.liquidnav.model.LiquidNavConfig
import io.github.liquidnav.model.PrefKeys
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Core SystemUI hook engine for LiquidNav (灵动小白条).
 *
 * Defensively probes and hooks AOSP Android 15/16 + ColorOS 16 navigation handle classes,
 * discovers OEM subclasses dynamically from NavigationBarView / NavigationBarInflaterView,
 * and bridges live RemotePreferences updates with immediate invalidation.
 */
internal class LiquidNavEngine(private val xposed: XposedInterface) {

    companion object {
        private const val TAG = "LiquidNav"
        private const val TOUCH_MOVE_COOLDOWN_MS = 180L

        private val HANDLE_CLASS_CANDIDATES = listOf(
            "com.android.systemui.navigationbar.gestural.NavigationHandle",
            "com.oplus.systemui.navigationbar.gestural.OplusNavigationHandle",
            "com.android.systemui.navigationbar.gestural.OplusNavigationHandle",
            "com.oplus.systemui.navigationbar.OplusNavigationHandle",
            "com.oplus.systemui.navigationbar.gesture.OplusNavigationHandle"
        )

        private val NAVBAR_VIEW_CANDIDATES = listOf(
            "com.android.systemui.navigationbar.views.NavigationBarView",
            "com.android.systemui.navigationbar.NavigationBarView",
            "com.oplus.systemui.navigationbar.OplusNavigationBarView",
            "com.oplus.systemui.navigationbar.views.OplusNavigationBarView"
        )

        private val NAVBAR_FRAME_CANDIDATES = listOf(
            "com.android.systemui.navigationbar.views.NavigationBarFrame",
            "com.android.systemui.navigationbar.NavigationBarFrame"
        )

        private val NAVBAR_INFLATER_CANDIDATES = listOf(
            "com.android.systemui.navigationbar.views.NavigationBarInflaterView",
            "com.android.systemui.navigationbar.NavigationBarInflaterView"
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hookedMethods = Collections.newSetFromMap(ConcurrentHashMap<Method, Boolean>())
    private val hookedHandleClasses = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val controllers = WeakHashMap<View, HandleController>()
    private val controllersLock = Any()

    // Prevents double-drawing if a subclass overrides onDraw() and calls super.onDraw()
    private val drawingInProgress = ThreadLocal<Boolean>()

    private val screenReceiverRegistered = AtomicBoolean(false)
    private val loggedHandleDimensions = AtomicBoolean(false)

    @Volatile
    private var config: LiquidNavConfig = LiquidNavConfig.DEFAULT

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var lastTouchEventGlowMs: Long = 0L

    // CRITICAL API 102 rule: retain a STRONG field reference to OnSharedPreferenceChangeListener!
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        val updated = runCatching { LiquidNavConfig.fromPreferences(prefs) }.getOrNull() ?: return@OnSharedPreferenceChangeListener
        config = updated
        logInfo("RemotePreferences updated (key=$key): enabled=${updated.enabled}, style=${updated.style.key}, w=${updated.widthDp}dp, h=${updated.thicknessDp}dp, opacity=${updated.opacityPercent}%")
        broadcastConfigToControllers(updated)
    }

    private val screenPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val interactive = when (action) {
                Intent.ACTION_SCREEN_OFF -> false
                Intent.ACTION_SCREEN_ON -> true
                else -> return
            }
            val snapshot = snapshotControllers()
            for (controller in snapshot) {
                controller.onScreenInteractiveChanged(interactive)
            }
        }
    }

    fun initRemotePreferences() {
        runCatching {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            config = LiquidNavConfig.fromPreferences(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            logInfo(
                "RemotePreferences bound (${PrefKeys.PREF_GROUP}): " +
                    "enabled=${config.enabled}, style=${config.style.key}, " +
                    "w=${config.widthDp}dp, h=${config.thicknessDp}dp, " +
                    "offset=${config.bottomOffsetDp}dp, opacity=${config.opacityPercent}%"
            )
        }.onFailure { t ->
            logWarn("Failed to bind RemotePreferences: ${t.message}")
        }
    }

    fun installHooks(classLoader: ClassLoader) {
        var foundHandleClassCount = 0
        for (className in HANDLE_CLASS_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            if (hookHandleClass(cls)) {
                foundHandleClassCount++
            }
        }

        for (className in NAVBAR_VIEW_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            hookNavigationBarViewClass(cls)
        }

        for (className in NAVBAR_FRAME_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            hookNavigationBarFrameClass(cls)
        }

        for (className in NAVBAR_INFLATER_CANDIDATES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            hookNavigationBarInflaterClass(cls)
        }

        logInfo(
            "Hooks installed in SystemUI: handleClasses=$foundHandleClassCount, " +
                "totalMethods=${hookedMethods.size}"
        )
    }

    private fun hookHandleClass(cls: Class<*>): Boolean {
        val name = cls.name
        if (!hookedHandleClasses.add(name)) return false

        var hookedAny = false

        // 1) Hook declared onDraw(Canvas)
        ReflectionUtil.findDeclaredMethodExact(cls, "onDraw", Canvas::class.java)?.let { m ->
            if (hookedMethods.add(m)) {
                safeHook(m, "$name.onDraw") { chain ->
                    if (!config.enabled) {
                        return@safeHook chain.proceed()
                    }
                    if (drawingInProgress.get() == true) {
                        return@safeHook null
                    }
                    val view = chain.thisObject as? View
                    val canvas = chain.getArg(0) as? Canvas
                    if (view == null || canvas == null) {
                        return@safeHook chain.proceed()
                    }
                    drawingInProgress.set(true)
                    try {
                        ensureScreenReceiver(view.context)
                        val controller = getOrCreateController(view)
                        if (loggedHandleDimensions.compareAndSet(false, true)) {
                            logInfo(
                                "Active NavigationHandle rendering: class=${view.javaClass.name}, " +
                                    "size=${view.width}x${view.height}px, density=${view.resources.displayMetrics.density}"
                            )
                        }
                        controller.onDraw(view, canvas)
                        // CRITICAL API 102: onDraw returns void -> return null cleanly!
                        null
                    } catch (t: Throwable) {
                        logWarn("onDraw fallback to stock due to error: ${t.message}")
                        chain.proceed()
                    } finally {
                        drawingInProgress.set(false)
                    }
                }
                hookedAny = true
            }
        }

        // 2) Hook declared setDarkIntensity(float)
        ReflectionUtil.findDeclaredMethodExact(
            cls,
            "setDarkIntensity",
            Float::class.javaPrimitiveType!!
        )?.let { m ->
            if (hookedMethods.add(m)) {
                safeHook(m, "$name.setDarkIntensity") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        val intensity = (chain.getArg(0) as? Float) ?: return@runCatching
                        ensureScreenReceiver(view.context)
                        getOrCreateController(view).setDarkIntensity(intensity)
                    }
                    res
                }
                hookedAny = true
            }
        }

        // 3) Hook declared onAttachedToWindow() if overridden
        ReflectionUtil.findDeclaredMethodExact(cls, "onAttachedToWindow")?.let { m ->
            if (hookedMethods.add(m)) {
                safeHook(m, "$name.onAttachedToWindow") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        ensureScreenReceiver(view.context)
                        getOrCreateController(view).onAttachedToWindow(view)
                    }
                    res
                }
                hookedAny = true
            }
        }

        // 4) Hook animateLongPress(...) for Circle-to-Search / Assistant press touch glow
        for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "animateLongPress")) {
            if (hookedMethods.add(m)) {
                safeHook(m, "$name.animateLongPress") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val isTouchDown = chain.args.firstOrNull { it is Boolean } as? Boolean
                        if (isTouchDown == true) {
                            val view = chain.thisObject as? View ?: return@runCatching
                            getOrCreateController(view).triggerTouchGlow(0.5f)
                        }
                    }
                    res
                }
                hookedAny = true
            }
        }

        // 5) Hook onTouchEvent(MotionEvent) if handle handles touches directly
        ReflectionUtil.findDeclaredMethodExact(cls, "onTouchEvent", MotionEvent::class.java)?.let { m ->
            if (hookedMethods.add(m)) {
                safeHook(m, "$name.onTouchEvent") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        val event = chain.getArg(0) as? MotionEvent ?: return@runCatching
                        handleTouchEventSignal(view, event)
                    }
                    res
                }
                hookedAny = true
            }
        }

        if (hookedAny) {
            logInfo("Hooked handle class: $name")
        }
        return hookedAny
    }

    private fun hookNavigationBarViewClass(cls: Class<*>) {
        val name = cls.name

        for (methodName in listOf("onAttachedToWindow", "onFinishInflate", "updateStates")) {
            ReflectionUtil.findDeclaredMethodExact(cls, methodName)?.let { m ->
                if (hookedMethods.add(m)) {
                    safeHook(m, "$name.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            ensureScreenReceiver(view.context)
                            scanTreeForHandles(view)
                        }
                        res
                    }
                }
            }
        }

        for (methodName in listOf("onInterceptTouchEvent", "onTouchEvent")) {
            ReflectionUtil.findDeclaredMethodExact(cls, methodName, MotionEvent::class.java)?.let { m ->
                if (hookedMethods.add(m)) {
                    safeHook(m, "$name.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            val event = chain.getArg(0) as? MotionEvent ?: return@runCatching
                            handleTouchEventSignal(view, event)
                        }
                        res
                    }
                }
            }
        }
    }

    private fun hookNavigationBarFrameClass(cls: Class<*>) {
        val name = cls.name
        ReflectionUtil.findDeclaredMethodExact(
            cls,
            "dispatchTouchEvent",
            MotionEvent::class.java
        )?.let { m ->
            if (hookedMethods.add(m)) {
                safeHook(m, "$name.dispatchTouchEvent") { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val view = chain.thisObject as? View ?: return@runCatching
                        val event = chain.getArg(0) as? MotionEvent ?: return@runCatching
                        handleTouchEventSignal(view, event)
                    }
                    res
                }
            }
        }
    }

    private fun hookNavigationBarInflaterClass(cls: Class<*>) {
        val name = cls.name
        for (methodName in listOf("inflateLayout", "onFinishInflate")) {
            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                if (hookedMethods.add(m)) {
                    safeHook(m, "$name.$methodName") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val view = chain.thisObject as? View ?: return@runCatching
                            scanTreeForHandles(view)
                        }
                        res
                    }
                }
            }
        }
    }

    /**
     * Dynamically discovers any ColorOS/OEM NavigationHandle subclass in the inflated nav bar tree
     * and hooks its class hierarchy on demand.
     */
    private fun scanTreeForHandles(root: View) {
        if (ReflectionUtil.isNavigationHandleView(root)) {
            hookHandleHierarchy(root.javaClass)
            getOrCreateController(root).onAttachedToWindow(root)
        }
        if (root is ViewGroup) {
            val count = root.childCount
            for (i in 0 until count) {
                val child = root.getChildAt(i) ?: continue
                scanTreeForHandles(child)
            }
        }
    }

    private fun hookHandleHierarchy(startClass: Class<*>) {
        var current: Class<*>? = startClass
        while (current != null && current != View::class.java && current != Any::class.java) {
            hookHandleClass(current)
            current = current.superclass
        }
    }

    private fun handleTouchEventSignal(sourceView: View, event: MotionEvent) {
        if (!config.enabled || !config.touchGlowEnabled) return
        val action = event.actionMasked
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE) return

        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_MOVE && now - lastTouchEventGlowMs < TOUCH_MOVE_COOLDOWN_MS) {
            return
        }
        lastTouchEventGlowMs = now

        val normX = if (sourceView.width > 0) {
            (event.x / sourceView.width.toFloat()).coerceIn(0.08f, 0.92f)
        } else {
            0.5f
        }
        val snapshot = snapshotControllers()
        for (controller in snapshot) {
            controller.triggerTouchGlow(normX)
        }
    }

    private fun getOrCreateController(view: View): HandleController {
        synchronized(controllersLock) {
            return controllers.getOrPut(view) {
                HandleController(view, config)
            }
        }
    }

    private fun snapshotControllers(): List<HandleController> {
        synchronized(controllersLock) {
            return controllers.values.toList()
        }
    }

    private fun broadcastConfigToControllers(updated: LiquidNavConfig) {
        val snapshot = snapshotControllers()
        for (controller in snapshot) {
            controller.applyConfig(updated)
        }
    }

    private fun ensureScreenReceiver(context: Context?) {
        val appCtx = context?.applicationContext ?: return
        if (!screenReceiverRegistered.compareAndSet(false, true)) return
        mainHandler.post {
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.registerReceiver(screenPowerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.registerReceiver(screenPowerReceiver, filter)
                }
                logInfo("Registered SCREEN_ON / SCREEN_OFF power-saving receiver")
            }.onFailure { t ->
                screenReceiverRegistered.set(false)
                logWarn("Failed to register screen receiver: ${t.message}")
            }
        }
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ) {
        try {
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
        } catch (t: Throwable) {
            logWarn("Hook skipped for $label: ${t.message}")
        }
    }

    private fun logInfo(msg: String) {
        runCatching { Log.i(TAG, msg) }
        runCatching { xposed.log(Log.INFO, TAG, msg) }
    }

    private fun logWarn(msg: String) {
        runCatching { Log.w(TAG, msg) }
        runCatching { xposed.log(Log.WARN, TAG, msg) }
    }
}
