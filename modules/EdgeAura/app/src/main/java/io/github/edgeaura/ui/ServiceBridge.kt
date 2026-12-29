package io.github.edgeaura.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.edgeaura.model.EdgeAuraConfig
import io.github.edgeaura.model.PrefKeys
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Manages LSPosed API 102 XposedService IPC, RemotePreferences config sync, and SystemUI scope requests.
 */
object ServiceBridge {

    const val TARGET_SCOPE = "com.android.systemui"
    private const val LOCAL_FALLBACK_PREFS = "edgeaura_local_fallback"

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
    private val lastTestSeq = AtomicLong(0L)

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
                syncLocalToRemoteIfEmpty(service)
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
                hasSystemUiScope = scopes.contains(TARGET_SCOPE),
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

    fun isRemoteConnected(): Boolean = xposedService != null

    fun requestSystemUiScope(onApproved: () -> Unit, onFailed: (String) -> Unit) {
        val service = xposedService
        if (service == null) {
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用 EdgeAura 模块")
            return
        }
        try {
            service.requestScope(listOf(TARGET_SCOPE), object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: MutableList<String>) {
                    refreshConnectionState()
                    mainHandler.post(onApproved)
                }

                override fun onScopeRequestFailed(message: String) {
                    mainHandler.post { onFailed(message) }
                }
            })
        } catch (t: Throwable) {
            onFailed(t.message ?: "申请 SystemUI 作用域失败")
        }
    }

    private fun getRemotePrefsOrNull(): SharedPreferences? {
        val service = xposedService ?: return null
        return try {
            service.getRemotePreferences(PrefKeys.PREF_GROUP)
        } catch (_: Throwable) {
            null
        }
    }

    private fun getLocalFallbackPrefs(): SharedPreferences? =
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)

    fun loadConfig(): EdgeAuraConfig {
        val prefs = getRemotePrefsOrNull() ?: getLocalFallbackPrefs()
        return PrefKeys.readConfig(prefs)
    }

    fun saveConfig(config: EdgeAuraConfig): Boolean {
        val clamped = config.clamped()
        var savedRemote = false
        getRemotePrefsOrNull()?.let { remote ->
            savedRemote = PrefKeys.writeConfig(remote.edit(), clamped).commit()
        }
        getLocalFallbackPrefs()?.let { local ->
            PrefKeys.writeConfig(local.edit(), clamped).apply()
        }
        return savedRemote
    }

    /**
     * Triggers a live full-screen edge aura inside com.android.systemui via RemotePreferences.
     */
    fun triggerSystemTest(testType: String): Boolean {
        val remote = getRemotePrefsOrNull() ?: return false
        return try {
            val prev = max(lastTestSeq.get(), remote.getLong(PrefKeys.CMD_TEST_SEQ, 0L))
            val nextSeq = max(prev + 1L, System.currentTimeMillis())
            lastTestSeq.set(nextSeq)
            remote.edit()
                .putString(PrefKeys.CMD_TEST_TYPE, testType)
                .putLong(PrefKeys.CMD_TEST_SEQ, nextSeq)
                .commit()
        } catch (_: Throwable) {
            false
        }
    }

    private fun syncLocalToRemoteIfEmpty(service: XposedService) {
        runCatching {
            val remote = service.getRemotePreferences(PrefKeys.PREF_GROUP)
            val local = getLocalFallbackPrefs() ?: return
            if (!remote.contains(PrefKeys.STYLE) && local.contains(PrefKeys.STYLE)) {
                val cfg = PrefKeys.readConfig(local)
                PrefKeys.writeConfig(remote.edit(), cfg).commit()
            }
        }
    }
}
