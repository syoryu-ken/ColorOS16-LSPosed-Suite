package io.github.glassdock.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.glassdock.model.GlassConfig
import io.github.glassdock.model.GlassConfigPrefs
import io.github.glassdock.model.PrefKeys
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the LSPosed API 102 XposedService connection, dual scope inspection/request,
 * and RemotePreferences("glassdock_config") persistence.
 */
object ServiceBridge {

    private const val LOCAL_FALLBACK_PREFS = "glassdock_local_fallback"

    data class ConnectionState(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasLauncherScope: Boolean = false,
        val hasSystemUiScope: Boolean = false,
        val scopeList: List<String> = emptyList()
    ) {
        val allScopesGranted: Boolean
            get() = hasLauncherScope && hasSystemUiScope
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

    fun init(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                xposedService = service
                syncLocalFallbackIfRemoteEmpty(service)
                refreshConnectionState()
            }

            override fun onServiceDied(service: XposedService) {
                if (xposedService === service) {
                    xposedService = null
                }
                updateState(ConnectionState(bound = false))
            }
        })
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
            ConnectionState(
                bound = true,
                frameworkName = service.frameworkName,
                frameworkVersion = service.frameworkVersion,
                apiVersion = service.apiVersion,
                hasLauncherScope = scopes.contains(PrefKeys.SCOPE_LAUNCHER),
                hasSystemUiScope = scopes.contains(PrefKeys.SCOPE_SYSTEMUI),
                scopeList = scopes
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
        val missing = buildList {
            if (!connectionState.hasLauncherScope) add(PrefKeys.SCOPE_LAUNCHER)
            if (!connectionState.hasSystemUiScope) add(PrefKeys.SCOPE_SYSTEMUI)
        }.ifEmpty { PrefKeys.REQUIRED_SCOPES }

        try {
            service.requestScope(missing, object : XposedService.OnScopeEventListener {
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

    fun isRemoteConnected(): Boolean = xposedService != null

    fun getPrefs(): SharedPreferences? {
        val service = xposedService
        if (service != null) {
            try {
                return service.getRemotePreferences(PrefKeys.PREF_GROUP)
            } catch (_: Throwable) {
                // fall back to local prefs below
            }
        }
        return appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    fun readConfig(): GlassConfig = GlassConfigPrefs.readFrom(getPrefs())

    fun saveConfig(config: GlassConfig): Boolean {
        val safe = config.clamped()
        // Always mirror locally so preview stays consistent if service temporarily disconnects
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)?.let {
            GlassConfigPrefs.writeTo(it, safe)
        }
        val service = xposedService
        if (service != null) {
            return try {
                val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
                GlassConfigPrefs.writeTo(remote, safe)
            } catch (_: Throwable) {
                false
            }
        }
        return true
    }

    private fun syncLocalFallbackIfRemoteEmpty(service: XposedService) {
        runCatching {
            val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            if (remote.all.isEmpty()) {
                val local = appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
                if (local != null && local.all.isNotEmpty()) {
                    GlassConfigPrefs.writeTo(remote, GlassConfigPrefs.readFrom(local))
                } else {
                    GlassConfigPrefs.writeTo(remote, GlassConfig.DEFAULT)
                }
            }
        }
    }
}
