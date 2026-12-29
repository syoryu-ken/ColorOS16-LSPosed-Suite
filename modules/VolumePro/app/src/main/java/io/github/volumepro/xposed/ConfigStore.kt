package io.github.volumepro.xposed

import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.volumepro.model.PrefKeys
import io.github.volumepro.model.VolumeConfig
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Holds a live [VolumeConfig] backed by LSPosed API 102 RemotePreferences ("volumepro_config").
 *
 * IMPORTANT: Maintains a strong reference to [prefListener] because RemotePreferences stores
 * change listeners in a WeakHashMap.
 */
internal class ConfigStore(
    private val xposed: XposedInterface,
    private val scopeLabel: String
) {
    companion object {
        private const val TAG = "VolumePro"
    }

    @Volatile
    var config: VolumeConfig = VolumeConfig()
        private set

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val attached = AtomicBoolean(false)
    private val observers = CopyOnWriteArrayList<(VolumeConfig, VolumeConfig, String?) -> Unit>()

    // Strong reference MUST remain pinned on this ConfigStore instance.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        reloadFrom(prefs, key)
    }

    fun attach() {
        if (!attached.compareAndSet(false, true)) return
        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            reloadFrom(prefs, null)
            logInfo(
                "[$scopeLabel] RemotePreferences attached: enabled=${config.masterEnabled}, " +
                    "steps=${config.mediaSteps}, forceMedia=${config.forceMediaDefault}, " +
                    "noSafeVol=${config.disableSafeVolume}, timeout=${config.dialogTimeoutMs}ms, " +
                    "appRules=${config.appRules.size}"
            )
        } catch (t: Throwable) {
            attached.set(false)
            logWarn("[$scopeLabel] RemotePreferences attach failed (will retry): ${t.message}")
        }
    }

    fun ensureAttached() {
        if (!attached.get()) {
            attach()
        }
    }

    fun addObserver(observer: (oldConfig: VolumeConfig, newConfig: VolumeConfig, changedKey: String?) -> Unit) {
        observers.add(observer)
    }

    private fun reloadFrom(prefs: SharedPreferences, changedKey: String?) {
        val old = config
        val updated = VolumeConfig.fromPreferences(prefs)
        config = updated
        if (changedKey != null) {
            logInfo(
                "[$scopeLabel] Config updated (key=$changedKey): enabled=${updated.masterEnabled}, " +
                    "steps=${updated.mediaSteps}, forceMedia=${updated.forceMediaDefault}, " +
                    "noSafeVol=${updated.disableSafeVolume}, timeout=${updated.dialogTimeoutMs}ms, " +
                    "appRules=${updated.appRules.size}"
            )
        }
        for (obs in observers) {
            try {
                obs(old, updated, changedKey)
            } catch (t: Throwable) {
                logWarn("[$scopeLabel] Config observer error: ${t.message}")
            }
        }
    }

    private fun logInfo(msg: String) {
        xposed.log(Log.INFO, TAG, msg)
        Log.i(TAG, msg)
    }

    private fun logWarn(msg: String) {
        xposed.log(Log.WARN, TAG, msg)
        Log.w(TAG, msg)
    }
}
