package io.github.quickflow.tiles

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import io.github.quickflow.model.CaffeineMode
import io.github.quickflow.model.CaffeineStateMachine
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Central state & WakeLock controller for Pillar 6: Caffeine Quick Settings Tile.
 *
 * Cycles: OFF -> 5m -> 15m -> 30m -> INFINITE -> OFF.
 * Automatically releases WakeLock and resets to OFF when:
 *  - Countdown timer expires
 *  - User locks the phone (`ACTION_SCREEN_OFF`)
 *  - User taps "Stop" in the ongoing notification or cycles back to OFF
 */
object CaffeineController {

    interface Listener {
        fun onCaffeineStateChanged(mode: CaffeineMode, remainingText: String)
    }

    private const val WAKELOCK_TAG = "QuickFlow:CaffeineWakeLock"
    private const val TICK_INTERVAL_MS = 1000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    var currentMode: CaffeineMode = CaffeineMode.OFF
        private set

    @Volatile
    private var activatedAtElapsedMs: Long = 0L

    private var wakeLock: PowerManager.WakeLock? = null
    private var screenOffReceiver: BroadcastReceiver? = null
    private var appContext: Context? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            val mode = currentMode
            if (!mode.isActive) return
            val now = SystemClock.elapsedRealtime()
            if (CaffeineStateMachine.isExpired(mode, activatedAtElapsedMs, now)) {
                appContext?.let { turnOff(it) }
                return
            }
            notifyStateChanged()
            appContext?.let {
                CaffeineKeepAliveService.updateNotificationIfRunning(it, mode, currentRemainingText())
            }
            if (mode != CaffeineMode.INFINITE) {
                mainHandler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
        listener.onCaffeineStateChanged(currentMode, currentRemainingText())
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun currentRemainingText(): String {
        val mode = currentMode
        val rem = CaffeineStateMachine.remainingMillis(mode, activatedAtElapsedMs, SystemClock.elapsedRealtime())
        return CaffeineStateMachine.formatRemaining(mode, rem)
    }

    @Synchronized
    fun cycle(context: Context): CaffeineMode {
        val ctx = context.applicationContext
        appContext = ctx
        val nextMode = CaffeineStateMachine.next(currentMode)
        if (!nextMode.isActive) {
            turnOff(ctx)
        } else {
            activate(ctx, nextMode)
        }
        return currentMode
    }

    @Synchronized
    fun turnOff(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        mainHandler.removeCallbacks(tickRunnable)
        currentMode = CaffeineMode.OFF
        activatedAtElapsedMs = 0L
        releaseWakeLock()
        unregisterScreenOffReceiver(ctx)
        CaffeineKeepAliveService.stop(ctx)
        notifyStateChanged()
        requestTileRefresh(ctx)
    }

    private fun activate(ctx: Context, mode: CaffeineMode) {
        mainHandler.removeCallbacks(tickRunnable)
        currentMode = mode
        activatedAtElapsedMs = SystemClock.elapsedRealtime()

        acquireWakeLock(ctx, mode)
        registerScreenOffReceiver(ctx)
        CaffeineKeepAliveService.start(ctx, mode, currentRemainingText())

        notifyStateChanged()
        requestTileRefresh(ctx)

        if (mode != CaffeineMode.INFINITE) {
            mainHandler.postDelayed(tickRunnable, TICK_INTERVAL_MS)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWakeLock(ctx: Context, mode: CaffeineMode) {
        releaseWakeLock()
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return
        runCatching {
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                WAKELOCK_TAG
            )
            wl.setReferenceCounted(false)
            val dur = mode.durationMillis
            if (dur > 0L) {
                wl.acquire(dur + 5_000L)
            } else {
                // Safety ceiling of 6 hours for infinite mode; also cleared on ACTION_SCREEN_OFF
                wl.acquire(6L * 60L * 60L * 1000L)
            }
            wakeLock = wl
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
    }

    private fun registerScreenOffReceiver(ctx: Context) {
        if (screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    turnOff(ctx)
                }
            }
        }
        screenOffReceiver = receiver
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ctx.registerReceiver(receiver, filter)
            }
        }.onFailure {
            screenOffReceiver = null
        }
    }

    private fun unregisterScreenOffReceiver(ctx: Context) {
        screenOffReceiver?.let {
            runCatching { ctx.unregisterReceiver(it) }
        }
        screenOffReceiver = null
    }

    private fun notifyStateChanged() {
        val mode = currentMode
        val remText = currentRemainingText()
        mainHandler.post {
            listeners.forEach { it.onCaffeineStateChanged(mode, remText) }
        }
    }

    private fun requestTileRefresh(ctx: Context) {
        runCatching {
            TileService.requestListeningState(
                ctx,
                ComponentName(ctx, CaffeineTileService::class.java)
            )
        }
    }
}
