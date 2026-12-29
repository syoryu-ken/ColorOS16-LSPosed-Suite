package io.github.quickflow.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.quickflow.model.PrefKeys
import io.github.quickflow.model.QuickFlowSettings
import io.github.quickflow.model.QuickSnippet
import io.github.quickflow.model.QuickSnippetStore
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the LSPosed API 102 XposedService connection, dual scope checking
 * (`system` & `com.android.systemui`), RemotePreferences sync, and local snippets store.
 */
object ServiceBridge {

    private const val LOCAL_FALLBACK_PREFS = "quickflow_local_fallback"
    private const val LOCAL_SNIPPETS_PREFS = "quickflow_snippets_store"
    private const val KEY_SNIPPETS_INITIALIZED = "snippets_initialized"

    data class ConnectionState(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasSystemScope: Boolean = false,
        val hasSystemUiScope: Boolean = false,
        val scopeList: List<String> = emptyList()
    ) {
        val allScopesGranted: Boolean
            get() = bound && hasSystemScope && hasSystemUiScope

        fun missingScopes(): List<String> {
            val missing = mutableListOf<String>()
            if (!hasSystemScope) missing.add("system")
            if (!hasSystemUiScope) missing.add("com.android.systemui")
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
                hasSystemScope = scopes.contains("system") || scopes.contains("android"),
                hasSystemUiScope = scopes.contains("com.android.systemui"),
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
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用「灵犀效率」模块")
            return
        }
        val missing = connectionState.missingScopes().ifEmpty { listOf("system", "com.android.systemui") }
        try {
            service.requestScope(missing, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: MutableList<String>) {
                    refreshConnectionState()
                    mainHandler.post { onApproved(approved) }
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
                // fallback below
            }
        }
        return appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    fun readSettings(): QuickFlowSettings = QuickFlowSettings.fromPrefs(getPrefs())

    fun editSettings(block: SharedPreferences.Editor.() -> Unit): Boolean {
        val prefs = getPrefs() ?: return false
        val editor = prefs.edit()
        editor.block()
        return editor.commit()
    }

    fun setBool(key: String, value: Boolean): Boolean = editSettings { putBoolean(key, value) }

    fun setInt(key: String, value: Int): Boolean = editSettings { putInt(key, value) }

    fun setString(key: String, value: String): Boolean = editSettings { putString(key, value) }

    // --- Quick Snippets Store (local persistent JSON) ---

    fun loadSnippets(context: Context): List<QuickSnippet> {
        val prefs = context.applicationContext.getSharedPreferences(LOCAL_SNIPPETS_PREFS, Context.MODE_PRIVATE)
        val initialized = prefs.getBoolean(KEY_SNIPPETS_INITIALIZED, false)
        if (!initialized) {
            val defaults = QuickSnippetStore.defaultSnippets()
            saveSnippets(context, defaults)
            return defaults
        }
        return QuickSnippetStore.fromJson(prefs.getString(PrefKeys.QUICK_SNIPPETS_JSON, ""))
    }

    fun saveSnippets(context: Context, snippets: List<QuickSnippet>) {
        val prefs = context.applicationContext.getSharedPreferences(LOCAL_SNIPPETS_PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_SNIPPETS_INITIALIZED, true)
            .putString(PrefKeys.QUICK_SNIPPETS_JSON, QuickSnippetStore.toJson(snippets))
            .apply()
    }
}
