package io.github.autoclean.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import io.github.autoclean.model.AutoCleanConfig
import io.github.autoclean.model.CustomFilterRule
import io.github.autoclean.model.EngineStatus
import io.github.autoclean.model.NotificationHistoryJournal
import io.github.autoclean.model.NotificationHistoryRecord
import io.github.autoclean.model.PrefKeys
import io.github.autoclean.model.SystemPaths
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit

data class TargetProcessInfo(
    val processName: String,
    val pid: Int,
    val state: String
)

data class ServiceConnectionState(
    val isBound: Boolean = false,
    val apiVersion: Int = 0,
    val frameworkName: String = "",
    val frameworkVersion: String = "",
    val frameworkVersionCode: Long = 0L,
    val scopes: List<String> = emptyList(),
    val runningTargets: List<TargetProcessInfo> = emptyList()
) {
    fun hasRequiredScopes(): Boolean {
        val hasSystem = scopes.any { it == "system" || it == "android" }
        val hasSystemUi = scopes.any { it == "com.android.systemui" }
        return hasSystem && hasSystemUi
    }
}

enum class BlackboxReadSource {
    DIRECT,
    ROOT,
    UNAVAILABLE
}

data class SystemBlackboxSnapshot(
    val source: BlackboxReadSource,
    val status: EngineStatus?,
    val historyNewestFirst: List<NotificationHistoryRecord>,
    val engineLogTail: String,
    val diagnosticNote: String = ""
)

data class InstalledAppItem(
    val label: String,
    val packageName: String
)

class AutoCleanRepository(private val appContext: Context) {

    interface StateObserver {
        fun onConfigChanged(config: AutoCleanConfig)
        fun onServiceStateChanged(state: ServiceConnectionState)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val localPrefs: SharedPreferences =
        appContext.getSharedPreferences(PrefKeys.PREF_GROUP, Context.MODE_PRIVATE)

    @Volatile
    private var xposedService: XposedService? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    var currentConfig: AutoCleanConfig = readConfigFromPrefs(localPrefs)
        private set

    @Volatile
    var serviceState: ServiceConnectionState = ServiceConnectionState()
        private set

    private val observers = CopyOnWriteArraySet<StateObserver>()
    private val pendingScopeListeners = CopyOnWriteArraySet<XposedService.OnScopeEventListener>()
    private val appLabelCache = ConcurrentHashMap<String, String>()

    fun addObserver(observer: StateObserver) {
        observers.add(observer)
        observer.onConfigChanged(currentConfig)
        observer.onServiceStateChanged(serviceState)
    }

    fun removeObserver(observer: StateObserver) {
        observers.remove(observer)
    }

    fun onServiceBound(service: XposedService) {
        xposedService = service
        val rPrefs = runCatching { service.getRemotePreferences(PrefKeys.PREF_GROUP) }.getOrNull()
        remotePrefs = rPrefs

        if (rPrefs != null) {
            val hasRemoteState = rPrefs.contains(PrefKeys.MASTER_ENABLED) ||
                rPrefs.contains(PrefKeys.CUSTOM_RULES_JSON)
            if (hasRemoteState) {
                val loaded = readConfigFromPrefs(rPrefs)
                currentConfig = loaded
                writeConfigToPrefs(localPrefs, loaded)
            } else {
                // First bind: push local defaults/configuration to RemotePreferences
                writeConfigToPrefs(rPrefs, currentConfig)
            }
        }

        val state = queryServiceState(service)
        serviceState = state
        notifyConfigChanged(currentConfig)
        notifyServiceStateChanged(state)
    }

    fun onServiceDied(service: XposedService) {
        if (xposedService === service) {
            xposedService = null
            remotePrefs = null
            val disconnected = ServiceConnectionState(isBound = false)
            serviceState = disconnected
            notifyServiceStateChanged(disconnected)
        }
    }

    fun refreshServiceState(): ServiceConnectionState {
        val svc = xposedService ?: return ServiceConnectionState(isBound = false)
        val state = queryServiceState(svc)
        serviceState = state
        notifyServiceStateChanged(state)
        return state
    }

    private fun queryServiceState(service: XposedService): ServiceConnectionState {
        val apiVer = runCatching { service.apiVersion }.getOrDefault(0)
        val fwName = runCatching { service.frameworkName.orEmpty() }.getOrDefault("")
        val fwVer = runCatching { service.frameworkVersion.orEmpty() }.getOrDefault("")
        val fwCode = runCatching { service.frameworkVersionCode }.getOrDefault(0L)
        val scopes = runCatching { service.scope.orEmpty() }.getOrDefault(emptyList())
        val targets = if (apiVer >= XposedService.API_102) {
            runCatching {
                service.runningTargets.orEmpty().map { t ->
                    TargetProcessInfo(
                        processName = t.processName.orEmpty(),
                        pid = t.pid,
                        state = t.state?.name ?: "UNKNOWN"
                    )
                }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return ServiceConnectionState(
            isBound = true,
            apiVersion = apiVer,
            frameworkName = fwName,
            frameworkVersion = fwVer,
            frameworkVersionCode = fwCode,
            scopes = scopes,
            runningTargets = targets
        )
    }

    fun requestRecommendedScopes(onResult: (Boolean, String) -> Unit) {
        val svc = xposedService
        if (svc == null) {
            onResult(false, "XposedService 尚未绑定")
            return
        }
        val listener = object : XposedService.OnScopeEventListener {
            override fun onScopeRequestApproved(approved: MutableList<String>) {
                pendingScopeListeners.remove(this)
                refreshServiceState()
                mainHandler.post {
                    onResult(true, "已授权作用域：${approved.joinToString(", ")}")
                }
            }

            override fun onScopeRequestFailed(message: String) {
                pendingScopeListeners.remove(this)
                mainHandler.post {
                    onResult(false, message.ifBlank { "作用域申请被拒绝" })
                }
            }
        }
        pendingScopeListeners.add(listener)
        runCatching {
            svc.requestScope(listOf("system", "com.android.systemui"), listener)
        }.onFailure { err ->
            pendingScopeListeners.remove(listener)
            onResult(false, err.message ?: "请求作用域失败")
        }
    }

    @Synchronized
    fun updateConfig(transform: (AutoCleanConfig) -> AutoCleanConfig): AutoCleanConfig {
        val updated = transform(currentConfig)
        currentConfig = updated
        writeConfigToPrefs(localPrefs, updated)
        remotePrefs?.let { writeConfigToPrefs(it, updated) }
        notifyConfigChanged(updated)
        return updated
    }

    fun saveCustomRule(rule: CustomFilterRule): AutoCleanConfig {
        return updateConfig { cfg ->
            val list = cfg.customRules.toMutableList()
            val idx = list.indexOfFirst { it.id == rule.id }
            if (idx >= 0) {
                list[idx] = rule
            } else {
                list.add(0, rule)
            }
            cfg.copy(customRules = list)
        }
    }

    fun deleteCustomRule(ruleId: String): AutoCleanConfig {
        return updateConfig { cfg ->
            cfg.copy(customRules = cfg.customRules.filterNot { it.id == ruleId })
        }
    }

    fun toggleCustomRule(ruleId: String, enabled: Boolean): AutoCleanConfig {
        return updateConfig { cfg ->
            cfg.copy(
                customRules = cfg.customRules.map {
                    if (it.id == ruleId) it.copy(enabled = enabled) else it
                }
            )
        }
    }

    fun importPresetTemplates(): Int {
        var addedCount = 0
        updateConfig { cfg ->
            val existingIds = cfg.customRules.map { it.id }.toSet()
            val existingPatterns = cfg.customRules.map { it.pattern }.toSet()
            val toAdd = CustomFilterRule.presetTemplates().filter {
                it.id !in existingIds && it.pattern !in existingPatterns
            }
            addedCount = toAdd.size
            if (toAdd.isEmpty()) cfg else cfg.copy(customRules = cfg.customRules + toAdd)
        }
        return addedCount
    }

    suspend fun clearBlackboxHistory(): Boolean = withContext(Dispatchers.IO) {
        val rPrefs = remotePrefs
        if (rPrefs != null) {
            runCatching {
                rPrefs.edit()
                    .putString(PrefKeys.CMD_ACTION, PrefKeys.ACTION_CLEAR_HISTORY)
                    .putLong(PrefKeys.CMD_SEQ, System.currentTimeMillis())
                    .apply()
            }.isSuccess
        } else {
            // Fallback when XposedService is not bound: try truncating file via root if accessible
            runRootShell(": > '${SystemPaths.HISTORY_FILE}' 2>/dev/null") != null
        }
    }

    suspend fun readBlackboxSnapshot(): SystemBlackboxSnapshot = withContext(Dispatchers.IO) {
        // 1. Try direct filesystem read first (zero process overhead if readable)
        val statusFile = File(SystemPaths.STATUS_FILE)
        val historyFile = File(SystemPaths.HISTORY_FILE)
        val logFile = File(SystemPaths.LOG_FILE)

        val canDirectRead = statusFile.canRead() || historyFile.canRead() || logFile.canRead()
        if (canDirectRead) {
            val statusRaw = runCatching { if (statusFile.canRead()) statusFile.readText(Charsets.UTF_8) else "" }.getOrDefault("")
            val historyRaw = runCatching { if (historyFile.canRead()) historyFile.readText(Charsets.UTF_8) else "" }.getOrDefault("")
            val logRaw = runCatching {
                if (logFile.canRead()) {
                    logFile.readLines(Charsets.UTF_8).takeLast(120).joinToString("\n")
                } else ""
            }.getOrDefault("")
            return@withContext SystemBlackboxSnapshot(
                source = BlackboxReadSource.DIRECT,
                status = EngineStatus.fromJsonString(statusRaw),
                historyNewestFirst = NotificationHistoryJournal.parseJsonLines(
                    historyRaw,
                    NotificationHistoryJournal.DEFAULT_MAX_ENTRIES
                ).asReversed(),
                engineLogTail = logRaw
            )
        }

        // 2. Fallback: single batched root read for /data/system/users/0/autoclean/*
        val mStatus = "__AUTOCLEAN_STATUS__"
        val mHistory = "__AUTOCLEAN_HISTORY__"
        val mLog = "__AUTOCLEAN_LOG__"
        val mEnd = "__AUTOCLEAN_END__"
        val cmd = buildString {
            append("echo '$mStatus'; ")
            append("cat '${SystemPaths.STATUS_FILE}' 2>/dev/null; ")
            append("echo ''; echo '$mHistory'; ")
            append("cat '${SystemPaths.HISTORY_FILE}' 2>/dev/null; ")
            append("echo ''; echo '$mLog'; ")
            append("tail -n 120 '${SystemPaths.LOG_FILE}' 2>/dev/null; ")
            append("echo ''; echo '$mEnd'")
        }
        val output = runRootShell(cmd)
        if (output != null && output.contains(mStatus)) {
            val statusRaw = extractSection(output, mStatus, mHistory).trim()
            val historyRaw = extractSection(output, mHistory, mLog)
            val logRaw = extractSection(output, mLog, mEnd).trim()
            return@withContext SystemBlackboxSnapshot(
                source = BlackboxReadSource.ROOT,
                status = EngineStatus.fromJsonString(statusRaw),
                historyNewestFirst = NotificationHistoryJournal.parseJsonLines(
                    historyRaw,
                    NotificationHistoryJournal.DEFAULT_MAX_ENTRIES
                ).asReversed(),
                engineLogTail = logRaw
            )
        }

        SystemBlackboxSnapshot(
            source = BlackboxReadSource.UNAVAILABLE,
            status = null,
            historyNewestFirst = emptyList(),
            engineLogTail = "",
            diagnosticNote = "无法直接读取 ${SystemPaths.AUTOCLEAN_DIR}（需授予 Root 权限，且确认模块已在 LSPosed 勾选 system 作用域并重启）"
        )
    }

    fun resolveAppLabel(packageName: String): String {
        if (packageName.isBlank()) return "未知应用"
        appLabelCache[packageName]?.let { return it }

        val resolved = when (packageName) {
            "android", "system" -> "Android 系统"
            "com.android.systemui" -> "系统界面 (SystemUI)"
            "com.oplus.ota", "com.coloros.ota", "com.oppo.ota" -> "系统更新 (OTA)"
            else -> runCatching {
                val pm = appContext.packageManager
                val ai = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(ai)?.toString()?.trim().orEmpty()
            }.getOrDefault("").ifBlank { packageName }
        }
        appLabelCache[packageName] = resolved
        return resolved
    }

    suspend fun loadLaunchableApps(): List<InstalledAppItem> = withContext(Dispatchers.IO) {
        val pm = appContext.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val seen = LinkedHashMap<String, InstalledAppItem>()
        runCatching {
            val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == appContext.packageName || seen.containsKey(pkg)) continue
                val label = runCatching { info.loadLabel(pm)?.toString()?.trim().orEmpty() }
                    .getOrDefault("")
                    .ifBlank { pkg }
                appLabelCache[pkg] = label
                seen[pkg] = InstalledAppItem(label = label, packageName = pkg)
            }
        }
        seen.values.sortedBy { it.label.lowercase() }
    }

    private fun readConfigFromPrefs(prefs: SharedPreferences): AutoCleanConfig {
        return AutoCleanConfig(
            masterEnabled = prefs.getBoolean(PrefKeys.MASTER_ENABLED, true),
            historyEnabled = prefs.getBoolean(PrefKeys.HISTORY_ENABLED, true),
            hideUsbDebugging = prefs.getBoolean(PrefKeys.NAG_USB_DEBUGGING, true),
            hideImeSwitcher = prefs.getBoolean(PrefKeys.NAG_IME_SWITCHER, true),
            hideVpnActive = prefs.getBoolean(PrefKeys.NAG_VPN_ACTIVE, false),
            hideBackgroundOverlay = prefs.getBoolean(PrefKeys.NAG_BACKGROUND_OVERLAY, true),
            hideSystemUpdate = prefs.getBoolean(PrefKeys.NAG_SYSTEM_UPDATE, true),
            customRules = CustomFilterRule.listFromJson(prefs.getString(PrefKeys.CUSTOM_RULES_JSON, ""))
        )
    }

    private fun writeConfigToPrefs(prefs: SharedPreferences, config: AutoCleanConfig) {
        runCatching {
            prefs.edit()
                .putBoolean(PrefKeys.MASTER_ENABLED, config.masterEnabled)
                .putBoolean(PrefKeys.HISTORY_ENABLED, config.historyEnabled)
                .putBoolean(PrefKeys.NAG_USB_DEBUGGING, config.hideUsbDebugging)
                .putBoolean(PrefKeys.NAG_IME_SWITCHER, config.hideImeSwitcher)
                .putBoolean(PrefKeys.NAG_VPN_ACTIVE, config.hideVpnActive)
                .putBoolean(PrefKeys.NAG_BACKGROUND_OVERLAY, config.hideBackgroundOverlay)
                .putBoolean(PrefKeys.NAG_SYSTEM_UPDATE, config.hideSystemUpdate)
                .putString(PrefKeys.CUSTOM_RULES_JSON, CustomFilterRule.listToJson(config.customRules))
                .apply()
        }
    }

    private fun runRootShell(command: String): String? {
        var process: Process? = null
        return try {
            process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(false)
                .start()
            val outBuffer = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val chunk = CharArray(4096)
                        while (true) {
                            val n = reader.read(chunk)
                            if (n <= 0) break
                            outBuffer.append(chunk, 0, n)
                        }
                    }
                }
            }
            readerThread.start()
            val finished = process.waitFor(4, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return null
            }
            readerThread.join(1000L)
            if (process.exitValue() == 0) outBuffer.toString() else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { process?.destroy() }
        }
    }

    private fun extractSection(full: String, startMarker: String, endMarker: String): String {
        val startIdx = full.indexOf(startMarker)
        if (startIdx < 0) return ""
        val contentStart = startIdx + startMarker.length
        val endIdx = full.indexOf(endMarker, contentStart)
        return if (endIdx >= contentStart) {
            full.substring(contentStart, endIdx)
        } else {
            full.substring(contentStart)
        }
    }

    private fun notifyConfigChanged(config: AutoCleanConfig) {
        mainHandler.post {
            for (obs in observers) {
                obs.onConfigChanged(config)
            }
        }
    }

    private fun notifyServiceStateChanged(state: ServiceConnectionState) {
        mainHandler.post {
            for (obs in observers) {
                obs.onServiceStateChanged(state)
            }
        }
    }
}
