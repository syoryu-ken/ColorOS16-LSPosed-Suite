package io.github.keyforge.ui

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.keyforge.model.KeyAction
import io.github.keyforge.model.KeyForgeConfig
import io.github.keyforge.model.PrefKeys
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

data class ServiceSnapshot(
    val initialized: Boolean = false,
    val connected: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val frameworkVersionCode: Long = 0L,
    val apiVersion: Int = 0,
    val scope: List<String> = emptyList(),
    val runningTargets: List<String> = emptyList()
) {
    val hasSystemScope: Boolean
        get() = scope.contains(PrefKeys.SCOPE_SYSTEM)

    val hasSystemUiScope: Boolean
        get() = scope.contains(PrefKeys.SCOPE_SYSTEMUI)

    val allRequiredScopesGranted: Boolean
        get() = hasSystemScope && hasSystemUiScope

    fun missingScopes(): List<String> = buildList {
        if (!hasSystemScope) add(PrefKeys.SCOPE_SYSTEM)
        if (!hasSystemUiScope) add(PrefKeys.SCOPE_SYSTEMUI)
    }
}

data class UiConfigState(
    val config: KeyForgeConfig = KeyForgeConfig(),
    val doublePowerCustomLabel: String = "",
    val triplePowerCustomLabel: String = "",
    val volumeChordCustomLabel: String = "",
    val syncedToRemote: Boolean = false
)

/**
 * Bridges the UI process with LSPosed API 102 [XposedService] and RemotePreferences("keyforge_config").
 * Falls back transparently to local SharedPreferences when the module is opened outside an active
 * LSPosed session, then migrates or loads seamlessly once [XposedService] binds.
 */
object ServiceBridge {

    private const val TAG = "KeyForgeServiceBridge"

    private val initialized = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var xposedService: XposedService? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val _serviceState = MutableStateFlow(ServiceSnapshot())
    val serviceState: StateFlow<ServiceSnapshot> = _serviceState.asStateFlow()

    private val _configState = MutableStateFlow(UiConfigState())
    val configState: StateFlow<UiConfigState> = _configState.asStateFlow()

    // Strong reference is mandatory: LSPosed RemotePreferences holds listeners in a WeakHashMap.
    private val remotePrefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        runCatching {
            val loaded = readStateFromPrefs(prefs, syncedToRemote = true)
            _configState.value = loaded
            appContext?.let { ctx ->
                writeStateToPrefs(localPrefs(ctx), loaded)
            }
        }
    }

    // Strong reference for XposedServiceHelper listener
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            xposedService = service
            attachRemotePreferences(service)
            updateSnapshot(service)
        }

        override fun onServiceDied(service: XposedService) {
            if (xposedService === service) {
                runCatching {
                    remotePrefs?.unregisterOnSharedPreferenceChangeListener(remotePrefListener)
                }
                remotePrefs = null
                xposedService = null
            }
            _serviceState.value = ServiceSnapshot(initialized = true, connected = false)
            _configState.value = _configState.value.copy(syncedToRemote = false)
        }
    }

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        appContext = appCtx

        // Load local cache immediately so UI renders without waiting for binder IPC
        val localLoaded = readStateFromPrefs(localPrefs(appCtx), syncedToRemote = false)
        _configState.value = localLoaded
        _serviceState.value = ServiceSnapshot(initialized = true, connected = false)

        runCatching {
            XposedServiceHelper.registerListener(serviceListener)
        }.onFailure { err ->
            Log.w(TAG, "XposedServiceHelper.registerListener failed", err)
        }
    }

    fun refresh() {
        val svc = xposedService
        if (svc != null) {
            updateSnapshot(svc)
        } else {
            _serviceState.value = _serviceState.value.copy(initialized = true, connected = false)
        }
    }

    fun saveConfig(
        config: KeyForgeConfig,
        doubleLabel: String = _configState.value.doublePowerCustomLabel,
        tripleLabel: String = _configState.value.triplePowerCustomLabel,
        chordLabel: String = _configState.value.volumeChordCustomLabel
    ) {
        val normalized = config.normalized()
        val hasRemote = remotePrefs != null
        val nextState = UiConfigState(
            config = normalized,
            doublePowerCustomLabel = doubleLabel.trim(),
            triplePowerCustomLabel = tripleLabel.trim(),
            volumeChordCustomLabel = chordLabel.trim(),
            syncedToRemote = hasRemote
        )
        _configState.value = nextState

        appContext?.let { ctx ->
            writeStateToPrefs(localPrefs(ctx), nextState)
        }

        val rPrefs = remotePrefs ?: xposedService?.let { svc ->
            runCatching { svc.getRemotePreferences(PrefKeys.PREF_GROUP) }.getOrNull()?.also {
                remotePrefs = it
            }
        }
        if (rPrefs != null) {
            runCatching {
                writeStateToPrefs(rPrefs, nextState)
                if (!nextState.syncedToRemote) {
                    _configState.value = nextState.copy(syncedToRemote = true)
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed writing RemotePreferences", err)
            }
        }
    }

    fun resetDefaults() {
        saveConfig(
            config = KeyForgeConfig(),
            doubleLabel = "",
            tripleLabel = "",
            chordLabel = ""
        )
    }

    fun requestMissingScopes(onResult: (approved: Boolean, detail: String) -> Unit) {
        val svc = xposedService
        if (svc == null) {
            onResult(false, "LSPosed 服务未连接")
            return
        }
        val missing = _serviceState.value.missingScopes()
        if (missing.isEmpty()) {
            onResult(true, "所需作用域已全部授权")
            return
        }
        runCatching {
            svc.requestScope(missing, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: MutableList<String>) {
                    updateSnapshot(svc)
                    onResult(true, "已授权作用域：${approved.joinToString(", ")}")
                }

                override fun onScopeRequestFailed(message: String) {
                    updateSnapshot(svc)
                    onResult(false, "作用域授权失败：$message")
                }
            })
        }.onFailure { err ->
            onResult(false, "请求作用域异常：${err.message ?: err.javaClass.simpleName}")
        }
    }

    private fun attachRemotePreferences(service: XposedService) {
        runCatching {
            val prefs = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs?.unregisterOnSharedPreferenceChangeListener(remotePrefListener)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(remotePrefListener)

            val hasRemoteValues = prefs.contains(PrefKeys.ENABLED) ||
                prefs.contains(PrefKeys.DOUBLE_POWER_ACTION)
            if (hasRemoteValues) {
                val loaded = readStateFromPrefs(prefs, syncedToRemote = true)
                _configState.value = loaded
                appContext?.let { ctx -> writeStateToPrefs(localPrefs(ctx), loaded) }
            } else {
                // First connection: push current local config into RemotePreferences
                val current = _configState.value.copy(syncedToRemote = true)
                writeStateToPrefs(prefs, current)
                _configState.value = current
            }
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach RemotePreferences", err)
        }
    }

    private fun updateSnapshot(service: XposedService) {
        val snapshot = runCatching {
            val scopes = runCatching { service.scope.toList() }.getOrDefault(emptyList())
            val targets = runCatching {
                service.runningTargets.map { target ->
                    "${target.processName} (pid=${target.pid}, ${target.state.name})"
                }
            }.getOrDefault(emptyList())

            ServiceSnapshot(
                initialized = true,
                connected = true,
                frameworkName = runCatching { service.frameworkName }.getOrDefault("LSPosed"),
                frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault(""),
                frameworkVersionCode = runCatching { service.frameworkVersionCode }.getOrDefault(0L),
                apiVersion = runCatching { service.apiVersion }.getOrDefault(0),
                scope = scopes,
                runningTargets = targets
            )
        }.getOrElse {
            ServiceSnapshot(initialized = true, connected = false)
        }
        _serviceState.value = snapshot
    }

    private fun localPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PrefKeys.PREF_GROUP, Context.MODE_PRIVATE)

    private fun readStateFromPrefs(prefs: SharedPreferences, syncedToRemote: Boolean): UiConfigState {
        val cfg = KeyForgeConfig(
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

        return UiConfigState(
            config = cfg,
            doublePowerCustomLabel = prefs.getString(PrefKeys.DOUBLE_POWER_CUSTOM_LABEL, "") ?: "",
            triplePowerCustomLabel = prefs.getString(PrefKeys.TRIPLE_POWER_CUSTOM_LABEL, "") ?: "",
            volumeChordCustomLabel = prefs.getString(PrefKeys.VOLUME_CHORD_CUSTOM_LABEL, "") ?: "",
            syncedToRemote = syncedToRemote
        )
    }

    private fun writeStateToPrefs(prefs: SharedPreferences, state: UiConfigState) {
        val cfg = state.config.normalized()
        prefs.edit()
            .putBoolean(PrefKeys.ENABLED, cfg.enabled)
            .putString(PrefKeys.DOUBLE_POWER_ACTION, cfg.doublePowerAction.key)
            .putString(PrefKeys.DOUBLE_POWER_CUSTOM_PKG, cfg.doublePowerCustomPkg)
            .putString(PrefKeys.DOUBLE_POWER_CUSTOM_LABEL, state.doublePowerCustomLabel)
            .putBoolean(PrefKeys.TRIPLE_POWER_ENABLED, cfg.triplePowerEnabled)
            .putString(PrefKeys.TRIPLE_POWER_ACTION, cfg.triplePowerAction.key)
            .putString(PrefKeys.TRIPLE_POWER_CUSTOM_PKG, cfg.triplePowerCustomPkg)
            .putString(PrefKeys.TRIPLE_POWER_CUSTOM_LABEL, state.triplePowerCustomLabel)
            .putBoolean(PrefKeys.PROTECT_EMERGENCY_SOS, cfg.protectEmergencySos)
            .putBoolean(PrefKeys.VOLUME_CHORD_ENABLED, cfg.volumeChordEnabled)
            .putString(PrefKeys.VOLUME_CHORD_ACTION, cfg.volumeChordAction.key)
            .putString(PrefKeys.VOLUME_CHORD_CUSTOM_PKG, cfg.volumeChordCustomPkg)
            .putString(PrefKeys.VOLUME_CHORD_CUSTOM_LABEL, state.volumeChordCustomLabel)
            .putInt(PrefKeys.TAP_TIMEOUT_MS, cfg.tapTimeoutMs)
            .putInt(PrefKeys.CHORD_WINDOW_MS, cfg.chordWindowMs)
            .putBoolean(PrefKeys.VOLUME_ANTI_MISTOUCH, cfg.volumeAntiMistouchEnabled)
            .putBoolean(PrefKeys.HAPTIC_FEEDBACK, cfg.hapticFeedbackEnabled)
            .putBoolean(PrefKeys.SYSTEMUI_HUD_ENABLED, cfg.systemUiHudEnabled)
            .putBoolean(PrefKeys.SCREEN_OFF_ALLOW_LAUNCH, cfg.screenOffAllowLaunch)
            .apply()
    }
}
