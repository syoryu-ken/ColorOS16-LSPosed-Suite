package io.github.colorosnova.xposed

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.model.glassdock.GlassConfig
import io.github.colorosnova.model.glassdock.GlassConfigPrefs
import io.github.colorosnova.model.glassdock.GlassDockPrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.CopyOnWriteArrayList

internal class GlassDockRemoteStore(
    private val xposed: XposedInterface,
    private val processLabel: String
) {
    companion object {
        private const val FEATURE = "GlassDock"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbacks = CopyOnWriteArrayList<(GlassConfig) -> Unit>()

    @Volatile
    var current: GlassConfig = GlassConfig.DEFAULT
        private set

    // Strong references prevent GC of RemotePreferences and its change listener.
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var lastChangedKey: String? = null

    private val dispatchRunnable = Runnable {
        runCatching {
            val prefs = remotePrefs ?: return@Runnable
            val updated = GlassConfigPrefs.readFrom(prefs)
            if (updated == current) return@Runnable
            current = updated
            NovaLog.i(
                FEATURE,
                "($processLabel) RemotePref live update (key=$lastChangedKey, preset=${updated.preset.key}, dock=${updated.dockEnabled}, radius=${updated.dockCornerRadiusDp}dp)"
            )
            for (cb in callbacks) {
                runCatching { cb(updated) }
            }
        }
    }

    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        lastChangedKey = key
        mainHandler.removeCallbacks(dispatchRunnable)
        mainHandler.post(dispatchRunnable)
    }

    fun attach() {
        try {
            val prefs = xposed.getRemotePreferences(GlassDockPrefKeys.PREF_GROUP)
            remotePrefs = prefs
            current = GlassConfigPrefs.readFrom(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            NovaLog.i(
                FEATURE,
                "($processLabel) Attached RemotePreferences('${GlassDockPrefKeys.PREF_GROUP}'): " +
                    "master=${current.masterEnabled}, dock=${current.dockEnabled}, preset=${current.preset.key}, " +
                    "radius=${current.dockCornerRadiusDp}dp, notifAlpha=${current.notificationCardAlphaPercent}%, " +
                    "scrimDim=${current.shadeScrimDimPercent}%"
            )
        } catch (t: Throwable) {
            NovaLog.e(FEATURE, "($processLabel) Failed to attach RemotePreferences", t)
        }
    }

    fun addOnChangeListener(callback: (GlassConfig) -> Unit) {
        callbacks.add(callback)
    }
}
