package io.github.colorosnova.xposed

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
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.liquidnav.LiquidNavConfig
import io.github.colorosnova.model.liquidnav.LiquidNavPrefKeys
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class LiquidNavEngine(private val xposed: XposedInterface) {

    companion object {
        private const val FEATURE = "LiquidNav"
        private const val TOUCH_DOWN_COOLDOWN_MS = 60L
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
    private val controllers = WeakHashMap<View, LiquidNavHandleController>()
    private val controllersLock = Any()

    private val drawingInProgress = ThreadLocal<Boolean>()
    private val screenReceiverRegistered = AtomicBoolean(false)
    private val loggedHandleDimensions = AtomicBoolean(false)

    @Volatile
    private var config: LiquidNavConfig = LiquidNavConfig.DEFAULT

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var lastTouchEventGlowMs: Long = 0L

    private val reloadConfigRunnable = Runnable {
        val prefs = remotePrefs ?: return@Runnable
        val updated = runCatching { LiquidNavConfig.fromPreferences(prefs) }.getOrNull() ?: return@Runnable
        if (updated == config) return@Runnable
        config = updated
        NovaLog.i(
            FEATURE,
            "RemotePreferences updated: enabled=${updated.enabled}, style=${updated.style.key}, w=${updated.widthDp}dp, h=${updated.thicknessDp}dp, opacity=${updated.opacityPercent}%"
        )
        broadcastConfigToControllers(updated)
    }

    // Mandatory strong reference for RemotePreferences WeakHashMap listener registry.
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        mainHandler.removeCallbacks(reloadConfigRunnable)
        mainHandler.postDelayed(reloadConfigRunnable, 24L)
    }

    private val screenPowerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_SCREEN_OFF -> {
                    for (controller in snapshotControllers()) {
                        controller.onScreenInteractiveChanged(false)
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    for (controller in snapshotControllers()) {
                        controller.onScreenInteractiveChanged(true)
                    }
                }
                android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val pm = context?.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                    val powerSave = pm?.isPowerSaveMode == true
                    for (controller in snapshotControllers()) {
                        controller.onPowerSaveModeChanged(powerSave)
                    }
                }
            }
        }
    }

    fun initRemotePreferences() {
        runCatching {
            val prefs = xposed.getRemotePreferences(LiquidNavPrefKeys.PREF_GROUP)
            remotePrefs = prefs
            config = LiquidNavConfig.fromPreferences(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            NovaLog.i(
                FEATURE,
                "RemotePreferences(${LiquidNavPrefKeys.PREF_GROUP}) bound: " +
                    "enabled=${config.enabled}, style=${config.style.key}, " +
                    "w=${config.widthDp}dp, h=${config.thicknessDp}dp, offset=${config.bottomOffsetDp}dp"
            )
        }.onFailure { t ->
            NovaLog.w(FEATURE, "Failed to bind RemotePreferences: ${t.message}")
        }
    }

    fun installHooks(classLoader: ClassLoader) {
        var foundHandleClassCount = 0
        for (className in HANDLE_CLASS_CANDIDATES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            if (hookHandleClass(cls)) {
                foundHandleClassCount++
            }
        }

        for (className in NAVBAR_VIEW_CANDIDATES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            hookNavigationBarViewClass(cls)
        }

        for (className in NAVBAR_FRAME_CANDIDATES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            hookNavigationBarFrameClass(cls)
        }

        for (className in NAVBAR_INFLATER_CANDIDATES) {
            val cls = NovaReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            hookNavigationBarInflaterClass(cls)
        }

        NovaLog.i(
            FEATURE,
            "Hooks installed in SystemUI: handleClasses=$foundHandleClassCount, totalMethods=${hookedMethods.size}"
        )
    }

    private fun hookHandleClass(cls: Class<*>): Boolean {
        val name = cls.name
        if (!hookedHandleClasses.add(name)) return false

        var hookedAny = false

        NovaReflectionUtil.findDeclaredMethodExact(cls, "onDraw", Canvas::class.java)?.let { m ->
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
                            NovaLog.i(
                                FEATURE,
                                "Active NavigationHandle rendering: class=${view.javaClass.name}, " +
                                    "size=${view.width}x${view.height}px, density=${view.resources.displayMetrics.density}"
                            )
                        }
                        controller.onDraw(view, canvas)
                        null
                    } catch (t: Throwable) {
                        // CRITICAL (LN-04): Clear drawingInProgress BEFORE chain.proceed() so super.onDraw()
                        // on parent NavigationHandle is NOT swallowed by the re-entrancy guard above!
                        drawingInProgress.set(false)
                        NovaLog.w(FEATURE, "onDraw fallback to stock due to error: ${t.message}")
                        chain.proceed()
                    } finally {
                        drawingInProgress.set(false)
                    }
                }
                hookedAny = true
            }
        }

        NovaReflectionUtil.findDeclaredMethodExact(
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

        NovaReflectionUtil.findDeclaredMethodExact(cls, "onAttachedToWindow")?.let { m ->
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

        for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, "animateLongPress")) {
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

        NovaReflectionUtil.findDeclaredMethodExact(cls, "onTouchEvent", MotionEvent::class.java)?.let { m ->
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
            NovaLog.i(FEATURE, "Hooked handle class: $name")
        }
        return hookedAny
    }

    private fun hookNavigationBarViewClass(cls: Class<*>) {
        val name = cls.name

        for (methodName in listOf("onAttachedToWindow", "onFinishInflate", "updateStates")) {
            NovaReflectionUtil.findDeclaredMethodExact(cls, methodName)?.let { m ->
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
            NovaReflectionUtil.findDeclaredMethodExact(cls, methodName, MotionEvent::class.java)?.let { m ->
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
        NovaReflectionUtil.findDeclaredMethodExact(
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
            for (m in NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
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

    private fun scanTreeForHandles(root: View) {
        if (NovaReflectionUtil.isNavigationHandleView(root)) {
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
        if (!config.enabled) return
        val action = event.actionMasked
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE) return

        val now = SystemClock.uptimeMillis()
        val cooldown = if (action == MotionEvent.ACTION_DOWN) TOUCH_DOWN_COOLDOWN_MS else TOUCH_MOVE_COOLDOWN_MS
        if (now - lastTouchEventGlowMs < cooldown) {
            return
        }
        lastTouchEventGlowMs = now

        val normX = if (sourceView.width > 0) {
            (event.x / sourceView.width.toFloat()).coerceIn(0.08f, 0.92f)
        } else {
            0.5f
        }
        for (controller in snapshotControllers()) {
            controller.triggerTouchGlow(normX)
        }
    }

    private fun getOrCreateController(view: View): LiquidNavHandleController {
        synchronized(controllersLock) {
            return controllers.getOrPut(view) {
                LiquidNavHandleController(view, config)
            }
        }
    }

    private fun snapshotControllers(): List<LiquidNavHandleController> {
        synchronized(controllersLock) {
            return controllers.values.toList()
        }
    }

    private fun broadcastConfigToControllers(updated: LiquidNavConfig) {
        for (controller in snapshotControllers()) {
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
                    addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.registerReceiver(screenPowerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.registerReceiver(screenPowerReceiver, filter)
                }
                NovaLog.i(FEATURE, "Registered SCREEN_ON / SCREEN_OFF / POWER_SAVE receiver")
            }.onFailure { t ->
                screenReceiverRegistered.set(false)
                NovaLog.w(FEATURE, "Failed to register screen receiver: ${t.message}")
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
            NovaLog.w(FEATURE, "Hook skipped for $label: ${t.message}")
        }
    }
}
