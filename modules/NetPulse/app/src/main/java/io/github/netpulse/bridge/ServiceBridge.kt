package io.github.netpulse.bridge

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.netpulse.model.NetPulseConfig
import io.github.netpulse.model.NetPulsePrefs
import io.github.netpulse.model.PrefKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the single LSPosed API 102 [XposedService] lifecycle, [RemotePreferences] sync,
 * scope checks/requests for `com.android.systemui`, and local fallback persistence.
 *
 * Must be initialized ONCE from [io.github.netpulse.ui.NetPulseApp.onCreate].
 */
object ServiceBridge {

    private const val TAG = "NetPulseService"
    const val TARGET_SYSTEMUI = "com.android.systemui"
    private const val LAUNCHER_ALIAS = "io.github.netpulse.MainActivityLauncher"

    data class ServiceStatus(
        val isBound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val frameworkVersionCode: Long = 0L,
        val apiVersion: Int = 0,
        val scope: List<String> = emptyList()
    ) {
        val isSystemUiInScope: Boolean
            get() = isBound && scope.contains(TARGET_SYSTEMUI)
    }

    data class SaveResult(
        val savedToRemote: Boolean,
        val savedLocally: Boolean
    )

    private val initialized = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var xposedService: XposedService? = null

    // Keep strong reference to RemotePreferences for the lifetime of the service connection.
    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val _status = MutableStateFlow(ServiceStatus())
    val status: StateFlow<ServiceStatus> = _status.asStateFlow()

    private val _config = MutableStateFlow(NetPulseConfig.DEFAULT)
    val config: StateFlow<NetPulseConfig> = _config.asStateFlow()

    // Strong listener reference registered once via XposedServiceHelper.registerListener.
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            xposedService = service
            val prefs = runCatching {
                service.getRemotePreferences(PrefKeys.PREF_GROUP)
            }.onFailure { err ->
                Log.w(TAG, "Unable to open RemotePreferences", err)
            }.getOrNull()
            remotePrefs = prefs

            val scopeList = runCatching { service.scope }.getOrDefault(emptyList())
            _status.value = ServiceStatus(
                isBound = true,
                frameworkName = runCatching { service.frameworkName }.getOrDefault("LSPosed"),
                frameworkVersion = runCatching { service.frameworkVersion }.getOrDefault(""),
                frameworkVersionCode = runCatching { service.frameworkVersionCode }.getOrDefault(0L),
                apiVersion = runCatching { service.apiVersion }.getOrDefault(0),
                scope = scopeList
            )

            syncOnBind(prefs)
        }

        override fun onServiceDied(service: XposedService) {
            if (xposedService === service) {
                xposedService = null
                remotePrefs = null
                _status.value = ServiceStatus(isBound = false)
            }
        }
    }

    /**
     * Registers [XposedServiceHelper] listener exactly once during [android.app.Application.onCreate].
     */
    fun initOnce(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        appContext = appCtx
        _config.value = NetPulsePrefs.read(localPrefs(appCtx))

        runCatching {
            XposedServiceHelper.registerListener(serviceListener)
        }.onFailure { err ->
            Log.w(TAG, "XposedServiceHelper registration failed (LSPosed inactive?)", err)
        }
    }

    private fun syncOnBind(remote: SharedPreferences?) {
        val ctx = appContext ?: return
        val local = localPrefs(ctx)
        if (remote == null) return

        val remoteHasData = runCatching { remote.all.isNotEmpty() }.getOrDefault(false)
        if (remoteHasData) {
            val remoteConfig = NetPulsePrefs.read(remote)
            NetPulsePrefs.write(local, remoteConfig)
            _config.value = remoteConfig
        } else {
            val localConfig = NetPulsePrefs.read(local)
            NetPulsePrefs.write(remote, localConfig)
            _config.value = localConfig
        }
    }

    fun currentConfig(context: Context): NetPulseConfig {
        val remote = remotePrefs
        val loaded = if (remote != null) {
            NetPulsePrefs.read(remote)
        } else {
            NetPulsePrefs.read(localPrefs(context))
        }
        _config.value = loaded
        return loaded
    }

    fun saveConfig(context: Context, newConfig: NetPulseConfig): SaveResult {
        val safe = newConfig.sanitized()
        val localOk = NetPulsePrefs.write(localPrefs(context), safe)
        val remote = remotePrefs
        val remoteOk = if (remote != null) {
            NetPulsePrefs.write(remote, safe)
        } else {
            false
        }
        _config.value = safe
        return SaveResult(savedToRemote = remoteOk, savedLocally = localOk)
    }

    fun resetConfig(context: Context): SaveResult {
        return saveConfig(context, NetPulseConfig.DEFAULT)
    }

    fun refreshScopeStatus() {
        val svc = xposedService ?: return
        val updatedScope = runCatching { svc.scope }.getOrDefault(emptyList())
        _status.value = _status.value.copy(scope = updatedScope)
    }

    fun requestSystemUiScope(callback: (approved: Boolean, detail: String?) -> Unit) {
        val svc = xposedService
        if (svc == null) {
            callback(false, "XposedService not connected")
            return
        }
        runCatching {
            svc.requestScope(
                listOf(TARGET_SYSTEMUI),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: List<String>) {
                        refreshScopeStatus()
                        callback(true, approved.joinToString(","))
                    }

                    override fun onScopeRequestFailed(message: String) {
                        refreshScopeStatus()
                        callback(false, message)
                    }
                }
            )
        }.onFailure { err ->
            callback(false, err.message ?: "Scope request error")
        }
    }

    fun isLauncherIconEnabled(context: Context): Boolean {
        val cn = ComponentName(context.packageName, LAUNCHER_ALIAS)
        val state = context.packageManager.getComponentEnabledSetting(cn)
        return state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    fun setLauncherIconEnabled(context: Context, enabled: Boolean): Boolean {
        return runCatching {
            val cn = ComponentName(context.packageName, LAUNCHER_ALIAS)
            val newState = if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            context.packageManager.setComponentEnabledSetting(
                cn,
                newState,
                PackageManager.DONT_KILL_APP
            )
            true
        }.getOrDefault(false)
    }

    private fun localPrefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PrefKeys.PREF_GROUP, Context.MODE_PRIVATE)
    }
}
