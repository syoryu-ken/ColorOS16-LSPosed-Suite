package io.github.pulsebar.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.pulsebar.model.PrefKeys
import io.github.pulsebar.model.PulseBarConfig
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the LSPosed API 102 XposedService connection, com.android.systemui scope requests,
 * and live RemotePreferences("pulsebar_config") reads/writes.
 */
object ServiceBridge {

    private const val LOCAL_FALLBACK_PREFS = "pulsebar_local_fallback"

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
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用灵动状态栏模块")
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

    fun getPrefs(): SharedPreferences? {
        val service = xposedService
        if (service != null) {
            try {
                return service.getRemotePreferences(PrefKeys.PREF_GROUP)
            } catch (_: Throwable) {
                // fallback below
            }
        }
        return appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    fun loadConfig(): PulseBarConfig {
        val prefs = getPrefs() ?: return PulseBarConfig.DEFAULT
        return runCatching { PulseBarConfig.fromPreferences(prefs) }
            .getOrDefault(PulseBarConfig.DEFAULT)
    }

    /**
     * Persists the full configuration to RemotePreferences (and mirrors locally) so SystemUI
     * receives OnSharedPreferenceChangeListener callbacks immediately.
     */
    fun saveConfig(config: PulseBarConfig): Boolean {
        val normalized = config.normalized()
        // Always mirror locally for offline preview consistency
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)?.let { local ->
            normalized.writeToEditor(local.edit()).apply()
        }
        val service = xposedService ?: return false
        return try {
            val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            normalized.writeToEditor(remote.edit()).commit()
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Writes a single preference update cleanly to trigger live reload in SystemUI with minimal IPC churn.
     */
    fun updateSinglePref(config: PulseBarConfig, key: String): Boolean {
        val normalized = config.normalized()
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)?.let { local ->
            normalized.writeToEditor(local.edit()).apply()
        }
        val service = xposedService ?: return false
        return try {
            val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            val editor = remote.edit()
            val value = normalized.toMap()[key]
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Float -> editor.putFloat(key, value)
                is String -> editor.putString(key, value)
                else -> normalized.writeToEditor(editor)
            }
            editor.commit()
        } catch (_: Throwable) {
            false
        }
    }
}
