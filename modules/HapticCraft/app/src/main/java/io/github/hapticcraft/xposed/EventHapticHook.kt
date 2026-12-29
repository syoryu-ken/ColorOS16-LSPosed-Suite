package io.github.hapticcraft.xposed

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.os.VibrationAttributes
import android.provider.MediaStore
import android.service.notification.StatusBarNotification
import android.util.Log
import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticConfigPrefs
import io.github.hapticcraft.model.HapticEvent
import io.github.hapticcraft.model.MotorPlayer
import io.github.hapticcraft.model.PrefKeys
import io.github.hapticcraft.model.TactileCurveMath
import io.github.hapticcraft.model.WaveformCatalog
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * SystemUI (`com.android.systemui`) event haptic signature engine.
 *
 * Plays custom X-axis linear motor waveforms on:
 * - Charging / 100W SuperVOOC plug-in (`ACTION_POWER_CONNECTED` + battery state edge)
 * - Battery Full 100% (rising edge, latched once per charge cycle)
 * - Fingerprint / Face Unlock (`ACTION_USER_PRESENT` + `KeyguardUpdateMonitor` biometric hook)
 * - Screenshot Complete (AOSP `ScreenshotController` / `ScreenshotSoundControllerImpl`,
 *   ColorOS `com.oplus.screenshot` broadcasts & notification hook, plus optional MediaStore observer)
 */
internal class EventHapticHook(
    private val xposed: XposedInterface,
    private val configStore: RemoteConfigStore
) {
    companion object {
        private const val TAG = "EventHapticHook"
        private const val CLASS_SYSUI_APP = "com.android.systemui.SystemUIApplication"
        private const val CLASS_KEYGUARD_UM = "com.android.keyguard.KeyguardUpdateMonitor"
        private const val CLASS_SCREENSHOT_CTRL = "com.android.systemui.screenshot.ScreenshotController"
        private const val CLASS_SCREENSHOT_SOUND = "com.android.systemui.screenshot.ScreenshotSoundControllerImpl"
        private const val CLASS_NOTIF_COLLECTION = "com.android.systemui.statusbar.notification.collection.NotifCollection"
        private const val CLASS_NOTIF_LISTENER = "com.android.systemui.statusbar.NotificationListener"

        private const val DEBOUNCE_CHARGING_MS = 1_800L
        private const val DEBOUNCE_BATTERY_FULL_MS = 10_000L
        private const val DEBOUNCE_UNLOCK_MS = 1_000L
        private const val DEBOUNCE_SCREENSHOT_MS = 1_600L

        private val SCREENSHOT_BROADCAST_ACTIONS = listOf(
            "oplus.intent.action.SCREENSHOT_FINISHED",
            "com.oplus.screenshot.SCREENSHOT_FINISHED",
            "com.coloros.screenshot.SCREENSHOT_FINISHED",
            "android.intent.action.SCREENSHOT_SAVED"
        )

        private val SCREENSHOT_PACKAGES = setOf(
            "com.oplus.screenshot",
            "com.coloros.screenshot",
            "com.oneplus.screenshot",
            "com.android.systemui"
        )
    }

    private val workerThread = HandlerThread("HapticCraftSysUI").apply {
        setUncaughtExceptionHandler { _, throwable ->
            runCatching { xposed.log(Log.WARN, TAG, "Uncaught error on SysUI worker", throwable) }
        }
        start()
    }
    private val worker = Handler(workerThread.looper)

    @Volatile
    private var sysUiContext: Context? = null

    private val receiverRegistered = AtomicBoolean(false)
    private val hooksInstalled = AtomicInteger(0)
    private val lastEventUptime = ConcurrentHashMap<HapticEvent, Long>()

    // Battery state machine to trigger strictly on rising edges without repeating at 100%
    private var lastPlugged: Int = -1
    private var seenBelowFullSincePlug: Boolean = false
    private var fullNotifiedForCycle: Boolean = false

    fun install(classLoader: ClassLoader) {
        configStore.ensureAttached()
        hookSystemUiContextBootstrap(classLoader)
        hookBiometricUnlock(classLoader)
        hookScreenshotControllers(classLoader)
        hookScreenshotNotifications(classLoader)
        xposed.log(
            Log.INFO,
            TAG,
            "EventHapticHook ready: installed=${hooksInstalled.get()} hooks in com.android.systemui"
        )
    }

    private fun hookSystemUiContextBootstrap(cl: ClassLoader) {
        // 1) Hook SystemUIApplication.onCreate / startServicesIfNeeded when available
        val sysUiAppCls = ReflectionUtil.loadClassOrNull(cl, CLASS_SYSUI_APP)
        if (sysUiAppCls != null) {
            for (name in listOf("onCreate", "startServicesIfNeeded")) {
                for (method in ReflectionUtil.findMethodsByName(sysUiAppCls, name)) {
                    safeHook(method, "SystemUIApplication.$name") { chain ->
                        val res = chain.proceed()
                        val app = chain.thisObject as? Context
                        if (app != null) {
                            attachSystemUiContext(app.applicationContext ?: app)
                        }
                        res
                    }
                }
            }
        }

        // 2) Fallback: Application.onCreate for com.android.systemui
        val onCreateMethod = ReflectionUtil.findMethodExact(Application::class.java, "onCreate")
        if (onCreateMethod != null) {
            safeHook(onCreateMethod, "Application.onCreate") { chain ->
                val res = chain.proceed()
                val app = chain.thisObject as? Application
                if (app != null && app.packageName == PrefKeys.SCOPE_SYSTEMUI) {
                    attachSystemUiContext(app.applicationContext ?: app)
                }
                res
            }
        }
    }

    private fun attachSystemUiContext(context: Context) {
        sysUiContext = context
        if (!receiverRegistered.compareAndSet(false, true)) return

        worker.post {
            configStore.ensureAttached()
            registerSystemBroadcasts(context)
            registerScreenshotMediaObserver(context)
        }
    }

    private fun registerSystemBroadcasts(context: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_USER_PRESENT)
            for (action in SCREENSHOT_BROADCAST_ACTIONS) {
                addAction(action)
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                when (intent.action) {
                    Intent.ACTION_POWER_CONNECTED -> {
                        fullNotifiedForCycle = false
                        seenBelowFullSincePlug = true
                        triggerEvent(HapticEvent.CHARGING_CONNECTED, "ACTION_POWER_CONNECTED")
                    }
                    Intent.ACTION_POWER_DISCONNECTED -> {
                        lastPlugged = 0
                        fullNotifiedForCycle = false
                        seenBelowFullSincePlug = false
                    }
                    Intent.ACTION_BATTERY_CHANGED -> handleBatteryChanged(intent)
                    Intent.ACTION_USER_PRESENT -> {
                        triggerEvent(HapticEvent.UNLOCK_SUCCESS, "ACTION_USER_PRESENT")
                    }
                    in SCREENSHOT_BROADCAST_ACTIONS -> {
                        triggerEvent(HapticEvent.SCREENSHOT_COMPLETE, "Broadcast:${intent.action}")
                    }
                }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, null, worker, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                context.registerReceiver(receiver, filter, null, worker)
            }
            xposed.log(Log.INFO, TAG, "SystemUI BroadcastReceiver registered cleanly")
        } catch (t: Throwable) {
            xposed.log(Log.WARN, TAG, "Failed to register SystemUI receiver: ${t.message}")
        }
    }

    private fun handleBatteryChanged(intent: Intent) {
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else -1

        val wasUnplugged = lastPlugged == 0
        lastPlugged = plugged

        if (plugged == 0) {
            fullNotifiedForCycle = false
            seenBelowFullSincePlug = false
            return
        }

        if (wasUnplugged) {
            fullNotifiedForCycle = false
            seenBelowFullSincePlug = pct in 0..99
            triggerEvent(HapticEvent.CHARGING_CONNECTED, "BATTERY_CHANGED:plugged=$plugged")
        }

        if (pct in 0..98) {
            seenBelowFullSincePlug = true
            fullNotifiedForCycle = false
        }

        val isFull = status == BatteryManager.BATTERY_STATUS_FULL || pct >= 100
        if (isFull && seenBelowFullSincePlug && !fullNotifiedForCycle) {
            fullNotifiedForCycle = true
            triggerEvent(HapticEvent.BATTERY_FULL, "BATTERY_FULL:pct=$pct,status=$status")
        }
    }

    private fun registerScreenshotMediaObserver(context: Context) {
        runCatching {
            val observer = object : ContentObserver(worker) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    if (uri == null) return
                    checkScreenshotMediaUri(context, uri)
                }
            }
            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
            xposed.log(Log.INFO, TAG, "MediaStore screenshot fallback observer registered")
        }.onFailure {
            xposed.log(Log.DEBUG, TAG, "MediaStore observer skipped: ${it.message}")
        }
    }

    private fun checkScreenshotMediaUri(context: Context, uri: Uri) {
        runCatching {
            val projection = arrayOf(
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_ADDED
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return
                val name = cursor.getString(0)?.lowercase() ?: ""
                val path = cursor.getString(1)?.lowercase() ?: ""
                val dateAddedSec = cursor.getLong(2)
                val nowSec = System.currentTimeMillis() / 1000L
                val isRecent = kotlin.math.abs(nowSec - dateAddedSec) <= 5L
                if (isRecent && (name.contains("screenshot") || path.contains("screenshot"))) {
                    triggerEvent(HapticEvent.SCREENSHOT_COMPLETE, "MediaStore:$name")
                }
            }
        }
    }

    private fun hookBiometricUnlock(cl: ClassLoader) {
        val kumClass = ReflectionUtil.loadClassOrNull(cl, CLASS_KEYGUARD_UM) ?: return
        for (name in listOf("onBiometricAuthenticated", "handleBiometricAuthenticated")) {
            for (method in ReflectionUtil.findMethodsByName(kumClass, name)) {
                safeHook(method, "KeyguardUM.$name") { chain ->
                    val res = chain.proceed()
                    worker.post {
                        triggerEvent(HapticEvent.UNLOCK_SUCCESS, "Biometric:$name")
                    }
                    res
                }
            }
        }
    }

    private fun hookScreenshotControllers(cl: ClassLoader) {
        val ctrlClass = ReflectionUtil.loadClassOrNull(cl, CLASS_SCREENSHOT_CTRL)
        if (ctrlClass != null) {
            for (name in listOf("saveScreenshotInWorkerThread", "showUiOnActionsReady", "playCameraSound")) {
                for (method in ReflectionUtil.findMethodsByName(ctrlClass, name)) {
                    safeHook(method, "ScreenshotController.$name") { chain ->
                        val res = chain.proceed()
                        worker.post {
                            triggerEvent(HapticEvent.SCREENSHOT_COMPLETE, "ScreenshotController.$name")
                        }
                        res
                    }
                }
            }
        }

        val soundClass = ReflectionUtil.loadClassOrNull(cl, CLASS_SCREENSHOT_SOUND)
        if (soundClass != null) {
            for (method in ReflectionUtil.findMethodsByName(soundClass, "playScreenshotSound")) {
                safeHook(method, "ScreenshotSound.play") { chain ->
                    val res = chain.proceed()
                    worker.post {
                        triggerEvent(HapticEvent.SCREENSHOT_COMPLETE, "ScreenshotSound.play")
                    }
                    res
                }
            }
        }
    }

    private fun hookScreenshotNotifications(cl: ClassLoader) {
        for (clsName in listOf(CLASS_NOTIF_COLLECTION, CLASS_NOTIF_LISTENER)) {
            val cls = ReflectionUtil.loadClassOrNull(cl, clsName) ?: continue
            for (method in ReflectionUtil.findMethodsByName(cls, "onNotificationPosted")) {
                val hasSbn = method.parameterTypes.any { StatusBarNotification::class.java.isAssignableFrom(it) }
                if (!hasSbn) continue
                safeHook(method, "${cls.simpleName}.onNotificationPosted") { chain ->
                    val res = chain.proceed()
                    val sbn = chain.args.firstOrNull { it is StatusBarNotification } as? StatusBarNotification
                    if (sbn != null && isScreenshotNotification(sbn)) {
                        worker.post {
                            triggerEvent(HapticEvent.SCREENSHOT_COMPLETE, "Notif:${sbn.packageName}")
                        }
                    }
                    res
                }
            }
        }
    }

    private fun isScreenshotNotification(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName ?: return false
        if (pkg !in SCREENSHOT_PACKAGES) return false
        val ageMs = kotlin.math.abs(System.currentTimeMillis() - sbn.postTime)
        if (ageMs > 5_000L) return false
        if (pkg != PrefKeys.SCOPE_SYSTEMUI) return true
        val tag = sbn.tag?.lowercase() ?: ""
        val channel = sbn.notification?.channelId?.lowercase() ?: ""
        return tag.contains("screenshot") || channel.contains("screenshot")
    }

    private fun triggerEvent(event: HapticEvent, reason: String) {
        val ctx = sysUiContext ?: return
        val cfg = configStore.current()
        if (!isEventEnabled(event, cfg)) return

        val nowUptime = SystemClock.uptimeMillis()
        val cooldown = when (event) {
            HapticEvent.CHARGING_CONNECTED -> DEBOUNCE_CHARGING_MS
            HapticEvent.BATTERY_FULL -> DEBOUNCE_BATTERY_FULL_MS
            HapticEvent.UNLOCK_SUCCESS -> DEBOUNCE_UNLOCK_MS
            HapticEvent.SCREENSHOT_COMPLETE -> DEBOUNCE_SCREENSHOT_MS
        }
        val prevUptime = lastEventUptime[event] ?: 0L
        if (nowUptime - prevUptime < cooldown) return
        lastEventUptime[event] = nowUptime

        val preset = WaveformCatalog.forEvent(event)
        val nowMinute = HapticConfigPrefs.currentMinuteOfDay()
        val scaled = TactileCurveMath.scaleWaveform(
            timings = preset.timings,
            amplitudes = preset.amplitudes,
            config = cfg,
            nowMinuteOfDay = nowMinute
        )
        // Prefix a 2ms (1ms + 1ms silent) marker so system_server VibratorServiceHook skips re-scaling
        val markedWaveform = scaled.copy(
            timings = longArrayOf(1L, 1L) + scaled.timings,
            amplitudes = intArrayOf(0, 0) + scaled.amplitudes
        )
        val usage = if (event == HapticEvent.UNLOCK_SUCCESS) {
            VibrationAttributes.USAGE_TOUCH
        } else {
            VibrationAttributes.USAGE_HARDWARE_FEEDBACK
        }
        val played = MotorPlayer.playWaveform(ctx, markedWaveform, usage)
        xposed.log(
            Log.INFO,
            TAG,
            "Event haptic [${event.key}] via $reason -> played=$played " +
                "(peak=${scaled.peakAmplitude}, dur=${scaled.totalDurationMs}ms, quiet=${scaled.quietHoursApplied})"
        )
    }

    private fun isEventEnabled(event: HapticEvent, cfg: HapticConfig): Boolean {
        if (!cfg.masterEnabled) return false
        return when (event) {
            HapticEvent.CHARGING_CONNECTED -> cfg.eventChargingEnabled
            HapticEvent.BATTERY_FULL -> cfg.eventBatteryFullEnabled
            HapticEvent.UNLOCK_SUCCESS -> cfg.eventUnlockEnabled
            HapticEvent.SCREENSHOT_COMPLETE -> cfg.eventScreenshotEnabled
        }
    }

    private fun safeHook(
        method: Method,
        label: String,
        hooker: XposedInterface.Hooker
    ) {
        try {
            xposed.hook(method)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            hooksInstalled.incrementAndGet()
        } catch (t: Throwable) {
            xposed.log(Log.WARN, TAG, "Hook skipped for $label: ${t.message}")
        }
    }
}
