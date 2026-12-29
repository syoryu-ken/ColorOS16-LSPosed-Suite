package io.github.edgeaura.xposed

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.ViewGroup
import io.github.edgeaura.model.AppColorResolver
import io.github.edgeaura.model.AuraStyle
import io.github.edgeaura.model.ChargeColorMapper
import io.github.edgeaura.model.EdgeAuraConfig
import io.github.edgeaura.model.NotificationBurstFilter
import io.github.edgeaura.model.NotificationFilterRules
import io.github.edgeaura.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runtime engine inside com.android.systemui coordinating:
 *  - LSPosed API 102 RemotePreferences live config sync + 1-tap remote test commands
 *  - Defensive multi-path notification trigger handling with 600ms burst deduplication
 *  - Charging cable connection broadcast receiver (ACTION_POWER_CONNECTED) -> Charge Surge
 *  - Main-thread EdgeAuraView overlay playback
 */
internal class EdgeAuraEngine(private val xposed: XposedInterface) {

    companion object {
        private const val LOG_TAG = "EdgeAura"
        private const val STARTUP_GRACE_MS = 3500L
        private const val CHARGE_DEBOUNCE_MS = 1200L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val overlay = EdgeAuraOverlayController { msg -> logInfo(msg) }
    private val burstFilter = NotificationBurstFilter(NotificationBurstFilter.DEFAULT_BURST_WINDOW_MS)
    private val installedHooks = CopyOnWriteArrayList<String>()

    private val prefsInitialized = AtomicBoolean(false)
    private val powerReceiverRegistered = AtomicBoolean(false)

    private val engineStartRealtimeMs = SystemClock.elapsedRealtime()

    @Volatile
    private var systemUiContext: Context? = null

    @Volatile
    private var currentConfig: EdgeAuraConfig = EdgeAuraConfig.DEFAULT

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var lastHandledTestSeq: Long = 0L

    @Volatile
    private var lastChargeTriggerMs: Long = 0L

    // CRITICAL: Keep a strong field reference because RemotePreferences stores listeners weakly!
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        handleRemotePrefsChanged(prefs, key)
    }

    private val powerConnectedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != Intent.ACTION_POWER_CONNECTED) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastChargeTriggerMs < CHARGE_DEBOUNCE_MS) return
            lastChargeTriggerMs = now

            val cfg = currentConfig
            if (!cfg.enabled || !cfg.chargeEnabled) {
                logInfo("Power connected ignored (enabled=${cfg.enabled}, chargeEnabled=${cfg.chargeEnabled})")
                return
            }

            val ctx = context ?: systemUiContext
            val batteryLevel = readBatteryLevel(ctx)
            val palette = ChargeColorMapper.paletteForBatteryLevel(batteryLevel)
            val tier = ChargeColorMapper.tierForBatteryLevel(batteryLevel)
            logInfo("ACTION_POWER_CONNECTED: battery=$batteryLevel% (${tier.label}) -> Charge Surge")

            mainHandler.post {
                overlay.playAura(
                    config = cfg,
                    styleOverride = AuraStyle.CHARGE_SURGE,
                    paletteOverride = palette,
                    reason = "charge:${batteryLevel}%"
                )
            }
        }
    }

    fun initRemotePreferences() {
        if (!prefsInitialized.compareAndSet(false, true)) return
        runCatching {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            currentConfig = PrefKeys.readConfig(prefs)
            lastHandledTestSeq = prefs.getLong(PrefKeys.CMD_TEST_SEQ, 0L)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            logInfo(
                "RemotePreferences bound: enabled=${currentConfig.enabled}, " +
                    "style=${currentConfig.style.key}, theme=${currentConfig.theme.key}, " +
                    "corner=${currentConfig.cornerRadiusDp}dp"
            )
        }.onFailure { err ->
            logWarn("Failed to bind RemotePreferences: ${err.message}")
        }
    }

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
    }

    fun logHookSummary() {
        logInfo("Installed ${installedHooks.size} hooks in SystemUI: ${installedHooks.joinToString(", ")}")
    }

    fun onSystemUiContextAvailable(context: Context, source: String) {
        val appCtx = context.applicationContext ?: context
        if (systemUiContext == null) {
            systemUiContext = appCtx
            logInfo("Captured SystemUI Context from $source")
        }
        overlay.setContext(appCtx)
        ensurePowerReceiverRegistered(appCtx)
    }

    fun onRootWindowAttached(rootView: ViewGroup, sourceLabel: String) {
        onSystemUiContextAvailable(rootView.context, sourceLabel)
        mainHandler.post {
            overlay.attachToRootWindow(rootView, sourceLabel)
        }
    }

    /**
     * Handles notification arrivals from any of the hooked SystemUI notification pipeline paths.
     */
    fun onNotificationHookTriggered(source: String, args: List<Any?>) {
        val cfg = currentConfig
        if (!cfg.enabled || !cfg.notifyEnabled) return

        // Suppress stale notifications replayed during SystemUI startup
        val now = SystemClock.elapsedRealtime()
        if (now - engineStartRealtimeMs < STARTUP_GRACE_MS) return

        val sbn = extractStatusBarNotification(args) ?: return
        val pkg = sbn.packageName ?: return
        val notif = sbn.notification
        val flags = notif?.flags ?: 0
        val isOngoing = sbn.isOngoing

        val rankingMap = args.firstOrNull { it is NotificationListenerService.RankingMap }
            as? NotificationListenerService.RankingMap
        var importance: Int? = null
        var isAmbientOrSilent = false

        if (rankingMap != null && !sbn.key.isNullOrBlank()) {
            runCatching {
                val ranking = NotificationListenerService.Ranking()
                if (rankingMap.getRanking(sbn.key, ranking)) {
                    importance = ranking.importance
                    if (ranking.isAmbient) {
                        isAmbientOrSilent = true
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val ch = ranking.channel
                        if (ch != null && ch.importance <= NotificationFilterRules.IMPORTANCE_LOW) {
                            isAmbientOrSilent = true
                        }
                    }
                }
            }
        }

        // Also detect silent notification categories or zero-priority alerts defensively
        if (notif != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (notif.category == Notification.CATEGORY_SERVICE ||
                notif.category == Notification.CATEGORY_PROGRESS
            ) {
                isAmbientOrSilent = true
            }
        }

        if (NotificationFilterRules.shouldIgnoreNotification(
                packageName = pkg,
                flags = flags,
                isOngoing = isOngoing,
                importance = importance,
                isAmbientOrSilent = isAmbientOrSilent,
                ignoreSilentOrOngoing = cfg.ignoreSilentOrOngoing
            )
        ) {
            return
        }

        if (!burstFilter.shouldAllow(pkg, sbn.key, now)) {
            return
        }

        val palette = AppColorResolver.resolveNotificationPalette(pkg, cfg)
        val appLabel = AppColorResolver.resolveAppDisplayName(pkg) ?: pkg
        logInfo("Notification aura [$source]: pkg=$pkg ($appLabel) style=${cfg.style.key}")

        mainHandler.post {
            overlay.playAura(
                config = cfg,
                styleOverride = cfg.style,
                paletteOverride = palette,
                reason = "notify:$pkg"
            )
        }
    }

    private fun handleRemotePrefsChanged(prefs: SharedPreferences?, key: String?) {
        val activePrefs = prefs ?: remotePrefs ?: return
        val newConfig = PrefKeys.readConfig(activePrefs)
        currentConfig = newConfig

        if (!newConfig.enabled) {
            mainHandler.post { overlay.stopAll() }
        }

        val testSeq = activePrefs.getLong(PrefKeys.CMD_TEST_SEQ, 0L)
        if (testSeq > lastHandledTestSeq && testSeq > 0L) {
            lastHandledTestSeq = testSeq
            val testType = activePrefs.getString(PrefKeys.CMD_TEST_TYPE, PrefKeys.TEST_TYPE_NOTIFY)
                ?: PrefKeys.TEST_TYPE_NOTIFY
            handleRemoteTestCommand(testType, newConfig)
        } else if (key != null && key != PrefKeys.CMD_TEST_SEQ && key != PrefKeys.CMD_TEST_TYPE) {
            logInfo(
                "Config synced ($key): enabled=${newConfig.enabled}, style=${newConfig.style.key}, " +
                    "theme=${newConfig.theme.key}, r=${newConfig.cornerRadiusDp}dp, w=${newConfig.strokeWidthDp}dp"
            )
        }
    }

    private fun handleRemoteTestCommand(testType: String, cfg: EdgeAuraConfig) {
        logInfo("Remote test command received: type=$testType")
        when (testType) {
            PrefKeys.TEST_TYPE_CHARGE -> {
                val level = readBatteryLevel(systemUiContext).takeIf { it >= 0 } ?: 85
                val palette = ChargeColorMapper.paletteForBatteryLevel(level)
                mainHandler.post {
                    overlay.playAura(
                        config = cfg,
                        styleOverride = AuraStyle.CHARGE_SURGE,
                        paletteOverride = palette,
                        reason = "test:charge($level%)"
                    )
                }
            }
            PrefKeys.TEST_TYPE_WECHAT -> {
                val palette = AppColorResolver.buildNeonPalette(AppColorResolver.WECHAT.colorInt)
                mainHandler.post {
                    overlay.playAura(
                        config = cfg,
                        styleOverride = cfg.style,
                        paletteOverride = palette,
                        reason = "test:wechat"
                    )
                }
            }
            PrefKeys.TEST_TYPE_BILI -> {
                val palette = AppColorResolver.buildNeonPalette(AppColorResolver.BILIBILI.colorInt)
                mainHandler.post {
                    overlay.playAura(
                        config = cfg,
                        styleOverride = cfg.style,
                        paletteOverride = palette,
                        reason = "test:bili"
                    )
                }
            }
            else -> {
                mainHandler.post {
                    overlay.playAura(
                        config = cfg,
                        styleOverride = cfg.style,
                        paletteOverride = cfg.theme.paletteColors(),
                        reason = "test:notify"
                    )
                }
            }
        }
    }

    private fun ensurePowerReceiverRegistered(context: Context) {
        if (!powerReceiverRegistered.compareAndSet(false, true)) return
        runCatching {
            val filter = IntentFilter(Intent.ACTION_POWER_CONNECTED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(powerConnectedReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(powerConnectedReceiver, filter)
            }
            logInfo("Registered ACTION_POWER_CONNECTED charging aura receiver")
        }.onFailure { err ->
            powerReceiverRegistered.set(false)
            logWarn("Failed to register charging receiver: ${err.message}")
        }
    }

    private fun extractStatusBarNotification(args: List<Any?>): StatusBarNotification? {
        for (arg in args) {
            if (arg == null) continue
            if (arg is StatusBarNotification) return arg

            // Handle NotificationEntry (AOSP / ColorOS) via getSbn() or mSbn field
            val fromMethod = runCatching {
                ReflectionUtil.findMethodExact(arg.javaClass, "getSbn")?.invoke(arg) as? StatusBarNotification
            }.getOrNull()
            if (fromMethod != null) return fromMethod

            val fromField = ReflectionUtil.getFieldValue(arg, "mSbn") as? StatusBarNotification
                ?: ReflectionUtil.getFieldValue(arg, "sbn") as? StatusBarNotification
            if (fromField != null) return fromField
        }
        return null
    }

    private fun readBatteryLevel(context: Context?): Int {
        if (context == null) return -1
        runCatching {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (cap in 0..100) return cap
        }
        return runCatching {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
        }.getOrDefault(-1)
    }

    fun logInfo(msg: String) {
        runCatching { Log.i(LOG_TAG, msg) }
        runCatching { xposed.log(Log.INFO, LOG_TAG, msg) }
    }

    fun logWarn(msg: String) {
        runCatching { Log.w(LOG_TAG, msg) }
        runCatching { xposed.log(Log.WARN, LOG_TAG, msg) }
    }
}
