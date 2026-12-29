package io.github.aodcraft.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import io.github.aodcraft.model.AodConfig
import io.github.aodcraft.model.AodScheduleEngine
import io.github.aodcraft.model.PrefKeys
import io.github.aodcraft.model.TelemetryFormatter
import io.github.aodcraft.view.AodAccentView
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Runtime coordinator injected into com.android.systemui.
 *
 * Responsibilities:
 *  - Syncs configuration live via LSPosed API 102 RemotePreferences("aodcraft_config") with a strong listener ref
 *  - Tracks real-time battery %, temperature (°C), and charging status via sticky ACTION_BATTERY_CHANGED
 *  - Injects and positions [AodAccentView] ONLY while dozing (isDozing == true), hiding immediately on wake
 *  - Computes daytime/nighttime AOD brightness overrides and quiet-hours AOD pausing
 *  - Guards notification icon colors against monochrome Doze desaturation when enabled
 */
internal class AodCraftEngine(private val xposed: XposedInterface) {

    companion object {
        private const val TAG = "AodCraftEngine"
        private const val LOGCAT_TAG = "AodCraft"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val initialized = AtomicBoolean(false)
    private val installedHooks = CopyOnWriteArrayList<String>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var config: AodConfig = AodConfig()

    @Volatile
    private var isDozing: Boolean = false

    @Volatile
    private var dozeAmount: Float = 0f

    @Volatile
    private var batteryPercent: Int = 85

    @Volatile
    private var batteryTempTenthsC: Int = 330

    @Volatile
    private var isCharging: Boolean = false

    @Volatile
    private var oplusAodContainerRef: WeakReference<ViewGroup>? = null

    @Volatile
    private var shadeContainerRef: WeakReference<ViewGroup>? = null

    @Volatile
    private var accentViewRef: WeakReference<AodAccentView>? = null

    // Strong reference is mandatory: LSPosed RemotePreferences stores listeners in a WeakHashMap.
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        reloadConfig(prefs, "prefChanged:$key")
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            updateBatteryFromIntent(intent)
        }
    }

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
    }

    fun logInstalledHookSummary() {
        logInfo("SystemUI hooks active (${installedHooks.size}): ${installedHooks.joinToString(", ")}")
    }

    fun onSystemUiApplicationCreated(context: Context) {
        appContext = context.applicationContext ?: context
        if (!initialized.compareAndSet(false, true)) return

        initRemotePreferences()
        registerBatteryMonitor(appContext!!)
        logInfo("Engine initialized in SystemUI; config=${config.palette.key}, day=${config.dayBrightnessPercent}%, night=${config.nightBrightnessPercent}%")
    }

    private fun initRemotePreferences() {
        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            reloadConfig(prefs, "init")
        } catch (t: Throwable) {
            logWarn("Failed to open RemotePreferences(${PrefKeys.PREF_GROUP}): ${t.message}")
        }
    }

    private fun reloadConfig(prefs: SharedPreferences?, reason: String) {
        val updated = AodConfig.fromPreferences(prefs)
        config = updated
        logInfo(
            "Config synced ($reason): enabled=${updated.moduleEnabled}, widget=${updated.widgetEnabled}, " +
                "bright=${updated.brightnessOverrideEnabled} (${updated.dayBrightnessPercent}%/${updated.nightBrightnessPercent}%), " +
                "quietPause=${updated.autoPauseNightAod} (${AodScheduleEngine.formatMinuteOfDay(updated.nightStartMinute)}-${AodScheduleEngine.formatMinuteOfDay(updated.nightEndMinute)}), " +
                "palette=${updated.palette.key}"
        )
        mainHandler.post { syncWidgetStateOnMain("config:$reason") }
    }

    private fun registerBatteryMonitor(ctx: Context) {
        try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val sticky = ctx.registerReceiver(batteryReceiver, filter)
            if (sticky != null) {
                updateBatteryFromIntent(sticky)
            }
        } catch (t: Throwable) {
            logWarn("Failed to register battery receiver: ${t.message}")
        }
    }

    private fun updateBatteryFromIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 320)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)

        if (level >= 0 && scale > 0) {
            batteryPercent = TelemetryFormatter.formatBatteryLevel(level, scale)
        }
        batteryTempTenthsC = temp
        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0

        mainHandler.post {
            accentViewRef?.get()?.updateTelemetry(batteryPercent, batteryTempTenthsC, isCharging)
        }
    }

    fun onShadeWindowContainerAvailable(container: ViewGroup) {
        if (appContext == null) {
            onSystemUiApplicationCreated(container.context)
        }
        shadeContainerRef = WeakReference(container)
        mainHandler.post { syncWidgetStateOnMain("shadeContainer") }
    }

    fun onOplusAodContainerAvailable(container: ViewGroup) {
        if (appContext == null) {
            onSystemUiApplicationCreated(container.context)
        }
        oplusAodContainerRef = WeakReference(container)
        mainHandler.post { syncWidgetStateOnMain("oplusAodContainer") }
    }

    fun onDozingChanged(dozing: Boolean, source: String) {
        if (isDozing == dozing) return
        isDozing = dozing
        if (!dozing) {
            dozeAmount = 0f
        } else if (dozeAmount < 0.05f) {
            dozeAmount = 1f
        }
        logInfo("Doze state changed ($source): isDozing=$isDozing, pauseNow=${shouldPauseAodNow()}")
        mainHandler.post { syncWidgetStateOnMain("dozing:$source") }
    }

    fun onDozeAmountChanged(amount: Float) {
        val clamped = amount.coerceIn(0f, 1f)
        dozeAmount = clamped
        if (clamped < 0.05f) {
            mainHandler.post {
                val view = accentViewRef?.get()
                if (view != null && view.visibility != View.GONE) {
                    view.visibility = View.GONE
                    view.alpha = 0f
                }
            }
        } else if (isDozing) {
            mainHandler.post { syncWidgetStateOnMain("dozeAmount") }
        }
    }

    /**
     * Strict Doze visibility guard:
     * Injects [AodAccentView] ONLY while isDozing == true (and not in night quiet-hours pause),
     * and sets View.GONE immediately upon wake or disable.
     */
    private fun syncWidgetStateOnMain(reason: String) {
        val cfg = config
        val shouldShow = isDozing &&
            dozeAmount >= 0.05f &&
            cfg.moduleEnabled &&
            cfg.widgetEnabled &&
            !shouldPauseAodNow()

        if (!shouldShow) {
            val existing = accentViewRef?.get()
            if (existing != null) {
                existing.alpha = 0f
                existing.visibility = View.GONE
            }
            return
        }

        val host = resolvePreferredHostContainer() ?: return
        val accentView = ensureAccentViewAttached(host) ?: return

        val effectivePercent = AodScheduleEngine.resolveEffectiveBrightnessPercent(
            cfg,
            AodScheduleEngine.currentMinuteOfDay()
        )
        accentView.updateConfig(cfg)
        accentView.updateTelemetry(batteryPercent, batteryTempTenthsC, isCharging)
        accentView.setSimulatedDimFactor(AodScheduleEngine.percentToPreviewDimFactor(effectivePercent))
        updateWidgetLayoutPosition(accentView, host, cfg.widgetVerticalBiasPercent)

        accentView.alpha = dozeAmount.coerceIn(0.15f, 1f)
        if (accentView.visibility != View.VISIBLE) {
            accentView.visibility = View.VISIBLE
            logInfo("AodAccentView shown ($reason) in ${host.javaClass.simpleName}, dim=$effectivePercent%")
        }
    }

    private fun resolvePreferredHostContainer(): ViewGroup? {
        val oplus = oplusAodContainerRef?.get()
        if (oplus != null && oplus.isAttachedToWindow) {
            return oplus
        }
        val shade = shadeContainerRef?.get()
        if (shade != null && shade.isAttachedToWindow) {
            return shade
        }
        return oplus ?: shade
    }

    private fun ensureAccentViewAttached(host: ViewGroup): AodAccentView? {
        return try {
            val existingInHost = host.findViewWithTag<View>(AodAccentView.VIEW_TAG) as? AodAccentView
            if (existingInHost != null) {
                accentViewRef = WeakReference(existingInHost)
                return existingInHost
            }

            val existing = accentViewRef?.get()
            val view = if (existing != null) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                existing
            } else {
                AodAccentView(host.context).apply {
                    tag = AodAccentView.VIEW_TAG
                    visibility = View.GONE
                }
            }

            if (view.id <= 0) {
                view.id = View.generateViewId()
            }
            val lp = createOverlayLayoutParams(host, config.widgetVerticalBiasPercent)
            host.addView(view, lp)
            accentViewRef = WeakReference(view)
            view
        } catch (t: Throwable) {
            logWarn("Failed attaching AodAccentView to ${host.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    private fun createOverlayLayoutParams(host: ViewGroup, biasPercent: Int): ViewGroup.LayoutParams {
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        val screenH = if (host.height > 0) host.height else host.resources.displayMetrics.heightPixels
        val topMargin = ((screenH * (biasPercent / 100f)) - dp(host.context, 38f)).roundToInt()
            .coerceIn(dp(host.context, 96f).roundToInt(), max(dp(host.context, 120f).roundToInt(), screenH - dp(host.context, 120f).roundToInt()))
        lp.topMargin = topMargin
        return lp
    }

    private fun updateWidgetLayoutPosition(view: AodAccentView, host: ViewGroup, biasPercent: Int) {
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val screenH = if (host.height > 0) host.height else host.resources.displayMetrics.heightPixels
        val targetTop = ((screenH * (biasPercent / 100f)) - dp(host.context, 38f)).roundToInt()
            .coerceIn(dp(host.context, 96f).roundToInt(), max(dp(host.context, 120f).roundToInt(), screenH - dp(host.context, 120f).roundToInt()))
        if (abs(lp.topMargin - targetTop) > 4) {
            lp.topMargin = targetTop
            view.layoutParams = lp
        }
    }

    fun shouldPauseAodNow(): Boolean {
        val cfg = config
        return AodScheduleEngine.shouldPauseAod(cfg, AodScheduleEngine.currentMinuteOfDay())
    }

    /**
     * Overrides float Doze brightness values (Android 14-16 float display brightness APIs).
     * Returns null when no override should be applied.
     */
    fun computeOverrideBrightnessFloat(original: Float): Float? {
        val cfg = config
        if (!cfg.moduleEnabled) return null
        if (original.isNaN() || original <= 0f) return null

        if (shouldPauseAodNow()) {
            return 0f
        }
        if (!cfg.brightnessOverrideEnabled) return null

        val effectivePercent = AodScheduleEngine.resolveEffectiveBrightnessPercent(
            cfg,
            AodScheduleEngine.currentMinuteOfDay()
        )
        return AodScheduleEngine.percentToFloatBrightness(effectivePercent)
    }

    /**
     * Overrides integer Doze brightness values (255 AOSP scale or 4095/8191 Oplus high-bit scale).
     * Returns null when no override should be applied.
     */
    fun computeOverrideBrightnessInt(original: Int): Int? {
        val cfg = config
        if (!cfg.moduleEnabled) return null
        if (original <= 0) return null

        if (shouldPauseAodNow()) {
            return 0
        }
        if (!cfg.brightnessOverrideEnabled) return null

        val effectivePercent = AodScheduleEngine.resolveEffectiveBrightnessPercent(
            cfg,
            AodScheduleEngine.currentMinuteOfDay()
        )
        val scale = when {
            original > 4095 -> 8191
            original > 255 -> 4095
            else -> 255
        }
        return AodScheduleEngine.percentToScaledIntBrightness(effectivePercent, scale)
    }

    /**
     * Maps Display.STATE_DOZE / STATE_DOZE_SUSPEND to STATE_OFF when night quiet-hours auto-pause is active.
     */
    fun filterDisplayStateForNightPause(state: Int): Int {
        if (!shouldPauseAodNow()) return state
        return if (state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND) {
            Display.STATE_OFF
        } else {
            state
        }
    }

    /**
     * Returns true when SystemUI is attempting to apply an achromatic (white/gray) monochrome tint
     * onto a notification icon during Doze while the user enabled colorful notification tint preservation.
     */
    fun shouldPreserveNotificationColor(incomingColor: Int): Boolean {
        val cfg = config
        if (!cfg.moduleEnabled || !cfg.preserveNotificationTint || !isDozing) return false
        return isAchromaticMonochromeTint(incomingColor)
    }

    private fun isAchromaticMonochromeTint(color: Int): Boolean {
        val alpha = Color.alpha(color)
        if (alpha == 0) return false
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val spread = max(r, max(g, b)) - min(r, min(g, b))
        return spread <= 18
    }

    private fun dp(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun logInfo(msg: String) {
        xposed.log(Log.INFO, TAG, msg)
        Log.i(LOGCAT_TAG, msg)
    }

    fun logWarn(msg: String) {
        xposed.log(Log.WARN, TAG, msg)
        Log.w(LOGCAT_TAG, msg)
    }
}
