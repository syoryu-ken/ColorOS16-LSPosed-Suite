package io.github.snapboost.bridge

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.snapboost.model.PrefKeys
import io.github.snapboost.model.ShareRuleCodec
import io.github.snapboost.model.SnapBoostConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Immutable UI-observable snapshot of LSPosed service connectivity, dual-scope status,
 * running hooked targets, and active [SnapBoostConfig].
 */
data class ServiceSnapshot(
    val connected: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val frameworkVersionCode: Long = 0L,
    val apiVersion: Int = 0,
    val activeScopes: Set<String> = emptySet(),
    val systemScopeActive: Boolean = false,
    val systemUiScopeActive: Boolean = false,
    val runningTargetCount: Int = 0,
    val runningProcesses: List<String> = emptyList(),
    val config: SnapBoostConfig = SnapBoostConfig()
) {
    val allRequiredScopesActive: Boolean
        get() = connected && systemScopeActive && systemUiScopeActive
}

/**
 * Single process-wide bridge to LSPosed API 102 [XposedService] and [RemotePreferences].
 * Must be initialized exactly once in [Application.onCreate].
 */
object ServiceBridge {

    private val initialized = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var service: XposedService? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var localPrefs: SharedPreferences? = null

    private val _snapshot = MutableStateFlow(ServiceSnapshot())
    val snapshot: StateFlow<ServiceSnapshot> = _snapshot.asStateFlow()

    // Strong reference retained so RemotePreferences never GCs the change callback.
    private val remotePrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshSnapshot()
    }

    // Strong reference retained for the single XposedServiceHelper.registerListener call.
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(boundService: XposedService) {
            synchronized(this@ServiceBridge) {
                service = boundService
                val prefs = runCatching {
                    boundService.getRemotePreferences(PrefKeys.PREF_GROUP)
                }.getOrNull()

                if (prefs != null) {
                    remotePrefs = prefs
                    prefs.registerOnSharedPreferenceChangeListener(remotePrefListener)

                    // Seed RemotePreferences from local cache if first activation, otherwise mirror remote -> local.
                    val fallback = localPrefs
                    if (prefs.all.isEmpty() && fallback != null && fallback.all.isNotEmpty()) {
                        writeConfig(prefs, readConfig(fallback))
                    } else if (fallback != null && prefs.all.isNotEmpty()) {
                        writeConfig(fallback, readConfig(prefs))
                    }
                }
            }
            refreshSnapshot()
        }

        override fun onServiceDied(deadService: XposedService) {
            synchronized(this@ServiceBridge) {
                runCatching {
                    remotePrefs?.unregisterOnSharedPreferenceChangeListener(remotePrefListener)
                }
                if (service === deadService) {
                    service = null
                    remotePrefs = null
                }
            }
            refreshSnapshot()
        }
    }

    fun init(application: Application) {
        if (!initialized.compareAndSet(false, true)) return

        val fallback = application.getSharedPreferences(PrefKeys.PREF_GROUP, Context.MODE_PRIVATE)
        localPrefs = fallback
        _snapshot.value = ServiceSnapshot(config = readConfig(fallback))

        // Strictly single registration in Application.onCreate() per LSPosed API 102 guidance.
        XposedServiceHelper.registerListener(serviceListener)
    }

    fun refreshSnapshot() {
        val currentService = service
        val activePrefs = remotePrefs ?: localPrefs
        val config = if (activePrefs != null) readConfig(activePrefs) else _snapshot.value.config

        if (currentService == null) {
            _snapshot.value = ServiceSnapshot(
                connected = false,
                config = config
            )
            return
        }

        val apiVersion = runCatching { currentService.apiVersion }.getOrDefault(0)
        val fwName = runCatching { currentService.frameworkName.orEmpty() }.getOrDefault("")
        val fwVersion = runCatching { currentService.frameworkVersion.orEmpty() }.getOrDefault("")
        val fwVersionCode = runCatching { currentService.frameworkVersionCode }.getOrDefault(0L)
        val scopes = runCatching { currentService.scope.toSet() }.getOrDefault(emptySet())

        val runningProcesses = if (apiVersion >= XposedService.API_102) {
            runCatching {
                currentService.runningTargets.map { target ->
                    "${target.processName} (${target.state.name})"
                }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val systemActive = PrefKeys.SCOPE_SYSTEM in scopes || "android" in scopes
        val systemUiActive = PrefKeys.SCOPE_SYSTEMUI in scopes

        _snapshot.value = ServiceSnapshot(
            connected = true,
            frameworkName = fwName,
            frameworkVersion = fwVersion,
            frameworkVersionCode = fwVersionCode,
            apiVersion = apiVersion,
            activeScopes = scopes,
            systemScopeActive = systemActive,
            systemUiScopeActive = systemUiActive,
            runningTargetCount = runningProcesses.size,
            runningProcesses = runningProcesses,
            config = config
        )
    }

    fun updateConfig(transform: (SnapBoostConfig) -> SnapBoostConfig): SnapBoostConfig {
        val updated = synchronized(this) {
            val current = _snapshot.value.config
            val next = transform(current)
            localPrefs?.let { writeConfig(it, next) }
            remotePrefs?.let { writeConfig(it, next) }
            next
        }
        _snapshot.value = _snapshot.value.copy(config = updated)
        return updated
    }

    fun requestMissingScopes(callback: (approved: List<String>, errorMessage: String?) -> Unit) {
        val currentService = service
        if (currentService == null) {
            mainHandler.post { callback(emptyList(), "LSPosed 服务未连接") }
            return
        }

        val snap = _snapshot.value
        val missing = buildList {
            if (!snap.systemScopeActive) add(PrefKeys.SCOPE_SYSTEM)
            if (!snap.systemUiScopeActive) add(PrefKeys.SCOPE_SYSTEMUI)
        }
        if (missing.isEmpty()) {
            mainHandler.post { callback(emptyList(), null) }
            return
        }

        runCatching {
            currentService.requestScope(
                missing,
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: List<String>) {
                        refreshSnapshot()
                        mainHandler.post { callback(approved, null) }
                    }

                    override fun onScopeRequestFailed(message: String) {
                        refreshSnapshot()
                        mainHandler.post { callback(emptyList(), message) }
                    }
                }
            )
        }.onFailure { err ->
            mainHandler.post { callback(emptyList(), err.message ?: "请求作用域失败") }
        }
    }

    fun readConfig(prefs: SharedPreferences): SnapBoostConfig {
        return SnapBoostConfig(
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
    }

    fun writeConfig(prefs: SharedPreferences, config: SnapBoostConfig) {
        prefs.edit()
            .putBoolean(PrefKeys.ENABLED, config.enabled)
            .putBoolean(PrefKeys.SCREENSHOT_AUTO_COPY, config.screenshotAutoCopy)
            .putBoolean(PrefKeys.SCREENSHOT_SILENCE_SHUTTER, config.screenshotSilenceShutter)
            .putBoolean(PrefKeys.SCREENSHOT_HAPTIC_TICK, config.screenshotHapticTick)
            .putInt(PrefKeys.SCREENSHOT_AUTO_CLEAN_SEC, config.screenshotAutoCleanSec.coerceAtLeast(0))
            .putLong(PrefKeys.SCREENSHOT_RECENCY_MS, config.screenshotRecencyWindowMs.coerceIn(1_000L, 15_000L))
            .putBoolean(PrefKeys.SHARE_FILTER_ENABLED, config.shareFilterEnabled)
            .putString(PrefKeys.SHARE_BLACKLIST_JSON, ShareRuleCodec.encodeBlacklist(config.shareBlacklist))
            .putString(PrefKeys.SHARE_PINNED_JSON, ShareRuleCodec.encodePackageList(config.sharePinned))
            .putBoolean(PrefKeys.VERBOSE_LOG, config.verboseLog)
            .apply()
    }
}
