package io.github.appvault.data

import android.content.SharedPreferences
import io.github.appvault.model.AppRule
import io.github.appvault.model.AppVaultConfig
import io.github.appvault.model.ConfigPreferencesCodec
import io.github.appvault.model.PrefKeys
import io.github.appvault.model.PresetLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single source of truth for AppVault configuration in the UI process.
 *
 * Persists atomically to local mirror preferences and, whenever LSPosed API 102
 * `XposedService` is bound, synchronizes immediately to `RemotePreferences("appvault_config")`
 * so `system_server` and `com.android.systemui` hooks hot-reload without rebooting.
 */
class AppVaultRepository(
    private val localConfigPrefs: SharedPreferences,
    private val localUiPrefs: SharedPreferences
) {
    private val syncLock = Any()

    @Volatile
    private var remoteConfigPrefs: SharedPreferences? = null

    private val _configFlow = MutableStateFlow(ConfigPreferencesCodec.read(localConfigPrefs))
    val configFlow: StateFlow<AppVaultConfig> = _configFlow.asStateFlow()

    val currentConfig: AppVaultConfig
        get() = _configFlow.value

    val isRemoteAttached: Boolean
        get() = remoteConfigPrefs != null

    /**
     * Attaches LSPosed `RemotePreferences("appvault_config")` upon `onServiceBind`.
     * Reconciles local and remote copies based on monotonic `config_version`.
     */
    fun attachRemotePreferences(remotePrefs: SharedPreferences): AppVaultConfig {
        synchronized(syncLock) {
            remoteConfigPrefs = remotePrefs
            val localVersion = ConfigPreferencesCodec.readVersion(localConfigPrefs)
            val remoteVersion = ConfigPreferencesCodec.readVersion(remotePrefs)
            val remoteHasData = ConfigPreferencesCodec.hasPersistedConfig(remotePrefs)
            val localHasData = ConfigPreferencesCodec.hasPersistedConfig(localConfigPrefs)

            val resolved = when {
                remoteHasData && (!localHasData || remoteVersion >= localVersion) -> {
                    val cfg = ConfigPreferencesCodec.read(remotePrefs)
                    ConfigPreferencesCodec.write(localConfigPrefs, cfg, commitSync = false)
                    cfg
                }
                localHasData -> {
                    val cfg = ConfigPreferencesCodec.read(localConfigPrefs)
                    ConfigPreferencesCodec.write(remotePrefs, cfg, commitSync = true)
                    cfg
                }
                else -> {
                    val defaults = _configFlow.value
                    ConfigPreferencesCodec.write(remotePrefs, defaults, commitSync = true)
                    ConfigPreferencesCodec.write(localConfigPrefs, defaults, commitSync = false)
                    defaults
                }
            }
            _configFlow.value = resolved
            return resolved
        }
    }

    fun detachRemotePreferences() {
        synchronized(syncLock) {
            remoteConfigPrefs = null
        }
    }

    fun updateConfig(transform: (AppVaultConfig) -> AppVaultConfig): AppVaultConfig {
        synchronized(syncLock) {
            val updated = transform(_configFlow.value)
            persistLocked(updated)
            _configFlow.value = updated
            return updated
        }
    }

    fun updateRule(rule: AppRule): AppVaultConfig =
        updateConfig { it.withUpdatedRule(rule) }

    fun toggleRecentsPrivacy(packageName: String): AppVaultConfig =
        updateConfig { cfg ->
            val current = cfg.ruleFor(packageName)
            cfg.withUpdatedRule(current.copy(recentsPrivacy = !current.recentsPrivacy))
        }

    fun toggleKeepAwake(packageName: String): AppVaultConfig =
        updateConfig { cfg ->
            val current = cfg.ruleFor(packageName)
            cfg.withUpdatedRule(current.copy(keepAwake = !current.keepAwake))
        }

    fun toggleHighRefreshRate(packageName: String): AppVaultConfig =
        updateConfig { cfg ->
            val current = cfg.ruleFor(packageName)
            cfg.withUpdatedRule(current.copy(highRefreshRate = !current.highRefreshRate))
        }

    fun applyPreset(
        preset: PresetLibrary.PresetType,
        installedPackages: Set<String>
    ): PresetLibrary.PresetApplyResult {
        synchronized(syncLock) {
            val result = PresetLibrary.applyPreset(_configFlow.value, preset, installedPackages)
            persistLocked(result.config)
            _configFlow.value = result.config
            return result
        }
    }

    fun clearAllRules(): AppVaultConfig =
        updateConfig { it.copy(rules = emptyMap()) }

    fun currentConfigVersion(): Long {
        val remote = remoteConfigPrefs
        return if (remote != null) {
            runCatching { ConfigPreferencesCodec.readVersion(remote) }
                .getOrDefault(ConfigPreferencesCodec.readVersion(localConfigPrefs))
        } else {
            ConfigPreferencesCodec.readVersion(localConfigPrefs)
        }
    }

    fun isShowSystemApps(): Boolean =
        localUiPrefs.getBoolean(PrefKeys.KEY_SHOW_SYSTEM_APPS, false)

    fun setShowSystemApps(show: Boolean) {
        localUiPrefs.edit().putBoolean(PrefKeys.KEY_SHOW_SYSTEM_APPS, show).apply()
    }

    private fun persistLocked(config: AppVaultConfig) {
        ConfigPreferencesCodec.write(localConfigPrefs, config, commitSync = false)
        remoteConfigPrefs?.let { remote ->
            runCatching {
                ConfigPreferencesCodec.write(remote, config, commitSync = true)
            }
        }
    }
}
