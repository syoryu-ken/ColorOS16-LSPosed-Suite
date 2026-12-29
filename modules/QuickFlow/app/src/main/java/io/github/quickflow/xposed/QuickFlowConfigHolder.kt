package io.github.quickflow.xposed

import android.content.SharedPreferences
import android.os.Handler
import io.github.libxposed.api.XposedInterface
import io.github.quickflow.model.PrefKeys
import io.github.quickflow.model.QuickFlowSettings
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Maintains an always-ready in-memory snapshot of [QuickFlowSettings] backed by
 * LSPosed API 102 RemotePreferences so hot hooks never block on Binder IPC.
 */
internal class QuickFlowConfigHolder(
    private val xposed: XposedInterface,
    private val worker: Handler,
    private val logger: QuickFlowLogger
) {
    @Volatile
    var settings: QuickFlowSettings = QuickFlowSettings()
        private set

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val attached = AtomicBoolean(false)
    private var retryCount = 0

    // Strong reference is mandatory because RemotePreferences stores listeners in a WeakHashMap.
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        worker.post {
            runCatching {
                settings = QuickFlowSettings.fromPrefs(prefs)
                logger.info("Config reloaded (key=${key ?: "*"})")
            }.onFailure {
                logger.warn("Config reload failed", it)
            }
        }
    }

    fun initAsync() {
        worker.post { ensureAttached() }
    }

    fun ensureAttached() {
        if (!attached.compareAndSet(false, true)) return
        runCatching {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            settings = QuickFlowSettings.fromPrefs(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            retryCount = 0
            logger.info(
                "RemotePreferences attached: master=${settings.masterEnabled}, " +
                    "volSkip=${settings.volMusicSkipEnabled}, volTorch=${settings.volTorchEnabled}, " +
                    "sbTap=${settings.sbDoubleTapSleepEnabled}, sbSlide=${settings.sbSlideBrightnessEnabled}, " +
                    "flagSecure=${settings.flagSecureBypassEnabled}(${settings.flagSecureMode.key}), " +
                    "multiWin=${settings.multiWindowUnlockEnabled}, clipSilent=${settings.clipboardSilentEnabled}"
            )
        }.onFailure {
            attached.set(false)
            retryCount++
            val delayMs = when {
                retryCount <= 2 -> 2500L
                retryCount <= 5 -> 5000L
                retryCount <= 10 -> 15000L
                else -> 30000L
            }
            if (retryCount <= 3 || retryCount % 10 == 0) {
                logger.warn("RemotePreferences not ready yet (attempt=$retryCount, next=${delayMs}ms)", it)
            }
            worker.postDelayed({ ensureAttached() }, delayMs)
        }
    }
}
