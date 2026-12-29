package io.github.colorosnova.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RelativeLayout
import android.widget.TextView
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.pulsebar.ClockFormatter
import io.github.colorosnova.model.pulsebar.IconSlotFilter
import io.github.colorosnova.model.pulsebar.PulseBarConfig
import io.github.colorosnova.model.pulsebar.PulseBarPrefKeys
import io.github.colorosnova.render.BatteryBarView
import io.github.libxposed.api.XposedInterface
import java.util.Calendar
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

internal class PulseBarEngine(private val xposed: XposedInterface) {

    companion object {
        private const val FEATURE = "PulseBar"
    }

    private data class OriginalClockStyle(
        val textSizePx: Float,
        val typeface: Typeface?,
        val boldTypeface: Typeface?,
        val fontFeatureSettings: String?
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainCalendar: Calendar = Calendar.getInstance()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var config: PulseBarConfig = PulseBarConfig.DEFAULT
        private set

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var isScreenInteractive: Boolean = true

    @Volatile
    private var isFullscreen: Boolean = false

    @Volatile
    private var cachedIs24Hour: Boolean? = null

    private val screenReceiverRegistered = AtomicBoolean(false)
    private val installedHooks = CopyOnWriteArrayList<String>()

    private val batteryBars = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<BatteryBarView, Boolean>())
    )

    private val clockStyles = Collections.synchronizedMap(WeakHashMap<TextView, OriginalClockStyle>())
    private val attachedClockListeners = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<TextView, Boolean>())
    )

    private val iconControllers = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    )
    private val slotOriginalVisibility = ConcurrentHashMap<String, Boolean>()
    private val isReapplyingIcons = ThreadLocal<Boolean>()
    private val isReapplyingClock = ThreadLocal<Boolean>()

    private val reloadConfigRunnable = Runnable {
        val prefs = remotePrefs ?: return@Runnable
        runCatching {
            val updated = PulseBarConfig.fromPreferences(prefs)
            if (updated == config) return@runCatching
            config = updated
            NovaLog.i(
                FEATURE,
                "Live config reloaded (enabled=${updated.moduleEnabled}, preset=${updated.batteryBarPreset.key}, sec=${updated.clockShowSeconds})"
            )
            applyLiveConfigToAllViews(updated)
        }.onFailure { t ->
            NovaLog.e(FEATURE, "Error reloading RemotePreferences", t)
        }
    }

    // Mandatory strong reference for RemotePreferences WeakHashMap listener registry.
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        mainHandler.removeCallbacks(reloadConfigRunnable)
        mainHandler.postDelayed(reloadConfigRunnable, 24L)
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    mainHandler.post {
                        refreshAllClocks()
                        rescheduleSecondTicker()
                    }
                }
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    stopSecondTicker()
                }
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_CONFIGURATION_CHANGED -> {
                    cachedIs24Hour = null
                    mainHandler.post {
                        refreshAllClocks()
                    }
                }
            }
        }
    }

    private val clockAttachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            rescheduleSecondTicker()
        }

        override fun onViewDetachedFromWindow(v: View) {
            rescheduleSecondTicker()
        }
    }

    private val secondTickRunnable = object : Runnable {
        override fun run() {
            val cfg = config
            if (!ClockFormatter.shouldTickSeconds(cfg, hasAttachedClock(), isScreenInteractive)) {
                return
            }
            refreshAllClocks()
            val delay = ClockFormatter.millisUntilNextSecond(System.currentTimeMillis())
            mainHandler.postDelayed(this, delay)
        }
    }

    fun initRemotePreferences() {
        try {
            val prefs = xposed.getRemotePreferences(PulseBarPrefKeys.PREF_GROUP)
            remotePrefs = prefs
            config = PulseBarConfig.fromPreferences(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            NovaLog.i(
                FEATURE,
                "RemotePreferences(${PulseBarPrefKeys.PREF_GROUP}) attached: enabled=${config.moduleEnabled}, " +
                    "batteryBar=${config.batteryBarEnabled}(${config.batteryBarPreset.key}), " +
                    "clock=${config.clockEnabled}(sec=${config.clockShowSeconds})"
            )
        } catch (t: Throwable) {
            NovaLog.e(FEATURE, "Failed to attach RemotePreferences(${PulseBarPrefKeys.PREF_GROUP})", t)
        }
    }

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
    }

    fun logSummary() {
        NovaLog.i(FEATURE, "Installed ${installedHooks.size} hooks: ${installedHooks.joinToString(", ")}")
    }

    fun onStatusBarViewReady(view: View) {
        if (!isLikelyStatusBarHost(view)) return
        ensureContext(view.context)
        val container = resolveOverlayContainer(view) ?: return

        val existing = findExistingBatteryBar(container)
        if (existing != null) {
            existing.applyConfig(config)
            existing.setFullscreen(isFullscreen)
            existing.bringToFront()
            batteryBars.add(existing)
            return
        }

        val bar = BatteryBarView(container.context).apply {
            setSystemBatteryMode(true)
            applyConfig(config)
            setFullscreen(isFullscreen)
            translationZ = 999f
        }

        val lp: ViewGroup.LayoutParams = when (container) {
            is FrameLayout -> FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            is RelativeLayout -> RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_TOP)
            }
            else -> ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        io.github.colorosnova.core.NovaReflectionUtil.ensureUniqueViewId(bar, container)
        runCatching {
            container.addView(bar, lp)
            bar.bringToFront()
            batteryBars.add(bar)
            NovaLog.i(FEATURE, "Injected BatteryBarView into ${container.javaClass.name} (total=${batteryBars.size}, id=${bar.id})")
        }.onFailure { err ->
            NovaLog.w(FEATURE, "Failed injecting BatteryBarView into ${container.javaClass.name}: ${err.message}")
        }
    }

    fun onStatusBarConfigurationChanged(view: View) {
        if (!isLikelyStatusBarHost(view)) return
        cachedIs24Hour = null
        val container = resolveOverlayContainer(view) ?: return
        val existing = findExistingBatteryBar(container) ?: return
        existing.applyConfig(config)
        existing.bringToFront()
        existing.requestLayout()
    }

    fun onFullscreenStateChanged(fullscreen: Boolean) {
        if (isFullscreen == fullscreen) return
        isFullscreen = fullscreen
        mainHandler.post {
            synchronized(batteryBars) {
                for (bar in batteryBars) {
                    bar.setFullscreen(fullscreen)
                }
            }
            rescheduleSecondTicker()
        }
    }

    private fun isLikelyStatusBarHost(view: View): Boolean {
        val name = view.javaClass.name.lowercase()
        return name.contains("statusbar")
    }

    private fun resolveOverlayContainer(view: View): ViewGroup? {
        if (view is FrameLayout || view is RelativeLayout) return view
        var parent = view.parent
        var hops = 0
        while (parent is ViewGroup && hops < 3) {
            if (parent is FrameLayout || parent is RelativeLayout) return parent
            parent = parent.parent
            hops++
        }
        return null
    }

    private fun findExistingBatteryBar(container: ViewGroup): BatteryBarView? {
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child is BatteryBarView) return child
            if (child?.tag == BatteryBarView.VIEW_TAG && child is BatteryBarView) return child
        }
        return null
    }

    private fun resolveIs24Hour(context: Context): Boolean {
        val cached = cachedIs24Hour
        if (cached != null) return cached
        val computed = runCatching { DateFormat.is24HourFormat(context) }.getOrDefault(true)
        cachedIs24Hour = computed
        return computed
    }

    private fun formatNow(context: Context, cfg: PulseBarConfig): String {
        val is24Hour = resolveIs24Hour(context)
        val cal = if (Looper.myLooper() == Looper.getMainLooper()) {
            mainCalendar.apply { timeInMillis = System.currentTimeMillis() }
        } else {
            Calendar.getInstance()
        }
        return ClockFormatter.format(cal, cfg, is24Hour)
    }

    fun formatClockIfEnabled(clockView: TextView, originalText: CharSequence?): CharSequence? {
        ensureContext(clockView.context)
        trackClock(clockView)
        val cfg = config
        if (!cfg.moduleEnabled || !cfg.clockEnabled) {
            return originalText
        }
        return formatNow(clockView.context, cfg)
    }

    fun onClockUpdated(clockView: TextView) {
        if (isReapplyingClock.get() == true) return
        ensureContext(clockView.context)
        trackClock(clockView)
        applyStyleAndTextToClock(clockView, forceFormatText = true)
        rescheduleSecondTicker()
    }

    private fun trackClock(tv: TextView) {
        synchronized(clockStyles) {
            if (!clockStyles.containsKey(tv)) {
                val origTf = tv.typeface
                val boldTf = runCatching { Typeface.create(origTf ?: Typeface.DEFAULT, Typeface.BOLD) }
                    .getOrNull()
                clockStyles[tv] = OriginalClockStyle(
                    textSizePx = tv.textSize,
                    typeface = origTf,
                    boldTypeface = boldTf,
                    fontFeatureSettings = tv.fontFeatureSettings
                )
                NovaLog.i(FEATURE, "Tracked status bar clock: ${tv.javaClass.name} (origPx=${tv.textSize})")
            }
        }
        synchronized(attachedClockListeners) {
            if (attachedClockListeners.add(tv)) {
                tv.addOnAttachStateChangeListener(clockAttachListener)
            }
        }
    }

    private fun applyStyleAndTextToClock(tv: TextView, forceFormatText: Boolean) {
        val cfg = config
        val orig = synchronized(clockStyles) { clockStyles[tv] } ?: return

        isReapplyingClock.set(true)
        try {
            if (!cfg.moduleEnabled || !cfg.clockEnabled) {
                if (kotlin.math.abs(tv.textSize - orig.textSizePx) > 0.25f) {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, orig.textSizePx)
                }
                if (tv.typeface != orig.typeface) {
                    tv.typeface = orig.typeface
                }
                if (tv.fontFeatureSettings != orig.fontFeatureSettings) {
                    tv.fontFeatureSettings = orig.fontFeatureSettings
                }
                return
            }

            val targetPx = ClockFormatter.scaledTextSizePx(orig.textSizePx, cfg)
            if (kotlin.math.abs(tv.textSize - targetPx) > 0.25f) {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetPx)
            }

            val desiredTypeface = if (cfg.clockBold) {
                orig.boldTypeface ?: orig.typeface
            } else {
                orig.typeface
            }
            if (tv.typeface !== desiredTypeface && tv.typeface != desiredTypeface) {
                tv.typeface = desiredTypeface
            }

            val desiredFeatures = if (cfg.clockTabularNums) {
                val base = orig.fontFeatureSettings
                when {
                    base.isNullOrBlank() -> "tnum"
                    base.contains("tnum") -> base
                    else -> "$base, tnum"
                }
            } else {
                orig.fontFeatureSettings
            }
            if (tv.fontFeatureSettings != desiredFeatures) {
                tv.fontFeatureSettings = desiredFeatures
            }

            if (forceFormatText) {
                val formatted = formatNow(tv.context, cfg)
                if (tv.text?.toString() != formatted) {
                    tv.text = formatted
                }
            }
        } finally {
            isReapplyingClock.set(false)
        }
    }

    private fun refreshAllClocks() {
        val clocks = synchronized(clockStyles) { clockStyles.keys.toList() }
        val cfg = config
        for (tv in clocks) {
            if (!tv.isAttachedToWindow) continue
            if (!cfg.moduleEnabled || !cfg.clockEnabled) {
                applyStyleAndTextToClock(tv, forceFormatText = false)
                invokeNativeUpdateClock(tv)
            } else {
                applyStyleAndTextToClock(tv, forceFormatText = true)
            }
        }
    }

    private fun invokeNativeUpdateClock(tv: TextView) {
        runCatching {
            val zeroArg = NovaReflectionUtil.findMethodExact(tv.javaClass, "updateClock")
            if (zeroArg != null) {
                zeroArg.invoke(tv)
                return
            }
            val oneBool = NovaReflectionUtil.findMethodExact(
                tv.javaClass,
                "updateClock",
                Boolean::class.javaPrimitiveType!!
            )
            oneBool?.invoke(tv, false)
        }
    }

    private fun hasAttachedClock(): Boolean {
        if (isFullscreen) return false
        val clocks = synchronized(clockStyles) { clockStyles.keys.toList() }
        return clocks.any { it.isAttachedToWindow && it.isShown }
    }

    private fun rescheduleSecondTicker() {
        mainHandler.removeCallbacks(secondTickRunnable)
        if (ClockFormatter.shouldTickSeconds(config, hasAttachedClock(), isScreenInteractive)) {
            val delay = ClockFormatter.millisUntilNextSecond(System.currentTimeMillis())
            mainHandler.postDelayed(secondTickRunnable, delay)
        }
    }

    private fun stopSecondTicker() {
        mainHandler.removeCallbacks(secondTickRunnable)
    }

    fun trackIconController(controller: Any?) {
        if (controller != null) {
            iconControllers.add(controller)
        }
    }

    fun filterIconVisibility(controller: Any?, slot: String?, requestedVisible: Boolean): Boolean {
        trackIconController(controller)
        if (slot.isNullOrBlank()) return requestedVisible

        if (isReapplyingIcons.get() != true) {
            slotOriginalVisibility[slot] = requestedVisible
        }

        if (requestedVisible && IconSlotFilter.shouldHideSlot(slot, config)) {
            return false
        }
        return requestedVisible
    }

    fun filterIconBlocked(slot: String?, requestedBlocked: Boolean): Boolean {
        if (slot.isNullOrBlank()) return requestedBlocked
        if (!slotOriginalVisibility.containsKey(slot)) {
            slotOriginalVisibility[slot] = !requestedBlocked
        }
        if (IconSlotFilter.shouldHideSlot(slot, config)) {
            return true
        }
        return requestedBlocked
    }

    fun onIconSet(controller: Any?, slot: String?) {
        if (isReapplyingIcons.get() == true) return
        trackIconController(controller)
        if (slot.isNullOrBlank()) return
        slotOriginalVisibility.putIfAbsent(slot, true)
        if (controller != null && IconSlotFilter.shouldHideSlot(slot, config)) {
            // Guard re-entry so filterIconVisibility does NOT overwrite slotOriginalVisibility[slot] with false!
            isReapplyingIcons.set(true)
            try {
                invokeSetIconVisibility(controller, slot, false)
            } finally {
                isReapplyingIcons.set(false)
            }
        }
    }

    private fun reapplyIconDeclutter(cfg: PulseBarConfig) {
        val controllers = synchronized(iconControllers) { iconControllers.toList() }
        if (controllers.isEmpty() || slotOriginalVisibility.isEmpty()) return

        isReapplyingIcons.set(true)
        try {
            for ((slot, originalVisible) in slotOriginalVisibility.entries) {
                val effectiveVisible = if (IconSlotFilter.shouldHideSlot(slot, cfg)) {
                    false
                } else {
                    originalVisible
                }
                for (controller in controllers) {
                    invokeSetIconVisibility(controller, slot, effectiveVisible)
                }
            }
        } finally {
            isReapplyingIcons.set(false)
        }
    }

    private fun invokeSetIconVisibility(controller: Any, slot: String, visible: Boolean) {
        runCatching {
            val m = NovaReflectionUtil.findMethodExact(
                controller.javaClass,
                "setIconVisibility",
                String::class.java,
                Boolean::class.javaPrimitiveType!!
            )
            m?.invoke(controller, slot, visible)
        }
    }

    private fun applyLiveConfigToAllViews(updated: PulseBarConfig) {
        synchronized(batteryBars) {
            for (bar in batteryBars) {
                bar.applyConfig(updated)
            }
        }
        refreshAllClocks()
        rescheduleSecondTicker()
        reapplyIconDeclutter(updated)
    }

    private fun ensureContext(ctx: Context?) {
        if (ctx == null) return
        val app = ctx.applicationContext ?: ctx
        if (appContext == null) {
            appContext = app
        }
        if (screenReceiverRegistered.compareAndSet(false, true)) {
            try {
                val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
                isScreenInteractive = pm?.isInteractive ?: true
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    addAction(Intent.ACTION_CONFIGURATION_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    app.registerReceiver(screenReceiver, filter)
                }
                NovaLog.i(FEATURE, "Registered screen interactive receiver (interactive=$isScreenInteractive)")
            } catch (t: Throwable) {
                screenReceiverRegistered.set(false)
                NovaLog.e(FEATURE, "Failed to register screen receiver", t)
            }
        }
    }
}
