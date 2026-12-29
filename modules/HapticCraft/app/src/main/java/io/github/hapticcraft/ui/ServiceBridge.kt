package io.github.hapticcraft.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticConfigPrefs
import io.github.hapticcraft.model.PrefKeys
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the official LSPosed API 102 XposedService connection, dual-scope status
 * (`system` + `com.android.systemui`), and RemotePreferences("hapticcraft_config").
 */
object ServiceBridge {

    private const val TAG = "HapticCraftUI"
    private const val LOCAL_FALLBACK_PREFS = "hapticcraft_local_fallback"

    data class ConnectionState(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasSystemScope: Boolean = false,
        val hasSystemUiScope: Boolean = false,
        val scopeList: List<String> = emptyList(),
        val runningTargets: Int = 0
    ) {
        val hasAllScopes: Boolean
            get() = hasSystemScope && hasSystemUiScope

        fun missingScopes(): List<String> {
            val missing = mutableListOf<String>()
            if (!hasSystemScope) missing.add(PrefKeys.SCOPE_SYSTEM)
            if (!hasSystemUiScope) missing.add(PrefKeys.SCOPE_SYSTEMUI)
            return missing
        }
    }

    interface Listener {
        fun onConnectionChanged(state: ConnectionState)
    }

    private val initialized = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var xposedService: XposedService? = null

    @Volatile
    var connectionState: ConnectionState = ConnectionState()
        private set

    // Strong reference kept on singleton for lifecycle clarity alongside XposedServiceHelper.
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            xposedService = service
            Log.i(TAG, "Bound to ${service.frameworkName} ${service.frameworkVersion} (API ${service.apiVersion})")
            refreshConnectionState()
        }

        override fun onServiceDied(service: XposedService) {
            if (xposedService === service) {
                xposedService = null
            }
            Log.w(TAG, "XposedService disconnected")
            updateState(ConnectionState(bound = false))
        }
    }

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        XposedServiceHelper.registerListener(serviceListener)
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
        listener.onConnectionChanged(connectionState)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun refreshConnectionState() {
        val service = xposedService
        if (service == null) {
            updateState(ConnectionState(bound = false))
            return
        }
        val state = try {
            val scopes = service.scope
            val runningCount = runCatching { service.runningTargets.size }.getOrDefault(0)
            ConnectionState(
                bound = true,
                frameworkName = service.frameworkName,
                frameworkVersion = service.frameworkVersion,
                apiVersion = service.apiVersion,
                hasSystemScope = scopes.contains(PrefKeys.SCOPE_SYSTEM) || scopes.contains("android"),
                hasSystemUiScope = scopes.contains(PrefKeys.SCOPE_SYSTEMUI),
                scopeList = scopes,
                runningTargets = runningCount
            )
        } catch (_: Throwable) {
            ConnectionState(bound = false)
        }
        updateState(state)
    }

    private fun updateState(newState: ConnectionState) {
        connectionState = newState
        mainHandler.post {
            listeners.forEach { it.onConnectionChanged(newState) }
        }
    }

    fun requestMissingScopes(onApproved: (List<String>) -> Unit, onFailed: (String) -> Unit) {
        val service = xposedService
        if (service == null) {
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用模块")
            return
        }
        val targets = connectionState.missingScopes().ifEmpty {
            listOf(PrefKeys.SCOPE_SYSTEM, PrefKeys.SCOPE_SYSTEMUI)
        }
        try {
            service.requestScope(targets, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: MutableList<String>) {
                    refreshConnectionState()
                    mainHandler.post { onApproved(approved.toList()) }
                }

                override fun onScopeRequestFailed(message: String) {
                    mainHandler.post { onFailed(message) }
                }
            })
        } catch (t: Throwable) {
            onFailed(t.message ?: "请求作用域失败")
        }
    }

    fun getPrefs(): SharedPreferences? {
        val service = xposedService
        if (service != null) {
            try {
                return service.getRemotePreferences(PrefKeys.PREF_GROUP)
            } catch (_: Throwable) {
                // fallback to local preferences when IPC unavailable
            }
        }
        return appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    fun loadConfig(): HapticConfig {
        return HapticConfigPrefs.read(getPrefs())
    }

    fun saveConfig(config: HapticConfig): Boolean {
        val safe = config.sanitized()
        // Mirror to local fallback so UI preserves preferences even before service binds
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)?.let {
            HapticConfigPrefs.write(it, safe)
        }
        val remote = try {
            xposedService?.getRemotePreferences(PrefKeys.PREF_GROUP)
        } catch (_: Throwable) {
            null
        }
        return if (remote != null) {
            HapticConfigPrefs.write(remote, safe)
        } else {
            true
        }
    }
}
