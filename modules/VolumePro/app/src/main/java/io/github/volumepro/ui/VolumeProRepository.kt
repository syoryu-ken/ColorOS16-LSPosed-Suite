package io.github.volumepro.ui

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.volumepro.model.AppVolumeRule
import io.github.volumepro.model.AppVolumeRuleCodec
import io.github.volumepro.model.PrefKeys
import io.github.volumepro.model.VolumeConfig
import io.github.volumepro.model.VolumeMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot of the LSPosed API 102 XposedService connection and active scopes.
 */
data class ServiceState(
    val isBound: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val apiVersion: Int = 0,
    val scopes: Set<String> = emptySet()
) {
    val hasSystemScope: Boolean
        get() = "system" in scopes || "android" in scopes

    val hasSystemUiScope: Boolean
        get() = "com.android.systemui" in scopes

    val missingRequiredScopes: List<String>
        get() = buildList {
            if (!hasSystemScope) add("system")
            if (!hasSystemUiScope) add("com.android.systemui")
        }
}

/**
 * Central state & persistence repository synchronizing [VolumeConfig] between
 * the module UI's local SharedPreferences and LSPosed API 102 RemotePreferences ("volumepro_config").
 */
class VolumeProRepository(context: Context) {

    companion object {
        private const val TAG = "VolumeProRepo"
        const val SCOPE_SYSTEM = "system"
        const val SCOPE_SYSTEMUI = "com.android.systemui"
    }

    private val appContext: Context = context.applicationContext
    private val localPrefs: SharedPreferences =
        appContext.getSharedPreferences(PrefKeys.PREF_GROUP, Context.MODE_PRIVATE)

    @Volatile
    private var xposedService: XposedService? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val lock = Any()

    private val _serviceState = MutableStateFlow(ServiceState())
    val serviceState: StateFlow<ServiceState> = _serviceState.asStateFlow()

    private val _config = MutableStateFlow(VolumeConfig.fromPreferences(localPrefs))
    val config: StateFlow<VolumeConfig> = _config.asStateFlow()

    fun onServiceBound(service: XposedService) {
        synchronized(lock) {
            xposedService = service
            val scopes = runCatching { service.scope.toSet() }.getOrDefault(emptySet())
            val state = ServiceState(
                isBound = true,
                frameworkName = runCatching { service.frameworkName }.getOrDefault("LSPosed"),
                frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault(""),
                apiVersion = runCatching { service.apiVersion }.getOrDefault(0),
                scopes = scopes
            )
            _serviceState.value = state

            try {
                val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
                remotePrefs = remote
                syncInitialPreferences(remote)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to obtain RemotePreferences: ${t.message}")
            }

            Log.i(
                TAG,
                "XposedService bound: ${state.frameworkName} ${state.frameworkVersion} " +
                    "(API ${state.apiVersion}), scopes=${state.scopes}"
            )
        }
    }

    fun onServiceDied(service: XposedService) {
        synchronized(lock) {
            if (xposedService === service) {
                xposedService = null
                remotePrefs = null
                _serviceState.value = ServiceState()
                Log.w(TAG, "XposedService disconnected")
            }
        }
    }

    fun refreshScopes() {
        synchronized(lock) {
            val service = xposedService ?: return
            val scopes = runCatching { service.scope.toSet() }.getOrDefault(_serviceState.value.scopes)
            _serviceState.value = _serviceState.value.copy(scopes = scopes)
        }
    }

    fun requestMissingScopes(
        onApproved: (approved: List<String>) -> Unit,
        onFailed: (message: String) -> Unit
    ) {
        val service = xposedService
        if (service == null) {
            onFailed("LSPosed 服务未连接")
            return
        }
        val missing = _serviceState.value.missingRequiredScopes
        if (missing.isEmpty()) {
            onApproved(emptyList())
            return
        }
        try {
            service.requestScope(
                missing,
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: List<String>) {
                        refreshScopes()
                        onApproved(approved)
                    }

                    override fun onScopeRequestFailed(message: String) {
                        refreshScopes()
                        onFailed(message)
                    }
                }
            )
        } catch (t: Throwable) {
            onFailed(t.message ?: "作用域申请失败")
        }
    }

    fun setMasterEnabled(enabled: Boolean) = updateConfig { it.copy(masterEnabled = enabled) }

    fun setMediaSteps(steps: Int) = updateConfig {
        it.copy(mediaSteps = VolumeMath.sanitizeSteps(steps))
    }

    fun setForceMediaDefault(enabled: Boolean) = updateConfig {
        it.copy(forceMediaDefault = enabled)
    }

    fun setDisableSafeVolume(enabled: Boolean) = updateConfig {
        it.copy(disableSafeVolume = enabled)
    }

    fun setDialogTimeoutEnabled(enabled: Boolean) = updateConfig {
        it.copy(dialogTimeoutEnabled = enabled)
    }

    fun setDialogTimeoutMs(timeoutMs: Int) = updateConfig {
        it.copy(dialogTimeoutMs = VolumeMath.clampDialogTimeoutMs(timeoutMs))
    }

    fun setAppProfilesEnabled(enabled: Boolean) = updateConfig {
        it.copy(appProfilesEnabled = enabled)
    }

    fun setRestoreVolumeOnExit(enabled: Boolean) = updateConfig {
        it.copy(restoreVolumeOnExit = enabled)
    }

    fun setSmoothTransition(enabled: Boolean) = updateConfig {
        it.copy(smoothTransition = enabled)
    }

    fun upsertAppRule(rule: AppVolumeRule) = updateConfig { current ->
        val clean = rule.normalized()
        if (clean.packageName.isEmpty()) return@updateConfig current
        val updated = current.appRules.toMutableList()
        val existingIdx = updated.indexOfFirst { it.packageName == clean.packageName }
        if (existingIdx >= 0) {
            updated[existingIdx] = clean
        } else {
            updated.add(clean)
        }
        current.copy(appRules = updated)
    }

    fun setAppRuleEnabled(packageName: String, enabled: Boolean) = updateConfig { current ->
        val updated = current.appRules.map { rule ->
            if (rule.packageName == packageName) rule.copy(enabled = enabled) else rule
        }
        current.copy(appRules = updated)
    }

    fun removeAppRule(packageName: String): AppVolumeRule? {
        var removed: AppVolumeRule? = null
        updateConfig { current ->
            removed = current.appRules.firstOrNull { it.packageName == packageName }
            current.copy(appRules = current.appRules.filterNot { it.packageName == packageName })
        }
        return removed
    }

    fun updateConfig(transform: (VolumeConfig) -> VolumeConfig) {
        synchronized(lock) {
            val updated = transform(_config.value)
            if (updated == _config.value) return
            _config.value = updated
            writeConfigToPrefs(localPrefs, updated)
            remotePrefs?.let { writeConfigToPrefs(it, updated) }
        }
    }

    private fun syncInitialPreferences(remote: SharedPreferences) {
        val remoteAll = runCatching { remote.all }.getOrDefault(emptyMap())
        val localAll = runCatching { localPrefs.all }.getOrDefault(emptyMap())

        if (remoteAll.isNotEmpty()) {
            val remoteConfig = VolumeConfig.fromPreferences(remote)
            _config.value = remoteConfig
            writeConfigToPrefs(localPrefs, remoteConfig)
        } else {
            val initialConfig = if (localAll.isNotEmpty()) {
                VolumeConfig.fromPreferences(localPrefs)
            } else {
                VolumeConfig()
            }
            _config.value = initialConfig
            writeConfigToPrefs(localPrefs, initialConfig)
            writeConfigToPrefs(remote, initialConfig)
        }
    }

    private fun writeConfigToPrefs(prefs: SharedPreferences, config: VolumeConfig) {
        try {
            prefs.edit()
                .putBoolean(PrefKeys.KEY_MASTER_ENABLED, config.masterEnabled)
                .putInt(PrefKeys.KEY_MEDIA_STEPS, VolumeMath.sanitizeSteps(config.mediaSteps))
                .putBoolean(PrefKeys.KEY_FORCE_MEDIA_DEFAULT, config.forceMediaDefault)
                .putBoolean(PrefKeys.KEY_DISABLE_SAFE_VOLUME, config.disableSafeVolume)
                .putBoolean(PrefKeys.KEY_DIALOG_TIMEOUT_ENABLED, config.dialogTimeoutEnabled)
                .putInt(
                    PrefKeys.KEY_DIALOG_TIMEOUT_MS,
                    VolumeMath.clampDialogTimeoutMs(config.dialogTimeoutMs)
                )
                .putBoolean(PrefKeys.KEY_APP_PROFILES_ENABLED, config.appProfilesEnabled)
                .putBoolean(PrefKeys.KEY_RESTORE_VOLUME_ON_EXIT, config.restoreVolumeOnExit)
                .putBoolean(PrefKeys.KEY_SMOOTH_TRANSITION, config.smoothTransition)
                .putString(PrefKeys.KEY_APP_RULES_JSON, AppVolumeRuleCodec.toJson(config.appRules))
                .apply()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed writing preferences: ${t.message}")
        }
    }
}
