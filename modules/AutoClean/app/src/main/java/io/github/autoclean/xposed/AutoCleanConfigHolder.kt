package io.github.autoclean.xposed

import android.content.SharedPreferences
import android.os.Handler
import io.github.autoclean.model.AutoCleanConfig
import io.github.autoclean.model.CustomFilterRule
import io.github.autoclean.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages live configuration synchronized via LSPosed API 102 RemotePreferences("autoclean_config").
 * Holds a STRONG reference to OnSharedPreferenceChangeListener because RemotePreferences uses WeakHashMap.
 */
internal class AutoCleanConfigHolder(
    private val xposed: XposedInterface,
    private val worker: Handler,
    private val logger: AutoCleanLogger,
    private val onClearHistoryCommand: (() -> Unit)? = null
) {
    @Volatile
    var currentConfig: AutoCleanConfig = AutoCleanConfig()
        private set

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private var lastHandledCmdSeq: Long = 0L
    private val bound = AtomicBoolean(false)

    // Strong reference is mandatory: LSPosed RemotePreferences stores listeners weakly!
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        worker.post {
            reloadFromPrefs(prefs, triggerKey = key)
        }
    }

    fun initAsync() {
        worker.post { tryBindPreferences(attempt = 1) }
    }

    private fun tryBindPreferences(attempt: Int) {
        if (bound.get()) return
        try {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            bound.set(true)
            // Initialize lastHandledCmdSeq from existing value so stale commands don't replay on boot
            lastHandledCmdSeq = prefs.getLong(PrefKeys.CMD_SEQ, 0L)
            reloadFromPrefs(prefs, triggerKey = "init")
            logger.info(
                "RemotePreferences bound (${PrefKeys.PREF_GROUP}): master=${currentConfig.masterEnabled}, " +
                    "nags=${currentConfig.enabledNagCount()}, customRules=${currentConfig.customRules.size}"
            )
        } catch (t: Throwable) {
            if (attempt <= 5) {
                logger.warn("RemotePreferences bind attempt $attempt failed, retrying...", t)
                worker.postDelayed({ tryBindPreferences(attempt + 1) }, attempt * 1500L)
            } else {
                logger.error("RemotePreferences bind failed after retries, using defaults", t)
            }
        }
    }

    private fun reloadFromPrefs(prefs: SharedPreferences, triggerKey: String?) {
        try {
            val rulesRaw = prefs.getString(PrefKeys.CUSTOM_RULES_JSON, "")
            val parsedRules = CustomFilterRule.listFromJson(rulesRaw)
            val newConfig = AutoCleanConfig(
                masterEnabled = prefs.getBoolean(PrefKeys.MASTER_ENABLED, true),
                historyEnabled = prefs.getBoolean(PrefKeys.HISTORY_ENABLED, true),
                hideUsbDebugging = prefs.getBoolean(PrefKeys.NAG_USB_DEBUGGING, true),
                hideImeSwitcher = prefs.getBoolean(PrefKeys.NAG_IME_SWITCHER, true),
                hideVpnActive = prefs.getBoolean(PrefKeys.NAG_VPN_ACTIVE, false),
                hideBackgroundOverlay = prefs.getBoolean(PrefKeys.NAG_BACKGROUND_OVERLAY, true),
                hideSystemUpdate = prefs.getBoolean(PrefKeys.NAG_SYSTEM_UPDATE, true),
                customRules = parsedRules
            )
            currentConfig = newConfig

            if (triggerKey != "init") {
                val cmdSeq = prefs.getLong(PrefKeys.CMD_SEQ, 0L)
                if (cmdSeq > 0L && cmdSeq != lastHandledCmdSeq) {
                    lastHandledCmdSeq = cmdSeq
                    val cmdAction = prefs.getString(PrefKeys.CMD_ACTION, "")
                    if (cmdAction == PrefKeys.ACTION_CLEAR_HISTORY) {
                        logger.info("Received IPC command: clear_history (seq=$cmdSeq)")
                        onClearHistoryCommand?.invoke()
                    }
                }
            }
        } catch (t: Throwable) {
            logger.warn("Failed reloading config on key=$triggerKey", t)
        }
    }
}
