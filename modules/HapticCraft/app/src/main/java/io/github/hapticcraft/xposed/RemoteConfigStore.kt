package io.github.hapticcraft.xposed

import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticConfigPrefs
import io.github.hapticcraft.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe, zero-IPC hot-path cache over LSPosed API 102 RemotePreferences("hapticcraft_config").
 *
 * Holds a STRONG reference to [prefListener] because LSPosed's RemotePreferences stores
 * OnSharedPreferenceChangeListener instances inside a WeakHashMap.
 */
internal class RemoteConfigStore(
    private val xposed: XposedInterface,
    private val processTag: String
) {
    companion object {
        private const val TAG = "HapticCraft"
        private const val RETRY_BIND_INTERVAL_MS = 5_000L
    }

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var cachedConfig: HapticConfig = HapticConfig.DEFAULT

    private val attached = AtomicBoolean(false)
    private val lastBindAttemptUptime = AtomicLong(0L)

    // Mandatory strong reference so RemotePreferences' WeakHashMap never drops our listener.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        reloadFrom(prefs, "prefChanged:$key")
    }

    fun ensureAttached() {
        if (attached.get() && remotePrefs != null) return
        val now = SystemClock.uptimeMillis()
        val prev = lastBindAttemptUptime.get()
        if (prev != 0L && now - prev < RETRY_BIND_INTERVAL_MS) return
        if (!lastBindAttemptUptime.compareAndSet(prev, now)) return

        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            if (attached.compareAndSet(false, true)) {
                prefs.registerOnSharedPreferenceChangeListener(prefListener)
            }
            reloadFrom(prefs, "attach")
        } catch (t: Throwable) {
            xposed.log(
                Log.WARN,
                TAG,
                "[$processTag] RemotePreferences(${PrefKeys.PREF_GROUP}) not ready yet: ${t.message}"
            )
        }
    }

    fun current(): HapticConfig {
        if (!attached.get()) {
            ensureAttached()
        }
        return cachedConfig
    }

    private fun reloadFrom(prefs: SharedPreferences?, reason: String) {
        val next = HapticConfigPrefs.read(prefs)
        cachedConfig = next
        xposed.log(
            Log.INFO,
            TAG,
            "[$processTag] Config synced ($reason): enabled=${next.masterEnabled}, " +
                "profile=${next.profile.id}, amp=${next.amplitudeScalePct}%, " +
                "dur=${next.durationScalePct}%, quiet=${next.quietHoursEnabled}"
        )
    }
}
