package io.github.appvault.xposed

import android.content.SharedPreferences
import android.util.Log
import io.github.appvault.model.AppVaultConfig
import io.github.appvault.model.ConfigPreferencesCodec
import io.github.appvault.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages live read-only configuration inside hooked processes (`system_server` and `com.android.systemui`)
 * using LSPosed API 102 `RemotePreferences("appvault_config")`.
 *
 * Maintains a **strong reference** to [prefChangeListener] because LSPosed's RemotePreferences
 * stores registered listeners in a WeakHashMap.
 */
internal class RemoteConfigStore(
    private val xposed: XposedInterface,
    private val processTag: String
) {
    companion object {
        private const val TAG = "AppVault"
    }

    @Volatile
    var config: AppVaultConfig = AppVaultConfig()
        private set

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val installedHooks = CopyOnWriteArrayList<String>()

    val recentsHits = AtomicLong(0L)
    val keepAwakeHits = AtomicLong(0L)
    val refreshRateHits = AtomicLong(0L)

    // Mandatory strong reference so RemotePreferences' WeakHashMap does not GC our listener.
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        reloadFromPrefs(prefs, reason = "changed:$key")
    }

    fun init() {
        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            reloadFromPrefs(prefs, reason = "initial")
        } catch (t: Throwable) {
            logWarn("RemotePreferences(${PrefKeys.PREF_GROUP}) init failed in $processTag: ${t.message}")
        }
    }

    fun reloadFromPrefs(prefs: SharedPreferences? = remotePrefs, reason: String = "manual") {
        if (prefs == null) return
        try {
            val parsed = ConfigPreferencesCodec.read(prefs)
            config = parsed
            logInfo(
                "[$processTag] Config synced ($reason): enabled=${parsed.globalEnabled}, " +
                    "privacy=${parsed.recentsProtectedCount}(${parsed.recentsPrivacyMode.key}), " +
                    "keepAwake=${parsed.keepAwakeCount}, " +
                    "120Hz=${parsed.highRefreshCount}(all=${parsed.global120HzAllApps}, target=${parsed.defaultTargetHz}Hz)"
            )
        } catch (t: Throwable) {
            logWarn("[$processTag] Failed to parse RemotePreferences ($reason): ${t.message}")
        }
    }

    fun recordHookInstalled(label: String) {
        if (!installedHooks.contains(label)) {
            installedHooks.add(label)
        }
    }

    fun installedHookCount(): Int = installedHooks.size

    fun installedHookSummary(): String = installedHooks.joinToString(", ")

    fun logInfo(msg: String) {
        runCatching { xposed.log(Log.INFO, TAG, msg) }
        runCatching { Log.i(TAG, msg) }
    }

    fun logWarn(msg: String) {
        runCatching { xposed.log(Log.WARN, TAG, msg) }
        runCatching { Log.w(TAG, msg) }
    }

    fun logVerbose(subTag: String, msg: String) {
        if (!config.verboseLog) return
        val formatted = "[$subTag] $msg"
        runCatching { xposed.log(Log.DEBUG, TAG, formatted) }
        runCatching { Log.d(subTag, msg) }
    }
}
