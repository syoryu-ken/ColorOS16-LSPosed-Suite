package io.github.liquidnav.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.liquidnav.model.LiquidNavConfig
import io.github.liquidnav.model.PrefKeys
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the LSPosed API 102 XposedService connection and RemotePreferences ("liquidnav_config").
 */
object ServiceBridge {

    private const val LOCAL_FALLBACK_PREFS = "liquidnav_local_fallback"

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
                hasSystemUiScope = scopes.contains(PrefKeys.TARGET_PACKAGE),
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
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用本模块")
            return
        }
        try {
            service.requestScope(
                listOf(PrefKeys.TARGET_PACKAGE),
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
            onFailed(t.message ?: "请求 SystemUI 作用域失败")
        }
    }

    fun isRemoteConnected(): Boolean = xposedService != null

    private fun getRemotePrefs(): SharedPreferences? {
        val service = xposedService ?: return null
        return try {
            service.getRemotePreferences(PrefKeys.PREF_GROUP)
        } catch (_: Throwable) {
            null
        }
    }

    private fun getLocalPrefs(): SharedPreferences? =
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)

    fun loadConfig(): LiquidNavConfig {
        val remote = getRemotePrefs()
        if (remote != null) {
            val hasRemoteKeys = runCatching { remote.all.isNotEmpty() }.getOrDefault(false)
            if (hasRemoteKeys) {
                return LiquidNavConfig.fromPreferences(remote)
            }
        }
        val local = getLocalPrefs()
        if (local != null && local.all.isNotEmpty()) {
            val cfg = LiquidNavConfig.fromPreferences(local)
            if (remote != null) {
                runCatching { cfg.writeToEditor(remote.edit()).apply() }
            }
            return cfg
        }
        return LiquidNavConfig.DEFAULT
    }

    fun saveConfig(config: LiquidNavConfig): Boolean {
        val clean = config.sanitized()
        getLocalPrefs()?.let { local ->
            clean.writeToEditor(local.edit()).apply()
        }
        val remote = getRemotePrefs() ?: return false
        return runCatching {
            clean.writeToEditor(remote.edit()).commit()
        }.getOrDefault(false)
    }
}
