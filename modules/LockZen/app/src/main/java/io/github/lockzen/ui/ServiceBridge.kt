package io.github.lockzen.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.lockzen.model.ConfigMapper
import io.github.lockzen.model.LockZenConfig
import io.github.lockzen.model.PrefKeys
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the LSPosed API 102 XposedService connection, `com.android.systemui` scope requests,
 * and live RemotePreferences("lockzen_config") persistence.
 */
object ServiceBridge {

    private const val LOCAL_FALLBACK_PREFS = "lockzen_local_fallback"

    data class ConnectionState(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasSystemUiScope: Boolean = false,
        val scopeList: List<String> = emptyList()
    )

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

    fun requestSystemUiScope(onApproved: () -> Unit, onFailed: (String) -> Unit) {
        val service = xposedService
        if (service == null) {
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用模块")
            return
        }
        try {
            service.requestScope(
                listOf(PrefKeys.SCOPE_SYSTEMUI),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        refreshConnectionState()
                        mainHandler.post(onApproved)
                    }

                    override fun onScopeRequestFailed(message: String) {
                        mainHandler.post { onFailed(message) }
                    }
                }
            )
        } catch (t: Throwable) {
            onFailed(t.message ?: "申请作用域失败")
        }
    }

    fun getPrefs(): SharedPreferences? {
        val service = xposedService
        if (service != null) {
            try {
                return service.getRemotePreferences(PrefKeys.PREF_GROUP)
            } catch (_: Throwable) {
                // fall back to local prefs
            }
        }
        return appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    fun isRemoteConnected(): Boolean = xposedService != null

    fun readConfig(): LockZenConfig = ConfigMapper.fromPreferences(getPrefs())

    fun saveConfig(config: LockZenConfig): Boolean {
        val safe = config.sanitized()
        // Mirror into local fallback so preview stays consistent even if LSPosed disconnects
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)?.let { local ->
            runCatching { ConfigMapper.writeToPreferences(local, safe) }
        }
        val service = xposedService
        if (service != null) {
            return try {
                val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
                ConfigMapper.writeToPreferences(remote, safe)
            } catch (_: Throwable) {
                false
            }
        }
        return true
    }
}
