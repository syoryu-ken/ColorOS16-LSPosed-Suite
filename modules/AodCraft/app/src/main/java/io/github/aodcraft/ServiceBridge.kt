package io.github.aodcraft

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.aodcraft.model.AodConfig
import io.github.aodcraft.model.PrefKeys
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the single process-wide LSPosed API 102 [XposedService] binding,
 * scope status for `com.android.systemui`, and synchronized [AodConfig] persistence
 * across RemotePreferences("aodcraft_config") and local fallback SharedPreferences.
 */
object ServiceBridge {

    private const val TAG = "AodCraft"
    private const val LOCAL_PREF_NAME = "aodcraft_local_fallback"

    data class ServiceStatus(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasSystemUiScope: Boolean = false,
        val activeScopes: List<String> = emptyList(),
        val runningTargetsCount: Int = 0
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "aodcraft-prefs-io").apply { isDaemon = true }
    }
    private val initialized = AtomicBoolean(false)

    @Volatile
    private var localPrefs: SharedPreferences? = null

    @Volatile
    private var boundService: XposedService? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val _status = MutableStateFlow(ServiceStatus())
    val status: StateFlow<ServiceStatus> = _status.asStateFlow()

    private val _config = MutableStateFlow(AodConfig())
    val config: StateFlow<AodConfig> = _config.asStateFlow()

    // Strong listener reference required: RemotePreferences stores listeners in a WeakHashMap.
    private val remotePrefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        val latest = AodConfig.fromPreferences(prefs)
        if (_config.value != latest) {
            _config.value = latest
            localPrefs?.let { local ->
                ioExecutor.execute {
                    runCatching { latest.writeToPreferences(local) }
                }
            }
        }
    }

    // Single process-wide listener registered once in Application.onCreate().
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            boundService = service
            Log.i(
                TAG,
                "XposedService bound: ${service.frameworkName} ${service.frameworkVersion} (API ${service.apiVersion})"
            )
            refreshServiceStatus(service)
            attachRemotePreferences(service)
        }

        override fun onServiceDied(service: XposedService) {
            if (boundService === service) {
                detachRemotePreferences()
                boundService = null
                _status.value = ServiceStatus(bound = false)
                Log.w(TAG, "XposedService died; fell back to local preview prefs")
            }
        }
    }

    /**
     * Must be invoked exactly once from [AodCraftApp.onCreate].
     */
    fun initOnce(context: Context) {
        if (!initialized.compareAndSet(false, true)) return

        val appCtx = context.applicationContext ?: context
        val local = appCtx.getSharedPreferences(LOCAL_PREF_NAME, Context.MODE_PRIVATE)
        localPrefs = local
        _config.value = AodConfig.fromPreferences(local)

        try {
            XposedServiceHelper.registerListener(serviceListener)
        } catch (t: Throwable) {
            Log.w(TAG, "XposedServiceHelper.registerListener failed: ${t.message}")
        }
    }

    fun currentConfig(): AodConfig = _config.value

    fun saveConfig(newConfig: AodConfig) {
        val sanitized = newConfig.sanitized()
        _config.value = sanitized
        ioExecutor.execute {
            localPrefs?.let { local ->
                runCatching { sanitized.writeToPreferences(local) }
            }
            remotePrefs?.let { remote ->
                runCatching { sanitized.writeToPreferences(remote) }
                    .onFailure { Log.w(TAG, "Failed writing RemotePreferences: ${it.message}") }
            }
        }
    }

    fun resetToDefaults(): AodConfig {
        val defaults = AodConfig()
        saveConfig(defaults)
        return defaults
    }

    fun refreshScopeStatus() {
        boundService?.let { refreshServiceStatus(it) }
    }

    fun requestSystemUiScope(
        onApproved: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        val service = boundService
        if (service == null) {
            mainHandler.post { onFailed("LSPosed service not bound") }
            return
        }
        try {
            service.requestScope(
                listOf(PrefKeys.TARGET_PACKAGE),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        refreshServiceStatus(service)
                        mainHandler.post(onApproved)
                    }

                    override fun onScopeRequestFailed(message: String) {
                        refreshServiceStatus(service)
                        mainHandler.post { onFailed(message) }
                    }
                }
            )
        } catch (t: Throwable) {
            mainHandler.post { onFailed(t.message ?: t.javaClass.simpleName) }
        }
    }

    private fun refreshServiceStatus(service: XposedService) {
        val scopes = runCatching { service.scope.toList() }.getOrDefault(emptyList())
        val targetsCount = runCatching { service.runningTargets.size }.getOrDefault(0)
        _status.value = ServiceStatus(
            bound = true,
            frameworkName = runCatching { service.frameworkName }.getOrDefault("LSPosed"),
            frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault(""),
            apiVersion = runCatching { service.apiVersion }.getOrDefault(0),
            hasSystemUiScope = scopes.contains(PrefKeys.TARGET_PACKAGE),
            activeScopes = scopes,
            runningTargetsCount = targetsCount
        )
    }

    private fun attachRemotePreferences(service: XposedService) {
        ioExecutor.execute {
            try {
                detachRemotePreferences()
                val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
                remotePrefs = remote
                remote.registerOnSharedPreferenceChangeListener(remotePrefListener)

                val local = localPrefs
                val hasRemoteRevision = remote.contains(PrefKeys.CONFIG_REVISION)
                val hasLocalRevision = local?.contains(PrefKeys.CONFIG_REVISION) == true

                when {
                    hasRemoteRevision -> {
                        val remoteCfg = AodConfig.fromPreferences(remote)
                        _config.value = remoteCfg
                        local?.let { runCatching { remoteCfg.writeToPreferences(it) } }
                    }
                    hasLocalRevision -> {
                        val localCfg = AodConfig.fromPreferences(local)
                        _config.value = localCfg
                        remoteCfgSync(remote, localCfg)
                    }
                    else -> {
                        val initial = _config.value.sanitized()
                        remoteCfgSync(remote, initial)
                        local?.let { runCatching { initial.writeToPreferences(it) } }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed attaching RemotePreferences: ${t.message}")
            }
        }
    }

    private fun remoteCfgSync(remote: SharedPreferences, cfg: AodConfig) {
        runCatching { cfg.writeToPreferences(remote) }
            .onFailure { Log.w(TAG, "RemotePreferences initial sync failed: ${it.message}") }
    }

    private fun detachRemotePreferences() {
        val existing = remotePrefs ?: return
        runCatching { existing.unregisterOnSharedPreferenceChangeListener(remotePrefListener) }
        remotePrefs = null
    }
}
