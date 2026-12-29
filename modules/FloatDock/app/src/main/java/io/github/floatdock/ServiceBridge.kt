package io.github.floatdock

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.floatdock.model.FloatDockConfig
import io.github.floatdock.model.PrefKeys
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Singleton bridge between the FloatDock companion App and LSPosed API 102 [XposedService].
 *
 * Guarantees:
 * - Calls [XposedServiceHelper.registerListener] strictly once from [FloatDockApp.onCreate].
 * - Holds strong references to both [XposedServiceHelper.OnServiceListener] and
 *   [SharedPreferences.OnSharedPreferenceChangeListener] (LSPosed stores listeners weakly).
 * - Mirrors configuration between local SharedPreferences and LSPosed RemotePreferences so
 *   changes propagate live into `com.android.systemui` and persist even before activation.
 */
object ServiceBridge {

    private const val TAG = "FloatDockServiceBridge"

    data class ServiceStatus(
        val isConnected: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val scopeActive: Boolean = false,
        val runningInSystemUi: Boolean = false,
        val scopePackages: List<String> = emptyList()
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val initialized = AtomicBoolean(false)
    private val listenerRegistered = AtomicBoolean(false)

    private lateinit var localPrefs: SharedPreferences

    @Volatile
    private var xposedService: XposedService? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    private val _status = MutableStateFlow(ServiceStatus())
    val status: StateFlow<ServiceStatus> = _status.asStateFlow()

    private val _config = MutableStateFlow(FloatDockConfig())
    val config: StateFlow<FloatDockConfig> = _config.asStateFlow()

    // Strong reference required: LSPosed RemotePreferences retains listeners weakly.
    private val remotePrefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        runCatching {
            val latest = FloatDockConfig.readFrom(prefs)
            if (latest != _config.value) {
                _config.value = latest
                if (initialized.get()) {
                    latest.writeTo(localPrefs.edit()).apply()
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to read updated RemotePreferences: ${err.message}")
        }
    }

    // Strong reference to the single global XposedService listener.
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            Log.i(
                TAG,
                "XposedService bound: ${service.frameworkName} ${service.frameworkVersion} (API ${service.apiVersion})"
            )
            xposedService = service
            syncRemotePreferencesOnBind(service)
            updateStatus(service)
        }

        override fun onServiceDied(service: XposedService) {
            Log.w(TAG, "XposedService died")
            if (xposedService === service) {
                xposedService = null
                remotePrefs = null
                _status.value = ServiceStatus(isConnected = false)
            }
        }
    }

    /**
     * Must be invoked once from [FloatDockApp.onCreate].
     */
    fun init(application: Application) {
        if (!initialized.compareAndSet(false, true)) return
        val appCtx = application.applicationContext ?: application
        localPrefs = appCtx.getSharedPreferences(PrefKeys.PREF_GROUP, Context.MODE_PRIVATE)
        _config.value = FloatDockConfig.readFrom(localPrefs)

        if (listenerRegistered.compareAndSet(false, true)) {
            runCatching {
                XposedServiceHelper.registerListener(serviceListener)
            }.onFailure { err ->
                Log.w(TAG, "XposedServiceHelper.registerListener failed: ${err.message}")
            }
        }
    }

    fun getCurrentConfig(): FloatDockConfig = _config.value

    fun saveConfig(newConfig: FloatDockConfig) {
        val safe = newConfig.clamped()
        _config.value = safe

        if (initialized.get()) {
            safe.writeTo(localPrefs.edit()).apply()
        }

        val targetRemote = remotePrefs ?: xposedService?.let { svc ->
            runCatching { svc.getRemotePreferences(PrefKeys.PREF_GROUP) }
                .onSuccess { remotePrefs = it }
                .getOrNull()
        }
        if (targetRemote != null) {
            runCatching {
                safe.writeTo(targetRemote.edit()).apply()
            }.onFailure { err ->
                Log.w(TAG, "Failed writing RemotePreferences: ${err.message}")
            }
        }
    }

    fun refreshStatus() {
        val svc = xposedService
        if (svc != null) {
            updateStatus(svc)
        } else {
            _status.value = ServiceStatus(isConnected = false)
        }
    }

    fun requestSystemUiScope(onResult: (approved: Boolean, message: String) -> Unit) {
        val svc = xposedService
        if (svc == null) {
            mainHandler.post { onResult(false, "未连接到 LSPosed 服务，请先在 LSPosed 管理器中启用模块") }
            return
        }
        runCatching {
            svc.requestScope(
                listOf(PrefKeys.TARGET_PACKAGE),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        refreshStatus()
                        val granted = approved.contains(PrefKeys.TARGET_PACKAGE)
                        mainHandler.post {
                            if (granted) {
                                onResult(true, "已成功授权系统界面 (com.android.systemui) 作用域")
                            } else {
                                onResult(false, "作用域请求已返回，但未包含 com.android.systemui")
                            }
                        }
                    }

                    override fun onScopeRequestFailed(message: String) {
                        refreshStatus()
                        mainHandler.post {
                            onResult(false, "作用域授权失败：$message")
                        }
                    }
                }
            )
        }.onFailure { err ->
            mainHandler.post {
                onResult(false, "请求作用域异常：${err.message ?: "未知错误"}")
            }
        }
    }

    private fun syncRemotePreferencesOnBind(service: XposedService) {
        runCatching {
            val rp = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = rp
            rp.registerOnSharedPreferenceChangeListener(remotePrefListener)

            val remoteRev = rp.getLong(PrefKeys.CONFIG_REVISION, 0L)
            val localRev = if (initialized.get()) {
                localPrefs.getLong(PrefKeys.CONFIG_REVISION, 0L)
            } else {
                0L
            }

            if (remoteRev > 0L && remoteRev >= localRev) {
                val remoteCfg = FloatDockConfig.readFrom(rp)
                _config.value = remoteCfg
                if (initialized.get()) {
                    remoteCfg.writeTo(localPrefs.edit()).apply()
                }
            } else {
                val localCfg = _config.value.clamped()
                localCfg.writeTo(rp.edit()).apply()
                if (initialized.get()) {
                    localCfg.writeTo(localPrefs.edit()).apply()
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to initialize RemotePreferences: ${err.message}")
        }
    }

    private fun updateStatus(service: XposedService) {
        val fwName = runCatching { service.frameworkName.orEmpty() }.getOrDefault("")
        val fwVer = runCatching { service.frameworkVersion.orEmpty() }.getOrDefault("")
        val apiVer = runCatching { service.apiVersion }.getOrDefault(0)
        val scopes = runCatching { service.scope.orEmpty().toList() }.getOrDefault(emptyList())
        val scopeActive = scopes.contains(PrefKeys.TARGET_PACKAGE)
        val runningInSysUi = runCatching {
            service.runningTargets.orEmpty().any { target ->
                target.processName == PrefKeys.TARGET_PACKAGE &&
                    target.state != HookedTarget.State.FAILED
            }
        }.getOrDefault(false)

        _status.value = ServiceStatus(
            isConnected = true,
            frameworkName = fwName.ifBlank { "LSPosed" },
            frameworkVersion = fwVer,
            apiVersion = apiVer,
            scopeActive = scopeActive,
            runningInSystemUi = runningInSysUi,
            scopePackages = scopes
        )
    }
}
