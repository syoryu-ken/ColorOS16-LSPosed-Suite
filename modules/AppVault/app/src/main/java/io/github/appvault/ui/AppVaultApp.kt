package io.github.appvault.ui

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import io.github.appvault.BuildConfig
import io.github.appvault.data.AppVaultRepository
import io.github.appvault.model.PrefKeys
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot of live LSPosed API 102 service binding and scope status.
 */
data class XposedServiceState(
    val connected: Boolean = false,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val frameworkVersionCode: Long = 0L,
    val apiVersion: Int = 0,
    val scope: List<String> = emptyList(),
    val runningTargets: List<HookedTarget> = emptyList(),
    val remoteSynced: Boolean = false,
    val lastError: String? = null
) {
    val hasSystemScope: Boolean
        get() = scope.any { it == "system" || it == "android" }

    val hasSystemUiScope: Boolean
        get() = scope.any { it == "com.android.systemui" }

    val missingScopes: List<String>
        get() = buildList {
            if (!hasSystemScope) add("system")
            if (!hasSystemUiScope) add("com.android.systemui")
        }

    val isScopeComplete: Boolean
        get() = connected && missingScopes.isEmpty()
}

/**
 * Application entry point for AppVault.
 *
 * Strictly complies with LSPosed API 102:
 * - Calls [XposedServiceHelper.registerListener] **once** in [onCreate].
 * - Retains a **strong reference** to [serviceListener] for process lifetime.
 */
class AppVaultApp : Application() {

    companion object {
        private const val TAG = "AppVaultApp"
        val REQUIRED_SCOPES: List<String> = listOf("system", "com.android.systemui")
    }

    lateinit var repository: AppVaultRepository
        private set

    @Volatile
    private var xposedService: XposedService? = null

    private val _serviceState = MutableStateFlow(XposedServiceState())
    val serviceState: StateFlow<XposedServiceState> = _serviceState.asStateFlow()

    // Strong reference retained on Application instance so listener is never GC'd.
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            xposedService = service
            var synced = false
            var syncError: String? = null
            try {
                val remotePrefs = service.getRemotePreferences(PrefKeys.PREF_GROUP)
                repository.attachRemotePreferences(remotePrefs)
                synced = true
            } catch (t: Throwable) {
                syncError = t.message ?: t.javaClass.simpleName
                Log.w(TAG, "Failed to attach RemotePreferences: $syncError", t)
            }
            updateStateFromService(service, remoteSynced = synced, lastError = syncError)
        }

        override fun onServiceDied(service: XposedService) {
            if (xposedService === service) {
                xposedService = null
            }
            repository.detachRemotePreferences()
            _serviceState.value = XposedServiceState(
                connected = false,
                lastError = "XposedService disconnected"
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        val localConfigPrefs = getSharedPreferences(PrefKeys.PREF_GROUP, Context.MODE_PRIVATE)
        val localUiPrefs = getSharedPreferences(PrefKeys.LOCAL_UI_PREFS, Context.MODE_PRIVATE)
        repository = AppVaultRepository(localConfigPrefs, localUiPrefs)

        // Single registration in Application.onCreate() per LSPosed API 102 contract.
        runCatching {
            XposedServiceHelper.registerListener(serviceListener)
        }.onFailure { t ->
            Log.w(TAG, "XposedServiceHelper.registerListener failed: ${t.message}")
        }
    }

    fun refreshServiceState() {
        val service = xposedService ?: return
        updateStateFromService(
            service = service,
            remoteSynced = repository.isRemoteAttached,
            lastError = _serviceState.value.lastError
        )
    }

    fun requestMissingScope(onComplete: (approved: Boolean, message: String) -> Unit) {
        val service = xposedService
        if (service == null) {
            onComplete(false, "未连接到 LSPosed 服务")
            return
        }
        val missing = _serviceState.value.missingScopes
        if (missing.isEmpty()) {
            onComplete(true, "作用域已完整")
            return
        }
        try {
            service.requestScope(missing, object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    refreshServiceState()
                    onComplete(true, "已批准作用域: ${approved.joinToString(", ")}")
                }

                override fun onScopeRequestFailed(message: String) {
                    refreshServiceState()
                    onComplete(false, "作用域申请失败: $message")
                }
            })
        } catch (t: Throwable) {
            onComplete(false, "作用域申请异常: ${t.message}")
        }
    }

    fun buildDiagnosticsReport(): String {
        refreshServiceState()
        val st = _serviceState.value
        val cfg = repository.currentConfig
        return buildString {
            appendLine("=== AppVault 诊断报告 ===")
            appendLine("App 版本: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
            appendLine("LSPosed 连接: ${if (st.connected) "已连接" else "未连接"}")
            if (st.connected) {
                appendLine("框架: ${st.frameworkName} ${st.frameworkVersion} (${st.frameworkVersionCode})")
                appendLine("libxposed API: ${st.apiVersion}")
                appendLine("RemotePreferences(${PrefKeys.PREF_GROUP}): ${if (st.remoteSynced) "已同步 (v${repository.currentConfigVersion()})" else "未同步"}")
                appendLine("已激活作用域: ${if (st.scope.isEmpty()) "(空)" else st.scope.joinToString(", ")}")
                appendLine("缺失作用域: ${if (st.missingScopes.isEmpty()) "无" else st.missingScopes.joinToString(", ")}")
                appendLine("运行中目标进程 (${st.runningTargets.size}):")
                if (st.runningTargets.isEmpty()) {
                    appendLine("  (暂无活动目标；修改作用域后请重启系统界面或重启设备)")
                } else {
                    for (t in st.runningTargets) {
                        appendLine("  - ${t.processName} (pid=${t.pid}, uid=${t.uid}, state=${t.state})")
                    }
                }
            }
            if (!st.lastError.isNullOrBlank()) {
                appendLine("最近状态备注: ${st.lastError}")
            }
            appendLine()
            appendLine("=== 当前规则配置 ===")
            appendLine("全局总开关: ${cfg.globalEnabled}")
            appendLine("最近任务隐私保护: ${cfg.recentsPrivacyEnabled} (模式=${cfg.recentsPrivacyMode.key}, 应用数=${cfg.recentsProtectedCount})")
            appendLine("分应用保持常亮: ${cfg.keepAwakeEnabled} (应用数=${cfg.keepAwakeCount})")
            appendLine("高刷解锁: ${cfg.refreshRateEnabled} (全应用120Hz=${cfg.global120HzAllApps}, 默认=${cfg.defaultTargetHz}Hz, 单独配置=${cfg.highRefreshCount})")
            appendLine("详细 Hook 日志: ${cfg.verboseLog}")
            appendLine("日志过滤命令: adb logcat -s AppVault AppVaultModule")
        }
    }

    private fun updateStateFromService(
        service: XposedService,
        remoteSynced: Boolean,
        lastError: String?
    ) {
        val scope = runCatching { service.scope }.getOrDefault(emptyList())
        val targets = runCatching { service.runningTargets }.getOrDefault(emptyList())
        val name = runCatching { service.frameworkName }.getOrDefault("LSPosed")
        val version = runCatching { service.frameworkVersion }.getOrDefault("")
        val versionCode = runCatching { service.frameworkVersionCode }.getOrDefault(0L)
        val apiVersion = runCatching { service.apiVersion }.getOrDefault(XposedService.API_102)

        _serviceState.value = XposedServiceState(
            connected = true,
            frameworkName = name,
            frameworkVersion = version,
            frameworkVersionCode = versionCode,
            apiVersion = apiVersion,
            scope = scope,
            runningTargets = targets,
            remoteSynced = remoteSynced,
            lastError = lastError
        )
    }
}
