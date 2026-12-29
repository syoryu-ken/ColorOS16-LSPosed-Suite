package io.github.colorosnova.xposed

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.Display
import android.view.ViewGroup
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.edgeaura.AppColorResolver
import io.github.colorosnova.model.edgeaura.AuraStyle
import io.github.colorosnova.model.edgeaura.ChargeColorMapper
import io.github.colorosnova.model.edgeaura.EdgeAuraConfig
import io.github.colorosnova.model.edgeaura.EdgeAuraPrefKeys
import io.github.colorosnova.model.edgeaura.NotificationBurstFilter
import io.github.colorosnova.model.edgeaura.NotificationFilterRules
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

internal class EdgeAuraEngine(private val xposed: XposedInterface) {

    companion object {
        private const val FEATURE = "EdgeAura"
        private const val STARTUP_GRACE_MS = 3500L
        private const val LISTENER_REPLAY_SUPPRESS_MS = 2500L
        private const val CHARGE_DEBOUNCE_MS = 1200L
        private const val IGNORED_KEY_TTL_MS = 2500L
        private const val MAX_TRACKED_KEYS = 96
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val overlay = EdgeAuraOverlayController { msg -> NovaLog.i(FEATURE, msg) }
    private val burstFilter = NotificationBurstFilter(NotificationBurstFilter.DEFAULT_BURST_WINDOW_MS)
    private val installedHooks = CopyOnWriteArrayList<String>()

    private val prefsInitialized = AtomicBoolean(false)
    private val powerReceiverRegistered = AtomicBoolean(false)

    private val engineStartRealtimeMs = SystemClock.elapsedRealtime()

    @Volatile
    private var lastListenerConnectedMs: Long = 0L

    @Volatile
    private var chargePriorityUntilMs: Long = 0L

    // Short-TTL ignored key cache so downstream hooks cannot bypass an early silent/ongoing rejection (EA-01)
    private val ignoredKeysLock = Any()
    private val recentIgnoredKeys = LinkedHashMap<String, Long>()

    // Tracks sbn.key -> last seen postTime to detect FLAG_ONLY_ALERT_ONCE in-place updates (EA-06)
    private val seenPostsLock = Any()
    private val seenPostTimes = LinkedHashMap<String, Long>()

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

    // Mandatory strong reference for RemotePreferences WeakHashMap listener registry.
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
                NovaLog.i(FEATURE, "Power connected ignored (enabled=${cfg.enabled}, chargeEnabled=${cfg.chargeEnabled})")
                return
            }

            val ctx = context ?: systemUiContext
            if (!isDisplayVisibleForAura(ctx)) {
                return
            }

            val batteryLevel = readBatteryLevel(ctx)
            val palette = ChargeColorMapper.paletteForBatteryLevel(batteryLevel)
            val tier = ChargeColorMapper.tierForBatteryLevel(batteryLevel)
            chargePriorityUntilMs = now + cfg.clamped().durationMs.toLong()
            NovaLog.i(FEATURE, "ACTION_POWER_CONNECTED: battery=$batteryLevel% (${tier.label}) -> Charge Surge")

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
            val prefs = xposed.getRemotePreferences(EdgeAuraPrefKeys.PREF_GROUP)
            remotePrefs = prefs
            currentConfig = EdgeAuraPrefKeys.readConfig(prefs)
            lastHandledTestSeq = prefs.getLong(EdgeAuraPrefKeys.CMD_TEST_SEQ, 0L)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            NovaLog.i(
                FEATURE,
                "RemotePreferences(${EdgeAuraPrefKeys.PREF_GROUP}) bound: enabled=${currentConfig.enabled}, " +
                    "style=${currentConfig.style.key}, theme=${currentConfig.theme.key}, " +
                    "corner=${currentConfig.cornerRadiusDp}dp"
            )
        }.onFailure { err ->
            NovaLog.w(FEATURE, "Failed to bind RemotePreferences: ${err.message}")
        }
    }

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
    }

    fun logHookSummary() {
        NovaLog.i(FEATURE, "Installed ${installedHooks.size} hooks in SystemUI: ${installedHooks.joinToString(", ")}")
    }

    fun onListenerConnected() {
        lastListenerConnectedMs = SystemClock.elapsedRealtime()
    }

    fun onSystemUiContextAvailable(context: Context, source: String) {
        val appCtx = context.applicationContext ?: context
        if (systemUiContext == null) {
            systemUiContext = appCtx
            NovaLog.i(FEATURE, "Captured SystemUI Context from $source")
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

    fun onNotificationHookTriggered(source: String, args: List<Any?>) {
        val cfg = currentConfig
        if (!cfg.enabled || !cfg.notifyEnabled) return

        val now = SystemClock.elapsedRealtime()
        if (now - engineStartRealtimeMs < STARTUP_GRACE_MS) return
        if (lastListenerConnectedMs > 0L && now - lastListenerConnectedMs < LISTENER_REPLAY_SUPPRESS_MS) return
        if (now < chargePriorityUntilMs) return

        val sbn = extractStatusBarNotification(args) ?: return
        val pkg = sbn.packageName ?: return
        val notifKey = sbn.key
        val notif = sbn.notification
        val flags = notif?.flags ?: 0
        val isOngoing = sbn.isOngoing

        // Suppress historical replay notifications on cold boot / reconnect (EA-07)
        if (NotificationFilterRules.isStaleReplay(sbn.postTime, System.currentTimeMillis())) {
            recordIgnoredKey(notifKey, now)
            return
        }

        // If an earlier hook already classified this exact key as silent/ongoing, reject downstream hooks (EA-01)
        if (isRecentlyIgnoredKey(notifKey, now)) {
            return
        }

        val ranking = extractRanking(args, sbn)
        var importance: Int? = null
        var isAmbientOrSilent = false
        var matchesInterruptionFilter = true
        var isSuspended = false

        if (ranking != null) {
            runCatching {
                importance = ranking.importance
                if (ranking.isAmbient) {
                    isAmbientOrSilent = true
                }
                if (!ranking.matchesInterruptionFilter()) {
                    matchesInterruptionFilter = false
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && ranking.isSuspended) {
                    isSuspended = true
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val ch = ranking.channel
                    if (ch != null && ch.importance <= NotificationFilterRules.IMPORTANCE_LOW) {
                        isAmbientOrSilent = true
                    }
                }
            }
        }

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
                ignoreSilentOrOngoing = cfg.ignoreSilentOrOngoing,
                matchesInterruptionFilter = matchesInterruptionFilter,
                isSuspended = isSuspended
            )
        ) {
            recordIgnoredKey(notifKey, now)
            return
        }

        // Ignore in-place silent updates (FLAG_ONLY_ALERT_ONCE or unchanged postTime) for active keys (EA-06)
        if (!notifKey.isNullOrBlank() && isInPlaceSilentUpdate(notifKey, sbn.postTime, flags)) {
            return
        }

        // Skip rendering invisible 120Hz animations while screen is completely OFF (EA-08)
        if (!isDisplayVisibleForAura(systemUiContext)) {
            return
        }

        if (!burstFilter.shouldAllow(pkg, notifKey, now)) {
            return
        }

        val palette = AppColorResolver.resolveNotificationPalette(pkg, cfg)
        val appLabel = AppColorResolver.resolveAppDisplayName(pkg) ?: pkg
        NovaLog.i(FEATURE, "Notification aura [$source]: pkg=$pkg ($appLabel) style=${cfg.style.key}")

        mainHandler.post {
            overlay.playAura(
                config = cfg,
                styleOverride = cfg.style,
                paletteOverride = palette,
                reason = "notify:$pkg"
            )
        }
    }

    private fun recordIgnoredKey(key: String?, nowMs: Long) {
        if (key.isNullOrBlank()) return
        synchronized(ignoredKeysLock) {
            recentIgnoredKeys.remove(key)
            recentIgnoredKeys[key] = nowMs
            val threshold = nowMs - IGNORED_KEY_TTL_MS
            val it = recentIgnoredKeys.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (e.value < threshold || recentIgnoredKeys.size > MAX_TRACKED_KEYS) {
                    it.remove()
                } else {
                    break
                }
            }
        }
    }

    private fun isRecentlyIgnoredKey(key: String?, nowMs: Long): Boolean {
        if (key.isNullOrBlank()) return false
        synchronized(ignoredKeysLock) {
            val ts = recentIgnoredKeys[key] ?: return false
            if (nowMs - ts < IGNORED_KEY_TTL_MS) return true
            recentIgnoredKeys.remove(key)
            return false
        }
    }

    private fun isInPlaceSilentUpdate(key: String, postTime: Long, flags: Int): Boolean {
        synchronized(seenPostsLock) {
            val prevPostTime = seenPostTimes[key]
            val isUpdate = prevPostTime != null
            seenPostTimes.remove(key)
            seenPostTimes[key] = postTime
            while (seenPostTimes.size > MAX_TRACKED_KEYS) {
                val oldestKey = seenPostTimes.keys.firstOrNull() ?: break
                seenPostTimes.remove(oldestKey)
            }
            if (!isUpdate) return false
            if ((flags and NotificationFilterRules.FLAG_ONLY_ALERT_ONCE) != 0) return true
            if (postTime > 0L && postTime == prevPostTime) return true
            return false
        }
    }

    private fun isDisplayVisibleForAura(context: Context?): Boolean {
        if (context == null) return true
        runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null) {
                return display.state != Display.STATE_OFF
            }
        }
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive != false
        }.getOrDefault(true)
    }

    private fun handleRemotePrefsChanged(prefs: SharedPreferences?, key: String?) {
        val activePrefs = prefs ?: remotePrefs ?: return
        val newConfig = EdgeAuraPrefKeys.readConfig(activePrefs)
        currentConfig = newConfig

        if (!newConfig.enabled) {
            mainHandler.post { overlay.stopAll() }
        }

        val testSeq = activePrefs.getLong(EdgeAuraPrefKeys.CMD_TEST_SEQ, 0L)
        if (testSeq > lastHandledTestSeq && testSeq > 0L) {
            lastHandledTestSeq = testSeq
            val testType = activePrefs.getString(EdgeAuraPrefKeys.CMD_TEST_TYPE, EdgeAuraPrefKeys.TEST_TYPE_NOTIFY)
                ?: EdgeAuraPrefKeys.TEST_TYPE_NOTIFY
            handleRemoteTestCommand(testType, newConfig)
        } else if (key != null && key != EdgeAuraPrefKeys.CMD_TEST_SEQ && key != EdgeAuraPrefKeys.CMD_TEST_TYPE) {
            NovaLog.i(
                FEATURE,
                "Config synced ($key): enabled=${newConfig.enabled}, style=${newConfig.style.key}, " +
                    "theme=${newConfig.theme.key}, r=${newConfig.cornerRadiusDp}dp, w=${newConfig.strokeWidthDp}dp"
            )
        }
    }

    private fun handleRemoteTestCommand(testType: String, cfg: EdgeAuraConfig) {
        NovaLog.i(FEATURE, "Remote test command received: type=$testType")
        when (testType) {
            EdgeAuraPrefKeys.TEST_TYPE_CHARGE -> {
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
            EdgeAuraPrefKeys.TEST_TYPE_WECHAT -> {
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
            EdgeAuraPrefKeys.TEST_TYPE_BILI -> {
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
                context.registerReceiver(powerConnectedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(powerConnectedReceiver, filter)
            }
            NovaLog.i(FEATURE, "Registered ACTION_POWER_CONNECTED charging aura receiver")
        }.onFailure { err ->
            powerReceiverRegistered.set(false)
            NovaLog.w(FEATURE, "Failed to register charging receiver: ${err.message}")
        }
    }

    private fun extractStatusBarNotification(args: List<Any?>): StatusBarNotification? {
        for (arg in args) {
            if (arg == null) continue
            if (arg is StatusBarNotification) return arg

            val fromMethod = runCatching {
                NovaReflectionUtil.findMethodExact(arg.javaClass, "getSbn")?.invoke(arg) as? StatusBarNotification
            }.getOrNull()
            if (fromMethod != null) return fromMethod

            val fromField = NovaReflectionUtil.getFieldValue(arg, "mSbn") as? StatusBarNotification
                ?: NovaReflectionUtil.getFieldValue(arg, "sbn") as? StatusBarNotification
            if (fromField != null) return fromField
        }
        return null
    }

    /**
     * Extracts [NotificationListenerService.Ranking] from either a NotificationEntry argument
     * (getRanking() / mRanking) or a RankingMap argument (EA-01).
     */
    private fun extractRanking(
        args: List<Any?>,
        sbn: StatusBarNotification
    ): NotificationListenerService.Ranking? {
        // 1. Direct Ranking or NotificationEntry.getRanking() / mRanking (cached reflection)
        for (arg in args) {
            if (arg == null) continue
            if (arg is NotificationListenerService.Ranking) return arg
            if (arg is StatusBarNotification || arg is NotificationListenerService.RankingMap) continue

            val fromMethod = runCatching {
                NovaReflectionUtil.findMethodExact(arg.javaClass, "getRanking")
                    ?.invoke(arg) as? NotificationListenerService.Ranking
            }.getOrNull()
            if (fromMethod != null) return fromMethod

            val fromField = NovaReflectionUtil.getFieldValue(arg, "mRanking") as? NotificationListenerService.Ranking
                ?: NovaReflectionUtil.getFieldValue(arg, "ranking") as? NotificationListenerService.Ranking
            if (fromField != null) return fromField
        }

        // 2. Fallback to RankingMap parameter
        val rankingMap = args.firstOrNull { it is NotificationListenerService.RankingMap }
            as? NotificationListenerService.RankingMap
        val key = sbn.key
        if (rankingMap != null && !key.isNullOrBlank()) {
            return runCatching {
                val out = NotificationListenerService.Ranking()
                if (rankingMap.getRanking(key, out)) out else null
            }.getOrNull()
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
}
