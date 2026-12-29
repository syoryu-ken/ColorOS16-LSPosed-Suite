package io.github.snapboost.xposed

import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.snapboost.model.PrefKeys
import io.github.snapboost.model.ShareRuleCodec
import io.github.snapboost.model.SnapBoostConfig

/**
 * Holds the live [SnapBoostConfig] snapshot inside hooked processes (system_server & SystemUI)
 * and maintains strong references to both [SharedPreferences] and its change listener so
 * LSPosed's RemotePreferences weak-listener tracking never garbage-collects updates.
 */
class RemoteConfigHolder(private val module: XposedInterface) {

    @Volatile
    var current: SnapBoostConfig = SnapBoostConfig()
        private set

    // Strong references intentionally retained for the lifetime of the hooked process.
    private var remotePrefs: SharedPreferences? = null
    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        reloadFrom(prefs, reason = "changed:$key")
    }

    fun attach() {
        runCatching {
            val prefs = module.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(changeListener)
            reloadFrom(prefs, reason = "initial")
        }.onFailure { err ->
            module.log(Log.WARN, TAG, "Failed to attach RemotePreferences; using defaults", err)
        }
    }

    private fun reloadFrom(prefs: SharedPreferences, reason: String) {
        val next = runCatching {
            SnapBoostConfig(
                enabled = prefs.getBoolean(PrefKeys.ENABLED, true),
                screenshotAutoCopy = prefs.getBoolean(PrefKeys.SCREENSHOT_AUTO_COPY, true),
                screenshotSilenceShutter = prefs.getBoolean(PrefKeys.SCREENSHOT_SILENCE_SHUTTER, true),
                screenshotHapticTick = prefs.getBoolean(PrefKeys.SCREENSHOT_HAPTIC_TICK, true),
                screenshotAutoCleanSec = prefs.getInt(PrefKeys.SCREENSHOT_AUTO_CLEAN_SEC, 0)
                    .coerceAtLeast(0),
                screenshotRecencyWindowMs = prefs.getLong(
                    PrefKeys.SCREENSHOT_RECENCY_MS,
                    PrefKeys.DEFAULT_RECENCY_MS
                ).coerceIn(1_000L, 15_000L),
                shareFilterEnabled = prefs.getBoolean(PrefKeys.SHARE_FILTER_ENABLED, true),
                shareBlacklist = ShareRuleCodec.decodeBlacklist(
                    prefs.getString(PrefKeys.SHARE_BLACKLIST_JSON, null)
                ),
                sharePinned = ShareRuleCodec.decodePackageList(
                    prefs.getString(PrefKeys.SHARE_PINNED_JSON, null)
                ),
                verboseLog = prefs.getBoolean(PrefKeys.VERBOSE_LOG, false)
            )
        }.getOrElse { err ->
            module.log(Log.WARN, TAG, "Failed to parse RemotePreferences ($reason)", err)
            current
        }

        current = next
        if (next.verboseLog || reason == "initial") {
            module.log(
                Log.INFO,
                TAG,
                "Config synced ($reason): enabled=${next.enabled}, autoCopy=${next.screenshotAutoCopy}, " +
                    "silence=${next.screenshotSilenceShutter}, haptic=${next.screenshotHapticTick}, " +
                    "autoCleanSec=${next.screenshotAutoCleanSec}, shareFilter=${next.shareFilterEnabled}, " +
                    "blacklist=${next.shareBlacklist.size}, pinned=${next.sharePinned.size}"
            )
        }
    }

    companion object {
        private const val TAG = "SnapBoost-Config"
    }
}
