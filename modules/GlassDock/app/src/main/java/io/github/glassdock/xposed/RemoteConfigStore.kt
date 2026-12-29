package io.github.glassdock.xposed

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.glassdock.model.GlassConfig
import io.github.glassdock.model.GlassConfigPrefs
import io.github.glassdock.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Manages live RemotePreferences("glassdock_config") inside hooked target processes.
 *
 * Keeps a STRONG field reference to OnSharedPreferenceChangeListener (mandatory in LSPosed API 102
 * because RemotePreferences holds listeners in a WeakHashMap).
 */
internal class RemoteConfigStore(
    private val xposed: XposedInterface,
    private val processLabel: String
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbacks = CopyOnWriteArrayList<(GlassConfig) -> Unit>()

    @Volatile
    var current: GlassConfig = GlassConfig.DEFAULT
        private set

    // Strong references prevent GC of RemotePreferences and its change listener.
    private var remotePrefs: SharedPreferences? = null
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        runCatching {
            val updated = GlassConfigPrefs.readFrom(prefs)
            current = updated
            GlassLog.i("[$processLabel] RemotePref live update (key=$key, preset=${updated.preset.key}, dock=${updated.dockEnabled}, radius=${updated.dockCornerRadiusDp}dp)")
            mainHandler.post {
                for (cb in callbacks) {
                    runCatching { cb(updated) }
                }
            }
        }
    }

    fun attach() {
        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            current = GlassConfigPrefs.readFrom(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            GlassLog.i(
                "[$processLabel] Attached RemotePreferences('${PrefKeys.PREF_GROUP}'): " +
                    "master=${current.masterEnabled}, dock=${current.dockEnabled}, preset=${current.preset.key}, " +
                    "radius=${current.dockCornerRadiusDp}dp, lightAlpha=${current.dockLightAlphaPercent}%, " +
                    "darkAlpha=${current.dockDarkAlphaPercent}%, hideLabels=${current.hideDesktopIconLabels}, " +
                    "hideDots=${current.hidePageIndicator}, iconScale=${current.desktopIconScalePercent}%, " +
                    "sysUi=${current.systemUiEnabled}, notifAlpha=${current.notificationCardAlphaPercent}%, " +
                    "scrimDim=${current.shadeScrimDimPercent}%"
            )
        } catch (t: Throwable) {
            GlassLog.e("[$processLabel] Failed to attach RemotePreferences", t)
        }
    }

    fun addOnChangeListener(callback: (GlassConfig) -> Unit) {
        callbacks.add(callback)
    }
}
