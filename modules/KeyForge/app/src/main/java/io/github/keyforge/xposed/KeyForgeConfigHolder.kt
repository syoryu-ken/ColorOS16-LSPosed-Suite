package io.github.keyforge.xposed

import android.content.SharedPreferences
import android.os.Handler
import io.github.keyforge.model.KeyAction
import io.github.keyforge.model.KeyForgeConfig
import io.github.keyforge.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Holds live [KeyForgeConfig] synchronized via LSPosed API 102 RemotePreferences("keyforge_config").
 * Retains a strong reference to [prefListener] because RemotePreferences stores listeners weakly.
 */
internal class KeyForgeConfigHolder(
    private val xposed: XposedInterface,
    private val worker: Handler,
    private val logger: KeyForgeLogger
) {
    @Volatile
    var current: KeyForgeConfig = KeyForgeConfig()
        private set

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val attached = AtomicBoolean(false)

    // Strong reference is mandatory: LSPosed RemotePreferences holds listeners in a WeakHashMap.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        worker.post {
            reloadFromPrefs(prefs, reason = "changed:$key")
        }
    }

    fun initAsync() {
        worker.post { attachIfNeeded(attempt = 1) }
    }

    private fun attachIfNeeded(attempt: Int) {
        if (attached.get()) return
        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            attached.set(true)
            reloadFromPrefs(prefs, reason = "initial")
        } catch (t: Throwable) {
            logger.warn("RemotePreferences not ready on attempt #$attempt", t)
            if (attempt < 5) {
                worker.postDelayed({ attachIfNeeded(attempt + 1) }, attempt * 1500L)
            }
        }
    }

    private fun reloadFromPrefs(prefs: SharedPreferences, reason: String) {
        try {
            val loaded = KeyForgeConfig(
                enabled = prefs.getBoolean(PrefKeys.ENABLED, true),
                doublePowerAction = KeyAction.fromKey(
                    prefs.getString(PrefKeys.DOUBLE_POWER_ACTION, KeyAction.TOGGLE_FLASHLIGHT.key)
                ),
                doublePowerCustomPkg = prefs.getString(PrefKeys.DOUBLE_POWER_CUSTOM_PKG, "") ?: "",
                triplePowerEnabled = prefs.getBoolean(PrefKeys.TRIPLE_POWER_ENABLED, false),
                triplePowerAction = KeyAction.fromKey(
                    prefs.getString(PrefKeys.TRIPLE_POWER_ACTION, KeyAction.SYSTEM_DEFAULT.key)
                ),
                triplePowerCustomPkg = prefs.getString(PrefKeys.TRIPLE_POWER_CUSTOM_PKG, "") ?: "",
                protectEmergencySos = prefs.getBoolean(PrefKeys.PROTECT_EMERGENCY_SOS, true),
                volumeChordEnabled = prefs.getBoolean(PrefKeys.VOLUME_CHORD_ENABLED, true),
                volumeChordAction = KeyAction.fromKey(
                    prefs.getString(PrefKeys.VOLUME_CHORD_ACTION, KeyAction.TOGGLE_FLASHLIGHT.key)
                ),
                volumeChordCustomPkg = prefs.getString(PrefKeys.VOLUME_CHORD_CUSTOM_PKG, "") ?: "",
                tapTimeoutMs = prefs.getInt(
                    PrefKeys.TAP_TIMEOUT_MS,
                    KeyForgeConfig.DEFAULT_TAP_TIMEOUT_MS
                ),
                chordWindowMs = prefs.getInt(
                    PrefKeys.CHORD_WINDOW_MS,
                    KeyForgeConfig.DEFAULT_CHORD_WINDOW_MS
                ),
                volumeAntiMistouchEnabled = prefs.getBoolean(PrefKeys.VOLUME_ANTI_MISTOUCH, true),
                hapticFeedbackEnabled = prefs.getBoolean(PrefKeys.HAPTIC_FEEDBACK, true),
                systemUiHudEnabled = prefs.getBoolean(PrefKeys.SYSTEMUI_HUD_ENABLED, true),
                screenOffAllowLaunch = prefs.getBoolean(PrefKeys.SCREEN_OFF_ALLOW_LAUNCH, true)
            ).normalized()

            current = loaded
            logger.info(
                "Config synced ($reason): enabled=${loaded.enabled}, " +
                    "2xPower=${loaded.doublePowerAction.key}, " +
                    "3xPower=${if (loaded.triplePowerEnabled) loaded.triplePowerAction.key else "off"}, " +
                    "VolChord=${if (loaded.volumeChordEnabled) loaded.volumeChordAction.key else "off"}, " +
                    "tap=${loaded.tapTimeoutMs}ms, chord=${loaded.chordWindowMs}ms"
            )
        } catch (t: Throwable) {
            logger.warn("Failed reading RemotePreferences ($reason)", t)
        }
    }
}
