package io.github.pulsebar.xposed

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
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RelativeLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.pulsebar.model.ClockFormatter
import io.github.pulsebar.model.IconSlotFilter
import io.github.pulsebar.model.PrefKeys
import io.github.pulsebar.model.PulseBarConfig
import io.github.pulsebar.view.BatteryBarView
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Core SystemUI runtime engine for PulseBar.
 *
 * Coordinates:
 *  - LSPosed RemotePreferences ("pulsebar_config") live reloading
 *  - BatteryBarView injection & live updates across PhoneStatusBarView / OplusPhoneStatusBarView
 *  - Status bar Clock beautification & drift-free screen-aware 1-second ticker
 *  - Status bar icon slot decluttering with instant live toggle & restore
 *  - Non-blocking diagnostics logging to xposed.log, logcat ("PulseBar"), and cache file
 */
internal class PulseBarEngine(private val xposed: XposedInterface) {

    companion object {
        private const val TAG = "PulseBar"
        private const val MAX_LOG_BYTES = 128 * 1024L
    }

    private data class OriginalClockStyle(
        val textSizePx: Float,
        val typeface: Typeface?,
        val fontFeatureSettings: String?
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val logExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "PulseBarLogger").apply { isDaemon = true }
    }
    private val logDateFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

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

    private val screenReceiverRegistered = AtomicBoolean(false)
    private val installedHooks = CopyOnWriteArrayList<String>()

    // Tracked injected BatteryBarView instances
    private val batteryBars = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<BatteryBarView, Boolean>())
    )

    // Tracked status bar Clock TextViews and their original unmodified styling
    private val clockStyles = Collections.synchronizedMap(WeakHashMap<TextView, OriginalClockStyle>())
    private val attachedClockListeners = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<TextView, Boolean>())
    )

    // Tracked icon controller instances and original system-requested slot visibility
    private val iconControllers = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    )
    private val slotOriginalVisibility = ConcurrentHashMap<String, Boolean>()
    private val isReapplyingIcons = ThreadLocal<Boolean>()
    private val isReapplyingClock = ThreadLocal<Boolean>()

    // CRITICAL: Strong field reference mandatory because RemotePreferences stores listeners in a WeakHashMap!
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        runCatching {
            val updated = PulseBarConfig.fromPreferences(prefs)
            config = updated
            logInfo("Live config reloaded (key=$key, enabled=${updated.moduleEnabled}, preset=${updated.batteryBarPreset.key}, sec=${updated.clockShowSeconds})")
            mainHandler.post { applyLiveConfigToAllViews(updated) }
        }.onFailure { t ->
            logError("Error reloading RemotePreferences (key=$key)", t)
        }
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
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            config = PulseBarConfig.fromPreferences(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            logInfo(
                "RemotePreferences attached: enabled=${config.moduleEnabled}, " +
                    "batteryBar=${config.batteryBarEnabled}(${config.batteryBarPreset.key}), " +
                    "clock=${config.clockEnabled}(sec=${config.clockShowSeconds})"
            )
        } catch (t: Throwable) {
            logError("Failed to attach RemotePreferences(${PrefKeys.PREF_GROUP})", t)
        }
    }

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
    }

    fun logSummary() {
        logInfo("Installed ${installedHooks.size} hooks: ${installedHooks.joinToString(", ")}")
    }

    // -------------------------------------------------------------------------
    // 1. Battery Bar Injection
    // -------------------------------------------------------------------------

    fun onStatusBarViewReady(view: View) {
        ensureContext(view.context)
        val container = resolveOverlayContainer(view) ?: run {
            logInfo("Skipped BatteryBar injection on non-overlay container: ${view.javaClass.simpleName}")
            return
        }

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

        if (bar.id <= 0) {
            bar.id = View.generateViewId()
        }
        runCatching {
            container.addView(bar, lp)
            bar.bringToFront()
            batteryBars.add(bar)
            logInfo("Injected BatteryBarView into ${container.javaClass.name} (total tracked=${batteryBars.size}, id=${bar.id})")
        }.onFailure { err ->
            logWarn("Failed injecting BatteryBarView into ${container.javaClass.name}: ${err.message}")
        }
    }

    fun onStatusBarConfigurationChanged(view: View) {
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
        }
    }

    private fun resolveOverlayContainer(view: View): ViewGroup? {
        if (view is FrameLayout || view is RelativeLayout) {
            return view
        }
        var parent = view.parent
        var hops = 0
        while (parent is ViewGroup && hops < 3) {
            if (parent is FrameLayout || parent is RelativeLayout) {
                return parent
            }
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

    // -------------------------------------------------------------------------
    // 2. Status Bar Clock Beautifier
    // -------------------------------------------------------------------------

    fun formatClockIfEnabled(clockView: TextView, originalText: CharSequence?): CharSequence? {
        ensureContext(clockView.context)
        trackClock(clockView)
        val cfg = config
        if (!cfg.moduleEnabled || !cfg.clockEnabled) {
            return originalText
        }
        val is24Hour = runCatching { DateFormat.is24HourFormat(clockView.context) }.getOrDefault(true)
        return ClockFormatter.format(Calendar.getInstance(), cfg, is24Hour)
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
                clockStyles[tv] = OriginalClockStyle(
                    textSizePx = tv.textSize,
                    typeface = tv.typeface,
                    fontFeatureSettings = tv.fontFeatureSettings
                )
                logInfo("Tracked status bar clock: ${tv.javaClass.name} (origPx=${tv.textSize})")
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
                // Restore original styling cleanly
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

            // 1) Scaled font size computed strictly from unmodified original px
            val targetPx = ClockFormatter.scaledTextSizePx(orig.textSizePx, cfg)
            if (kotlin.math.abs(tv.textSize - targetPx) > 0.25f) {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetPx)
            }

            // 2) Bold toggle
            val targetStyle = if (cfg.clockBold) Typeface.BOLD else (orig.typeface?.style ?: Typeface.NORMAL)
            val desiredTypeface = if (cfg.clockBold) {
                Typeface.create(orig.typeface ?: Typeface.DEFAULT, Typeface.BOLD)
            } else {
                orig.typeface
            }
            if (tv.typeface != desiredTypeface && tv.typeface?.style != targetStyle || !cfg.clockBold && tv.typeface != orig.typeface) {
                tv.typeface = desiredTypeface
            }

            // 3) Tabular numerals so seconds never jitter horizontally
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

            // 4) Apply formatted text (covers ColorOS StatClock subclasses that bypass getSmallTime)
            if (forceFormatText) {
                val is24Hour = runCatching { DateFormat.is24HourFormat(tv.context) }.getOrDefault(true)
                val formatted = ClockFormatter.format(Calendar.getInstance(), cfg, is24Hour)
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
            val zeroArg = ReflectionUtil.findMethodExact(tv.javaClass, "updateClock")
            if (zeroArg != null) {
                zeroArg.invoke(tv)
                return
            }
            val oneBool = ReflectionUtil.findMethodExact(
                tv.javaClass,
                "updateClock",
                Boolean::class.javaPrimitiveType!!
            )
            oneBool?.invoke(tv, false)
        }
    }

    private fun hasAttachedClock(): Boolean {
        val clocks = synchronized(clockStyles) { clockStyles.keys.toList() }
        return clocks.any { it.isAttachedToWindow && it.visibility == View.VISIBLE }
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

    // -------------------------------------------------------------------------
    // 3. Status Bar Icon Declutter
    // -------------------------------------------------------------------------

    fun trackIconController(controller: Any?) {
        if (controller != null) {
            iconControllers.add(controller)
        }
    }

    /**
     * Evaluates a StatusBarIconController.setIconVisibility(slot, visible) call.
     * Records the real system-requested visibility and returns the effective visibility to pass onward.
     */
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

    /**
     * Evaluates IconManager.onIconAdded(..., slot, blocked, ...).
     * Returns true if the slot should be marked blocked.
     */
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

    /**
     * Called after setIcon(slot, ...) so newly set icons matching a hidden slot are immediately suppressed.
     */
    fun onIconSet(controller: Any?, slot: String?) {
        if (isReapplyingIcons.get() == true) return
        trackIconController(controller)
        if (slot.isNullOrBlank()) return
        slotOriginalVisibility.putIfAbsent(slot, true)
        if (controller != null && IconSlotFilter.shouldHideSlot(slot, config)) {
            invokeSetIconVisibility(controller, slot, false)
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
            val m = ReflectionUtil.findMethodExact(
                controller.javaClass,
                "setIconVisibility",
                String::class.java,
                Boolean::class.javaPrimitiveType!!
            )
            m?.invoke(controller, slot, visible)
        }
    }

    // -------------------------------------------------------------------------
    // Live Config Push & Screen Lifecycle
    // -------------------------------------------------------------------------

    private fun applyLiveConfigToAllViews(updated: PulseBarConfig) {
        // 1) Battery bars
        synchronized(batteryBars) {
            for (bar in batteryBars) {
                bar.applyConfig(updated)
            }
        }
        // 2) Clocks + ticker
        refreshAllClocks()
        rescheduleSecondTicker()
        // 3) Icon declutter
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
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(screenReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    app.registerReceiver(screenReceiver, filter)
                }
                logInfo("Registered screen interactive receiver (interactive=$isScreenInteractive)")
            } catch (t: Throwable) {
                screenReceiverRegistered.set(false)
                logError("Failed to register screen receiver", t)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Diagnostics Logging (xposed.log + Logcat "PulseBar" + SystemUI cache file)
    // -------------------------------------------------------------------------

    fun logInfo(message: String) {
        runCatching { xposed.log(Log.INFO, TAG, message) }
        runCatching { Log.i(TAG, message) }
        appendFileLog("I", message)
    }

    fun logWarn(message: String) {
        runCatching { xposed.log(Log.WARN, TAG, message) }
        runCatching { Log.w(TAG, message) }
        appendFileLog("W", message)
    }

    fun logError(message: String, t: Throwable? = null) {
        if (t != null) {
            runCatching { xposed.log(Log.ERROR, TAG, message, t) }
            runCatching { Log.e(TAG, message, t) }
            appendFileLog("E", "$message: ${t.javaClass.simpleName}: ${t.message}")
        } else {
            runCatching { xposed.log(Log.ERROR, TAG, message) }
            runCatching { Log.e(TAG, message) }
            appendFileLog("E", message)
        }
    }

    private fun appendFileLog(level: String, message: String) {
        val ctxRef = WeakReference(appContext)
        logExecutor.execute {
            runCatching {
                val file = resolveLogFile(ctxRef.get()) ?: return@execute
                file.parentFile?.mkdirs()
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val tailBytes = file.readBytes().takeLast((MAX_LOG_BYTES / 2).toInt()).toByteArray()
                    file.writeBytes(tailBytes)
                }
                val ts = synchronized(logDateFormat) { logDateFormat.format(Date()) }
                val line = "$ts $level/$TAG: $message\n"
                FileOutputStream(file, true).use { it.write(line.toByteArray(Charsets.UTF_8)) }
            }
        }
    }

    private fun resolveLogFile(ctx: Context?): File? {
        val preferred = File(PrefKeys.SYSTEMUI_LOG_PATH)
        val parent = preferred.parentFile
        if (parent != null && (parent.exists() || parent.mkdirs()) && parent.canWrite()) {
            return preferred
        }
        val cacheDir = ctx?.cacheDir ?: return null
        return File(cacheDir, "pulsebar.log")
    }
}
