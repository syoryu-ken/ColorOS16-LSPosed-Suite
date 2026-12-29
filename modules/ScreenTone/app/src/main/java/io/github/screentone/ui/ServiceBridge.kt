package io.github.screentone.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.screentone.model.ConfigPrefCodec
import io.github.screentone.model.PrefKeys
import io.github.screentone.model.ScreenToneConfig
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages the single LSPosed API 102 XposedService binding, dual-scope inspection
 * (`system` and `com.android.systemui`), and RemotePreferences ("screentone_config") sync.
 */
object ServiceBridge {

    private const val LOCAL_FALLBACK_PREFS = "screentone_local_fallback"

    data class ConnectionState(
        val bound: Boolean = false,
        val frameworkName: String = "",
        val frameworkVersion: String = "",
        val apiVersion: Int = 0,
        val hasSystemScope: Boolean = false,
        val hasSystemUiScope: Boolean = false,
        val scopeList: List<String> = emptyList()
    ) {
        val hasAllScopes: Boolean
            get() = hasSystemScope && hasSystemUiScope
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

    // Strong reference retained by singleton for the full process lifetime.
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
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
            ConnectionState(
                bound = true,
                frameworkName = service.frameworkName,
                frameworkVersion = service.frameworkVersion,
                apiVersion = service.apiVersion,
                hasSystemScope = scopes.contains(PrefKeys.SCOPE_SYSTEM) || scopes.contains("android"),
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

    fun requestMissingScopes(onApproved: () -> Unit, onFailed: (String) -> Unit) {
        val service = xposedService
        if (service == null) {
            onFailed("LSPosed 服务未连接，请先在 LSPosed 管理器中启用 ScreenTone 模块")
            return
        }
        val missing = mutableListOf<String>()
        if (!connectionState.hasSystemScope) missing.add(PrefKeys.SCOPE_SYSTEM)
        if (!connectionState.hasSystemUiScope) missing.add(PrefKeys.SCOPE_SYSTEMUI)
        if (missing.isEmpty()) {
            onApproved()
            return
        }
        try {
            service.requestScope(missing, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: MutableList<String>) {
                    refreshConnectionState()
                    mainHandler.post(onApproved)
                }

                override fun onScopeRequestFailed(message: String) {
                    mainHandler.post { onFailed(message) }
                }
            })
        } catch (t: Throwable) {
            onFailed(t.message ?: "请求双作用域失败")
        }
    }

    fun getPrefs(): SharedPreferences? {
        val service = xposedService
        if (service != null) {
            try {
                return service.getRemotePreferences(PrefKeys.PREF_GROUP)
            } catch (_: Throwable) {
                // fallback to local preferences when running standalone preview
            }
        }
        return appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)
    }

    fun readConfig(): ScreenToneConfig = ConfigPrefCodec.read(getPrefs())

    fun saveConfig(context: Context, config: ScreenToneConfig, notifySystemUi: Boolean = true): Boolean {
        val safe = config.sanitized()
        // Keep local mirror updated so Tile/UI stay consistent even if XposedService briefly rebinds
        appContext?.getSharedPreferences(LOCAL_FALLBACK_PREFS, Context.MODE_PRIVATE)?.let {
            ConfigPrefCodec.write(it, safe)
        }
        val ok = ConfigPrefCodec.write(getPrefs(), safe)
        if (notifySystemUi) {
            notifySystemUiRefresh(context, safe)
        }
        runCatching {
            TileService.requestListeningState(
                context.applicationContext,
                ComponentName(context.applicationContext, ExtraDimTileService::class.java)
            )
        }
        return ok
    }

    fun notifySystemUiRefresh(context: Context, config: ScreenToneConfig) {
        runCatching {
            val intent = Intent(PrefKeys.ACTION_REFRESH_CONFIG).apply {
                setPackage(PrefKeys.SCOPE_SYSTEMUI)
                putExtra(PrefKeys.EXTRA_MASTER_ENABLED, config.masterEnabled)
                putExtra(PrefKeys.EXTRA_PRESET, config.activePreset.key)
                putExtra(PrefKeys.EXTRA_DIM_INTENSITY, config.dimIntensity)
                putExtra(PrefKeys.EXTRA_WARMTH_INTENSITY, config.warmthIntensity)
            }
            context.sendBroadcast(intent)
        }
    }
}
