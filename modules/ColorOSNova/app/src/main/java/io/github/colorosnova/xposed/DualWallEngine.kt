package io.github.colorosnova.xposed

import android.app.UiModeManager
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.colorosnova.model.dualwall.ColorOsSettings
import io.github.colorosnova.model.dualwall.DualWallArgParser
import io.github.colorosnova.model.dualwall.DualWallPrefKeys
import io.github.colorosnova.model.dualwall.EngineState
import io.github.colorosnova.model.dualwall.SlotConfig
import io.github.colorosnova.model.dualwall.SlotResolver
import io.github.colorosnova.model.dualwall.SlotType
import io.github.colorosnova.model.dualwall.SystemPaths
import io.github.colorosnova.model.dualwall.ThemeMode
import io.github.colorosnova.model.dualwall.WallpaperSlot
import io.github.colorosnova.model.dualwall.WallpaperTarget
import io.github.colorosnova.model.dualwall.WmsEventArgs
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.lang.reflect.InvocationTargetException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Core system_server engine for ColorOSNova DualWall (明暗双壁纸).
 */
internal class DualWallEngine(private val xposed: XposedInterface) {

    companion object {
        private const val FEATURE = "DualWall"
        private const val MAX_LOG_BYTES = 128 * 1024L
        private const val DEBOUNCE_MODE_SWITCH_MS = 160L
        private const val DEBOUNCE_CAPTURE_MS = 850L
        private const val POST_SWITCH_SUPPRESS_MS = 5000L

        private const val PHASE_ACTIVITY_MANAGER_READY = 550
        private const val PHASE_BOOT_COMPLETED = 1000
    }

    private val workerThread = HandlerThread("NovaDualWallWorker").apply { start() }
    private val worker = Handler(workerThread.looper)

    @Volatile
    private var systemContext: Context? = null

    @Volatile
    private var wmsInstance: Any? = null

    @Volatile
    private var uiModeInstance: Any? = null

    @Volatile
    private var latestUiModeSnapshot: Int = -1

    private val initialized = AtomicBoolean(false)
    private val bootSyncDone = AtomicBoolean(false)
    private val isSelfSwitching = AtomicBoolean(false)
    private val suppressCaptureUntil = AtomicLong(0L)

    private val installedHooks = CopyOnWriteArrayList<String>()

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    // Mandatory strong reference for RemotePreferences WeakHashMap listener registry.
    private val prefChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        worker.post { onRemotePrefChanged(key) }
    }

    private var state: EngineState = EngineState()
    // Preserved pre-boot snapshot so ensureInitialized() never clobbers APPLY_ON_BOOT comparison
    private var hadPersistedStateBeforeBoot: Boolean = false
    private var persistedDarkModeBeforeBoot: Boolean = false

    private var lastAppliedDarkMode: Boolean? = null
    private var lastHandledCmdSeq: Long = 0L
    private var lastHomeSignature: String = ""
    private var lastLockSignature: String = ""

    private var pendingModeCheck: Runnable? = null
    private var pendingCaptureCheck: Runnable? = null
    private var pendingCaptureHintWhich: Int = 0
    private var pendingCaptureReason: String = ""

    // Accessed exclusively on the single-threaded NovaDualWallWorker HandlerThread.
    private val logDateFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun recordHookInstalled(name: String) {
        if (!installedHooks.contains(name)) {
            installedHooks.add(name)
        }
    }

    fun recordUiModeSnapshot(uiMode: Int) {
        if (uiMode > 0) {
            latestUiModeSnapshot = uiMode
        }
    }

    fun parseWmsArgs(methodName: String, args: List<Any?>): WmsEventArgs =
        DualWallArgParser.parseWmsCallArgs(methodName, args)

    fun onWallpaperServiceCreated(wms: Any, context: Context?) {
        wmsInstance = wms
        if (context != null && systemContext == null) {
            systemContext = context
        }
        logInfo("WallpaperManagerService captured (ctx=${context != null})")
    }

    fun onUiModeServiceCreated(uims: Any, context: Context?) {
        uiModeInstance = uims
        if (context != null && systemContext == null) {
            systemContext = context
        }
        logInfo("UiModeManagerService captured (ctx=${context != null})")
    }

    fun onBootPhase(phase: Int, context: Context?) {
        if (context != null && systemContext == null) {
            systemContext = context
        }
        if (phase >= PHASE_ACTIVITY_MANAGER_READY) {
            ensureInitialized()
        }
        if (phase >= PHASE_BOOT_COMPLETED) {
            worker.postDelayed({ performBootSync("PHASE_BOOT_COMPLETED") }, 1500L)
        }
    }

    fun onWallpaperServiceSystemReady(wms: Any) {
        wmsInstance = wms
        if (systemContext == null) {
            val ctx = NovaReflectionUtil.getFieldValue(wms, "mContext") as? Context
            if (ctx != null) systemContext = ctx
        }
        ensureInitialized()
    }

    fun onNightModeSignal(source: String, hintIsDark: Boolean? = null) {
        if (!initialized.get()) {
            ensureInitialized()
        }
        worker.post {
            pendingModeCheck?.let { worker.removeCallbacks(it) }
            val task = Runnable { handleNightModeCheck(source, hintIsDark) }
            pendingModeCheck = task
            worker.postDelayed(task, DEBOUNCE_MODE_SWITCH_MS)
        }
    }

    /**
     * Records a wallpaper write-in-progress hint (e.g. WMS.setWallpaper returning a PFD)
     * without prematurely firing the short auto-capture timer before bytes finish flushing.
     */
    fun onWallpaperWriteHint(source: String, whichHint: Int = 0, userId: Int = 0) {
        if (userId != 0) return
        if (isSelfSwitching.get()) return
        if (SystemClock.elapsedRealtime() < suppressCaptureUntil.get()) return
        if (!initialized.get()) return

        worker.post {
            if (isSelfSwitching.get() || SystemClock.elapsedRealtime() < suppressCaptureUntil.get()) {
                return@post
            }
            if (whichHint != 0) {
                pendingCaptureHintWhich = pendingCaptureHintWhich or whichHint
            }
            if (pendingCaptureReason.isEmpty()) {
                pendingCaptureReason = source
            }
        }
    }

    fun onExternalWallpaperEvent(source: String, whichHint: Int = 0, userId: Int = 0) {
        if (userId != 0) return
        if (isSelfSwitching.get()) return
        if (SystemClock.elapsedRealtime() < suppressCaptureUntil.get()) return
        if (!initialized.get()) return

        worker.post {
            if (isSelfSwitching.get() || SystemClock.elapsedRealtime() < suppressCaptureUntil.get()) {
                return@post
            }
            pendingCaptureHintWhich = pendingCaptureHintWhich or whichHint
            pendingCaptureReason = source
            pendingCaptureCheck?.let { worker.removeCallbacks(it) }
            val task = Runnable { handleAutoCapture() }
            pendingCaptureCheck = task
            worker.postDelayed(task, DEBOUNCE_CAPTURE_MS)
        }
    }

    private fun attachRemotePreferencesIfNeeded() {
        if (remotePrefs != null) return
        try {
            val prefs = xposed.getRemotePreferences(DualWallPrefKeys.PREF_GROUP)
            remotePrefs = prefs
            lastHandledCmdSeq = prefs.getLong(DualWallPrefKeys.CMD_SEQ, 0L)
            prefs.registerOnSharedPreferenceChangeListener(prefChangeListener)
            logInfo(
                "RemotePreferences(${DualWallPrefKeys.PREF_GROUP}) attached " +
                    "(enabled=${isEnabled()}, autoCapture=${isAutoCaptureEnabled()})"
            )
        } catch (t: Throwable) {
            logError("Failed to attach RemotePreferences", t)
        }
    }

    private fun ensureInitialized() {
        val ctx = systemContext ?: return
        if (!initialized.compareAndSet(false, true)) return

        worker.post {
            try {
                ensureNovaDir()
                val loadedState = loadStateFile()
                state = loadedState
                // Snapshot pre-boot state BEFORE updating state.activeDarkMode / engineReady
                hadPersistedStateBeforeBoot = loadedState.lastSwitchTime > 0L || loadedState.engineReady
                persistedDarkModeBeforeBoot = loadedState.activeDarkMode

                logInfo(
                    "Initializing DualWall engine on ${xposed.getFrameworkName()} " +
                        "${xposed.getFrameworkVersion()} (API ${xposed.getApiVersion()})"
                )

                attachRemotePreferencesIfNeeded()

                registerSystemReceivers(ctx)
                registerNightModeObserver(ctx)

                val darkNow = queryCurrentDarkMode(null)
                lastAppliedDarkMode = darkNow
                refreshCurrentBaselines()

                state = state.copy(
                    engineReady = true,
                    activeDarkMode = darkNow,
                    frameworkInfo = "${xposed.getFrameworkName()} ${xposed.getFrameworkVersion()} (API ${xposed.getApiVersion()})",
                    hooksInstalled = installedHooks.toList()
                )
                saveStateFile()
                logInfo(
                    "Engine ready: darkMode=$darkNow (preBootDark=$persistedDarkModeBeforeBoot, " +
                        "hadPreBoot=$hadPersistedStateBeforeBoot), hooks=${installedHooks.size}"
                )
            } catch (t: Throwable) {
                logError("Engine init failed", t)
                initialized.set(false)
            }
        }
    }

    private fun registerSystemReceivers(ctx: Context) {
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
                addAction(Intent.ACTION_WALLPAPER_CHANGED)
                addAction(Intent.ACTION_USER_UNLOCKED)
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_CONFIGURATION_CHANGED -> onNightModeSignal("ACTION_CONFIGURATION_CHANGED", null)
                        Intent.ACTION_WALLPAPER_CHANGED -> onExternalWallpaperEvent(
                            "ACTION_WALLPAPER_CHANGED",
                            WallpaperTarget.HOME.flag,
                            userId = 0
                        )
                        Intent.ACTION_USER_UNLOCKED -> worker.postDelayed(
                            { performBootSync("ACTION_USER_UNLOCKED") },
                            1200L
                        )
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, filter, null, worker, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(receiver, filter, null, worker)
            }
            logInfo("Registered system BroadcastReceiver")
        } catch (t: Throwable) {
            logError("Failed to register BroadcastReceiver", t)
        }
    }

    private fun registerNightModeObserver(ctx: Context) {
        try {
            val uri = Settings.Secure.getUriFor("ui_night_mode")
            ctx.contentResolver.registerContentObserver(
                uri,
                false,
                object : ContentObserver(worker) {
                    override fun onChange(selfChange: Boolean) {
                        onNightModeSignal("Settings.ui_night_mode", null)
                    }
                }
            )
            logInfo("Registered ui_night_mode ContentObserver")
        } catch (t: Throwable) {
            logError("Failed to register ui_night_mode observer", t)
        }
    }

    private fun isPrimaryUserUnlocked(ctx: Context?): Boolean {
        if (ctx == null) return true
        return runCatching {
            val um = ctx.getSystemService(UserManager::class.java)
            um?.isUserUnlocked ?: true
        }.getOrDefault(true)
    }

    private fun performBootSync(reason: String) {
        // Avoid consuming bootSyncDone during Direct Boot (BFU) before User 0 unlocks
        if (reason != "ACTION_USER_UNLOCKED" && !isPrimaryUserUnlocked(systemContext)) {
            logInfo("Boot sync deferred ($reason): waiting for User 0 unlock (BFU)")
            return
        }
        if (!bootSyncDone.compareAndSet(false, true)) return

        attachRemotePreferencesIfNeeded()
        val darkNow = queryCurrentDarkMode(null)
        lastAppliedDarkMode = darkNow
        refreshCurrentBaselines()
        state = state.copy(activeDarkMode = darkNow, hooksInstalled = installedHooks.toList())
        saveStateFile()

        if (!isEnabled() || !isApplyOnBootEnabled()) {
            logInfo("Boot sync skipped ($reason): enabled=${isEnabled()}, applyOnBoot=${isApplyOnBootEnabled()}")
            reconcileColorOsDarkDim(ThemeMode.fromDark(darkNow))
            saveStateFile()
            return
        }

        val shouldApply = DualWallArgParser.shouldApplyOnBoot(
            enabled = isEnabled(),
            applyOnBoot = isApplyOnBootEnabled(),
            hadPersistedStateBeforeBoot = hadPersistedStateBeforeBoot,
            persistedDarkBeforeBoot = persistedDarkModeBeforeBoot,
            currentDarkNow = darkNow
        )
        if (!shouldApply) {
            logInfo("Boot sync: mode unchanged since pre-boot (dark=$darkNow), reconciling ColorOS dim only")
            reconcileColorOsDarkDim(ThemeMode.fromDark(darkNow))
            saveStateFile()
            return
        }
        logInfo(
            "Boot sync applying mode=${ThemeMode.fromDark(darkNow).key} ($reason, " +
                "preBootDark=$persistedDarkModeBeforeBoot, hadPreBoot=$hadPersistedStateBeforeBoot)"
        )
        applyModeWallpapers(ThemeMode.fromDark(darkNow), reason = "boot:$reason", forceApply = true)
    }

    private fun handleNightModeCheck(source: String, hintIsDark: Boolean?) {
        attachRemotePreferencesIfNeeded()
        val currentDark = queryCurrentDarkMode(hintIsDark)
        val previousDark = lastAppliedDarkMode
        if (previousDark != null && previousDark == currentDark) {
            return
        }

        logInfo("Dark mode changed: $previousDark -> $currentDark (source=$source)")
        lastAppliedDarkMode = currentDark

        if (!isEnabled()) {
            state = state.copy(activeDarkMode = currentDark)
            reconcileColorOsDarkDim(ThemeMode.fromDark(currentDark))
            saveStateFile()
            logInfo("Disabled in settings; skipping wallpaper switch")
            return
        }

        val newMode = ThemeMode.fromDark(currentDark)
        val oldMode = newMode.opposite()

        if (isAutoCaptureEnabled() && previousDark != null) {
            preserveEmptyOldSlotBeforeSwitch(oldMode, newMode, WallpaperTarget.HOME)
            preserveEmptyOldSlotBeforeSwitch(oldMode, newMode, WallpaperTarget.LOCK)
        }

        applyModeWallpapers(newMode, reason = "mode_switch:$source", forceApply = false)
    }

    private fun preserveEmptyOldSlotBeforeSwitch(
        oldMode: ThemeMode,
        newMode: ThemeMode,
        target: WallpaperTarget
    ) {
        val oldSlot = WallpaperSlot.of(oldMode, target)
        val newSlot = WallpaperSlot.of(newMode, target)
        val oldEffective = resolveEffectiveSlot(oldSlot)
        val newEffective = resolveEffectiveSlot(newSlot)
        if (!oldEffective.isConfigured() && newEffective.isConfigured()) {
            logInfo("Auto-preserving current ${target.key} into empty slot ${oldSlot.key} before switching to ${newMode.key}")
            captureCurrentWallpaperToSlot(oldSlot, sourceLabel = "切换前自动备份")
        }
    }

    private fun onRemotePrefChanged(key: String?) {
        val prefs = remotePrefs ?: return
        logInfo("RemotePref changed: key=$key")

        val cmdSeq = prefs.getLong(DualWallPrefKeys.CMD_SEQ, 0L)
        if (cmdSeq > lastHandledCmdSeq) {
            lastHandledCmdSeq = cmdSeq
            val action = prefs.getString(DualWallPrefKeys.CMD_ACTION, "") ?: ""
            val slotKey = prefs.getString(DualWallPrefKeys.CMD_SLOT, "") ?: ""
            handleUiCommand(action, slotKey)
            return
        }

        if (key == DualWallPrefKeys.ENABLED || key == DualWallPrefKeys.AUTO_DISABLE_DARK_DIM) {
            val darkNow = queryCurrentDarkMode(null)
            reconcileColorOsDarkDim(ThemeMode.fromDark(darkNow))
            saveStateFile()
            return
        }

        if (key != null && key.startsWith("slot_") && key.endsWith("_version")) {
            val slotKey = key.removePrefix("slot_").removeSuffix("_version")
            val slot = WallpaperSlot.fromKey(slotKey) ?: return
            val remoteCfg = readRemoteSlotConfig(slot)

            val existingCaptured = state.capturedSlots[slot]
            if (existingCaptured != null && remoteCfg.version > existingCaptured.version) {
                val updatedMap = state.capturedSlots.toMutableMap()
                updatedMap.remove(slot)
                File(SystemPaths.NOVA_DIR, slot.systemFileName).delete()
                state = state.copy(capturedSlots = updatedMap)
                saveStateFile()
            }

            val currentMode = ThemeMode.fromDark(queryCurrentDarkMode(null))
            if (isEnabled() && slot.mode == currentMode && remoteCfg.isConfigured()) {
                logInfo("Slot ${slot.key} updated for active mode; applying immediately")
                applySingleTarget(slot.mode, slot.target, remoteCfg, reason = "ui_slot_update")
                reconcileColorOsDarkDim(currentMode)
                saveStateFile()
            }
        }
    }

    private fun handleUiCommand(action: String, slotKey: String) {
        logInfo("Handling UI command: action=$action, slot=$slotKey")
        when (action) {
            DualWallPrefKeys.ACTION_APPLY_CURRENT -> {
                val mode = ThemeMode.fromDark(queryCurrentDarkMode(null))
                applyModeWallpapers(mode, reason = "ui_apply_current", forceApply = true)
            }
            DualWallPrefKeys.ACTION_APPLY_LIGHT -> {
                applyModeWallpapers(ThemeMode.LIGHT, reason = "ui_apply_light", forceApply = true)
            }
            DualWallPrefKeys.ACTION_APPLY_DARK -> {
                applyModeWallpapers(ThemeMode.DARK, reason = "ui_apply_dark", forceApply = true)
            }
            DualWallPrefKeys.ACTION_CAPTURE_SLOT -> {
                val slot = WallpaperSlot.fromKey(slotKey)
                if (slot != null) {
                    captureCurrentWallpaperToSlot(slot, sourceLabel = "手动捕获自当前系统")
                }
            }
            DualWallPrefKeys.ACTION_CLEAR_SLOT -> {
                val slot = WallpaperSlot.fromKey(slotKey)
                if (slot != null) {
                    clearCapturedSlot(slot)
                }
            }
            DualWallPrefKeys.ACTION_SYNC_STATUS -> {
                val darkNow = queryCurrentDarkMode(null)
                state = state.copy(
                    engineReady = true,
                    activeDarkMode = darkNow,
                    hooksInstalled = installedHooks.toList()
                )
                saveStateFile()
            }
        }
    }

    private fun handleAutoCapture() {
        val hintWhich = pendingCaptureHintWhich
        val reason = pendingCaptureReason
        pendingCaptureHintWhich = 0
        pendingCaptureReason = ""

        if (isSelfSwitching.get() || SystemClock.elapsedRealtime() < suppressCaptureUntil.get()) {
            return
        }
        if (!isEnabled() || !isAutoCaptureEnabled()) {
            refreshCurrentBaselines()
            return
        }

        val currentDark = queryCurrentDarkMode(null)
        val currentMode = ThemeMode.fromDark(currentDark)

        val homeSnap = inspectCurrentSystemWallpaper(WallpaperTarget.HOME)
        val lockSnap = inspectCurrentSystemWallpaper(WallpaperTarget.LOCK)

        val homeChanged = homeSnap != null && homeSnap.signature.isNotEmpty() && homeSnap.signature != lastHomeSignature
        val lockChanged = lockSnap != null && lockSnap.signature.isNotEmpty() && lockSnap.signature != lastLockSignature

        if (!homeChanged && !lockChanged) {
            return
        }

        logInfo(
            "External wallpaper change detected (reason=$reason, hintWhich=0x${hintWhich.toString(16)}, " +
                "mode=${currentMode.key}, homeChanged=$homeChanged, lockChanged=$lockChanged)"
        )

        var capturedAny = false
        if (homeChanged && homeSnap != null) {
            val slot = WallpaperSlot.of(currentMode, WallpaperTarget.HOME)
            val existingEffective = resolveEffectiveSlot(slot)
            if (existingEffective.isConfigured() && matchesCurrent(existingEffective, homeSnap)) {
                lastHomeSignature = homeSnap.signature
                logInfo("Skipping redundant auto-capture for ${slot.key}: already matches effective ${existingEffective.type.key}")
            } else if (saveSnapshotToCapturedSlot(slot, homeSnap, "系统原位自动捕获")) {
                lastHomeSignature = homeSnap.signature
                capturedAny = true
            }
        }

        if (lockChanged && lockSnap != null) {
            val slot = WallpaperSlot.of(currentMode, WallpaperTarget.LOCK)
            val existingEffective = resolveEffectiveSlot(slot)
            if (existingEffective.isConfigured() && matchesCurrent(existingEffective, lockSnap)) {
                lastLockSignature = lockSnap.signature
                logInfo("Skipping redundant auto-capture for ${slot.key}: already matches effective ${existingEffective.type.key}")
            } else if (saveSnapshotToCapturedSlot(slot, lockSnap, "系统原位自动捕获")) {
                lastLockSignature = lockSnap.signature
                capturedAny = true
            }
        }

        if (capturedAny) {
            state = state.copy(activeDarkMode = currentDark)
            saveStateFile()
        }
    }

    private fun applyModeWallpapers(mode: ThemeMode, reason: String, forceApply: Boolean) {
        val ctx = systemContext ?: return
        val wm = WallpaperManager.getInstance(ctx)

        val homeSlot = WallpaperSlot.of(mode, WallpaperTarget.HOME)
        val lockSlot = WallpaperSlot.of(mode, WallpaperTarget.LOCK)
        val homeCfg = resolveEffectiveSlot(homeSlot)
        val lockCfg = resolveEffectiveSlot(lockSlot)

        logInfo(
            "Applying mode=${mode.key} (reason=$reason, force=$forceApply): " +
                "home=${homeCfg.type.key}(${homeCfg.component}), lock=${lockCfg.type.key}(${lockCfg.component})"
        )

        if (!homeCfg.isConfigured() && !lockCfg.isConfigured()) {
            reconcileColorOsDarkDim(mode)
            state = state.copy(
                activeDarkMode = (mode == ThemeMode.DARK),
                lastSwitchTime = System.currentTimeMillis(),
                lastSwitchReason = "$reason (no slots configured)"
            )
            saveStateFile()
            return
        }

        isSelfSwitching.set(true)
        suppressCaptureUntil.set(SystemClock.elapsedRealtime() + 8000L)
        val token = Binder.clearCallingIdentity()
        try {
            val currentHome = inspectCurrentSystemWallpaper(WallpaperTarget.HOME)
            val currentLock = inspectCurrentSystemWallpaper(WallpaperTarget.LOCK)

            val homeNeedsApply = homeCfg.isConfigured() && (forceApply || !matchesCurrent(homeCfg, currentHome))
            val lockNeedsApply = lockCfg.isConfigured() && (forceApply || !matchesCurrent(lockCfg, currentLock))

            if (homeNeedsApply && lockNeedsApply &&
                homeCfg.type == SlotType.LIVE && lockCfg.type == SlotType.LIVE &&
                homeCfg.component == lockCfg.component
            ) {
                applyLiveWallpaperComponent(
                    wm,
                    homeCfg.component,
                    WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
                )
                restoreColorOsExtrasForSlot(ctx, homeCfg, isLock = false)
                restoreColorOsExtrasForSlot(ctx, lockCfg, isLock = true)
            } else {
                if (homeNeedsApply && !lockCfg.isConfigured() && wm.getWallpaperId(WallpaperManager.FLAG_LOCK) < 0) {
                    pinSharedLockWallpaperIfNeeded(wm, currentHome)
                }
                if (homeNeedsApply) {
                    applyConfigToTarget(ctx, wm, homeSlot, homeCfg)
                }
                if (lockNeedsApply) {
                    applyConfigToTarget(ctx, wm, lockSlot, lockCfg)
                }
            }

            reconcileColorOsDarkDim(mode)
            refreshCurrentBaselines()

            state = state.copy(
                engineReady = true,
                activeDarkMode = (mode == ThemeMode.DARK),
                lastSwitchTime = System.currentTimeMillis(),
                lastSwitchReason = reason
            )
            saveStateFile()
            logInfo("Finished applying mode=${mode.key} (homeApplied=$homeNeedsApply, lockApplied=$lockNeedsApply)")
        } catch (t: Throwable) {
            logError("Error applying wallpapers for mode=${mode.key}", t)
        } finally {
            Binder.restoreCallingIdentity(token)
            suppressCaptureUntil.set(SystemClock.elapsedRealtime() + POST_SWITCH_SUPPRESS_MS)
            isSelfSwitching.set(false)
        }
    }

    private fun applySingleTarget(
        mode: ThemeMode,
        target: WallpaperTarget,
        cfg: SlotConfig,
        reason: String
    ) {
        val ctx = systemContext ?: return
        val wm = WallpaperManager.getInstance(ctx)
        val slot = WallpaperSlot.of(mode, target)

        isSelfSwitching.set(true)
        suppressCaptureUntil.set(SystemClock.elapsedRealtime() + 8000L)
        val token = Binder.clearCallingIdentity()
        try {
            if (target == WallpaperTarget.HOME && wm.getWallpaperId(WallpaperManager.FLAG_LOCK) < 0) {
                val currentHome = inspectCurrentSystemWallpaper(WallpaperTarget.HOME)
                pinSharedLockWallpaperIfNeeded(wm, currentHome)
            }
            applyConfigToTarget(ctx, wm, slot, cfg)
            refreshCurrentBaselines()
            state = state.copy(
                lastSwitchTime = System.currentTimeMillis(),
                lastSwitchReason = reason
            )
        } catch (t: Throwable) {
            logError("Error applying single target ${slot.key}", t)
        } finally {
            Binder.restoreCallingIdentity(token)
            suppressCaptureUntil.set(SystemClock.elapsedRealtime() + POST_SWITCH_SUPPRESS_MS)
            isSelfSwitching.set(false)
        }
    }

    private fun applyConfigToTarget(
        ctx: Context,
        wm: WallpaperManager,
        slot: WallpaperSlot,
        cfg: SlotConfig
    ) {
        val isLock = (slot.target == WallpaperTarget.LOCK)
        when (cfg.type) {
            SlotType.STATIC_REMOTE -> {
                openRemoteImageStream(slot.remoteFileName)?.use { input ->
                    wm.setStream(input, null, false, slot.target.flag)
                    logInfo("Applied remote static wallpaper -> ${slot.key} (which=${slot.target.flag})")
                    reconcileColorOsExtrasForStatic(ctx, cfg, isLock = isLock, clearLockUri = isLock)
                } ?: logError("Remote file missing for ${slot.key}: ${slot.remoteFileName}")
            }
            SlotType.STATIC_SYSTEM -> {
                val file = File(SystemPaths.NOVA_DIR, slot.systemFileName)
                if (file.isFile && file.length() > 0L) {
                    FileInputStream(file).use { input ->
                        wm.setStream(input, null, false, slot.target.flag)
                        logInfo("Applied captured static wallpaper -> ${slot.key} (which=${slot.target.flag}, bytes=${file.length()})")
                    }
                    reconcileColorOsExtrasForStatic(
                        ctx,
                        cfg,
                        isLock = isLock,
                        clearLockUri = isLock && cfg.colorOsLockUri.isBlank()
                    )
                } else {
                    logError("Captured file missing for ${slot.key}: ${file.absolutePath}")
                }
            }
            SlotType.LIVE -> {
                if (cfg.component.isNotBlank()) {
                    applyLiveWallpaperComponent(wm, cfg.component, slot.target.flag)
                    restoreColorOsExtrasForSlot(ctx, cfg, isLock = isLock)
                }
            }
            SlotType.NONE -> Unit
        }
    }

    private fun applyLiveWallpaperComponent(
        wm: WallpaperManager,
        componentString: String,
        which: Int
    ) {
        val cn = ComponentName.unflattenFromString(componentString)
        if (cn == null) {
            logError("Invalid live wallpaper component: $componentString")
            return
        }

        // Preferred Android 14-16 public/system API: (ComponentName, int which)
        val setWithFlags = NovaReflectionUtil.findMethodExact(
            wm.javaClass,
            "setWallpaperComponentWithFlags",
            ComponentName::class.java,
            Int::class.javaPrimitiveType!!
        )
        if (setWithFlags != null) {
            try {
                setWithFlags.invoke(wm, cn, which)
                logInfo("Applied live wallpaper via setWallpaperComponentWithFlags($componentString, which=$which)")
                return
            } catch (t: Throwable) {
                logError("setWallpaperComponentWithFlags failed for $componentString", t)
            }
        }

        // Fallback to WMS.setWallpaperComponentChecked:
        // AOSP Android 14-16 4-arg order is (ComponentName name, String callingPackage, int userId, int which).
        val wms = wmsInstance
        if (wms != null) {
            val candidates = NovaReflectionUtil.findMethodsByName(wms.javaClass, "setWallpaperComponentChecked")
            for (m in candidates) {
                val types = m.parameterTypes
                try {
                    when {
                        types.size == 4 &&
                            types[0] == ComponentName::class.java &&
                            types[1] == String::class.java &&
                            types[2] == Int::class.javaPrimitiveType &&
                            types[3] == Int::class.javaPrimitiveType -> {
                            try {
                                m.invoke(wms, cn, "android", 0, which)
                                logInfo("Applied live wallpaper via WMS.setWallpaperComponentChecked(4-arg userId=0, which=$which)")
                                return
                            } catch (ite: InvocationTargetException) {
                                if (ite.targetException is IllegalArgumentException) {
                                    // Rare OEM-swapped signature fallback: (cn, pkg, which, userId)
                                    m.invoke(wms, cn, "android", which, 0)
                                    logInfo("Applied live wallpaper via WMS.setWallpaperComponentChecked(4-arg OEM-swapped)")
                                    return
                                }
                                throw ite
                            }
                        }
                        types.size == 3 &&
                            types[0] == ComponentName::class.java &&
                            types[1] == String::class.java &&
                            types[2] == Int::class.javaPrimitiveType -> {
                            m.invoke(wms, cn, "android", 0)
                            logInfo("Applied live wallpaper via WMS.setWallpaperComponentChecked(3-arg)")
                            return
                        }
                    }
                } catch (t: Throwable) {
                    logError("WMS.setWallpaperComponentChecked(${types.size}) failed", t)
                }
            }
        }

        val setClassic = NovaReflectionUtil.findMethodExact(
            wm.javaClass,
            "setWallpaperComponent",
            ComponentName::class.java
        )
        if (setClassic != null) {
            try {
                setClassic.invoke(wm, cn)
                logInfo("Applied live wallpaper via classic setWallpaperComponent($componentString)")
                return
            } catch (t: Throwable) {
                logError("Classic setWallpaperComponent failed for $componentString", t)
            }
        }

        logError("No compatible API succeeded to apply live wallpaper: $componentString")
    }

    private fun pinSharedLockWallpaperIfNeeded(
        wm: WallpaperManager,
        currentHome: SystemWallpaperSnapshot?
    ) {
        if (currentHome?.isLive == true && currentHome.component.isNotBlank()) {
            applyLiveWallpaperComponent(wm, currentHome.component, WallpaperManager.FLAG_LOCK)
            logInfo("Pinned shared live wallpaper (${currentHome.component}) to FLAG_LOCK before home-only update")
            return
        }
        val src = existingSystemWallpaperFile(WallpaperTarget.HOME, wm) ?: return
        try {
            FileInputStream(src).use { input ->
                wm.setStream(input, null, false, WallpaperManager.FLAG_LOCK)
            }
            logInfo("Pinned shared system wallpaper to FLAG_LOCK before home-only update")
        } catch (t: Throwable) {
            logError("Failed to pin shared lock wallpaper", t)
        }
    }

    private fun reconcileColorOsDarkDim(mode: ThemeMode) {
        val ctx = systemContext ?: return
        val cr = ctx.contentResolver
        val token = Binder.clearCallingIdentity()
        try {
            val moduleEnabled = isEnabled()
            val featureOn = isAutoDisableDarkDimEnabled()
            val darkHome = resolveEffectiveSlot(WallpaperSlot.DARK_HOME)
            val darkLock = resolveEffectiveSlot(WallpaperSlot.DARK_LOCK)
            val hasDarkCustom = darkHome.isConfigured() || darkLock.isConfigured()

            if (moduleEnabled && featureOn && mode == ThemeMode.DARK && hasDarkCustom) {
                val cur = Settings.Secure.getInt(cr, ColorOsSettings.SECURE_DARK_WALLPAPER_DIM, -1)
                if (state.savedDarkWallpaperDim < 0 && cur >= 0) {
                    state = state.copy(savedDarkWallpaperDim = cur)
                }
                if (cur != 0) {
                    Settings.Secure.putInt(cr, ColorOsSettings.SECURE_DARK_WALLPAPER_DIM, 0)
                    logInfo("ColorOS anti-double-dim: set ${ColorOsSettings.SECURE_DARK_WALLPAPER_DIM}=0 (saved=$cur)")
                }
            } else if (state.savedDarkWallpaperDim >= 0) {
                val restoreVal = state.savedDarkWallpaperDim
                Settings.Secure.putInt(cr, ColorOsSettings.SECURE_DARK_WALLPAPER_DIM, restoreVal)
                logInfo("ColorOS anti-double-dim: restored ${ColorOsSettings.SECURE_DARK_WALLPAPER_DIM}=$restoreVal")
                state = state.copy(savedDarkWallpaperDim = -1)
            }
        } catch (t: Throwable) {
            logError("Failed updating ColorOS dark wallpaper dim setting", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    /**
     * Reconciles ColorOS 16 Inspiration Theme & lock wallpaper URI when switching to a static wallpaper.
     * Clears stale Setting_Inspiration_Theme_Type (> 0 -> 0) and stale systemui_lockWallpaper so Keyguard
     * never overlays an old depth/inspiration wallpaper over the new static wallpaper.
     */
    private fun reconcileColorOsExtrasForStatic(
        ctx: Context,
        cfg: SlotConfig,
        isLock: Boolean,
        clearLockUri: Boolean
    ) {
        if (!isSyncColorOsExtrasEnabled()) return
        val cr = ctx.contentResolver
        try {
            val curInsp = Settings.Secure.getInt(cr, ColorOsSettings.SECURE_INSPIRATION_THEME_TYPE, 0)
            if (curInsp != 0) {
                Settings.Secure.putInt(cr, ColorOsSettings.SECURE_INSPIRATION_THEME_TYPE, 0)
                logInfo("ColorOS extras: reset ${ColorOsSettings.SECURE_INSPIRATION_THEME_TYPE}=0 for static wallpaper (was $curInsp)")
            }
            if (isLock) {
                if (clearLockUri) {
                    val curUri = Settings.System.getString(cr, ColorOsSettings.SYSTEM_LOCK_WALLPAPER_URI)
                    if (!curUri.isNullOrEmpty()) {
                        Settings.System.putString(cr, ColorOsSettings.SYSTEM_LOCK_WALLPAPER_URI, "")
                        logInfo("ColorOS extras: cleared stale ${ColorOsSettings.SYSTEM_LOCK_WALLPAPER_URI} for static lock wallpaper")
                    }
                } else if (cfg.colorOsLockUri.isNotBlank()) {
                    Settings.System.putString(cr, ColorOsSettings.SYSTEM_LOCK_WALLPAPER_URI, cfg.colorOsLockUri)
                }
            }
        } catch (t: Throwable) {
            logError("Failed reconciling ColorOS extras for static wallpaper", t)
        }
    }

    private fun restoreColorOsExtrasForSlot(ctx: Context, cfg: SlotConfig, isLock: Boolean) {
        if (!isSyncColorOsExtrasEnabled()) return
        val cr = ctx.contentResolver
        try {
            if (isLock && cfg.colorOsLockUri.isNotBlank()) {
                Settings.System.putString(cr, ColorOsSettings.SYSTEM_LOCK_WALLPAPER_URI, cfg.colorOsLockUri)
            }
            if (cfg.type == SlotType.LIVE && cfg.inspirationThemeType >= 0) {
                Settings.Secure.putInt(
                    cr,
                    ColorOsSettings.SECURE_INSPIRATION_THEME_TYPE,
                    cfg.inspirationThemeType
                )
            }
        } catch (t: Throwable) {
            logError("Failed restoring ColorOS extras", t)
        }
    }

    private data class SystemWallpaperSnapshot(
        val isLive: Boolean,
        val component: String,
        val sourceFile: File?,
        val sha256: String,
        val signature: String,
        val colorOsLockUri: String,
        val inspirationThemeType: Int
    )

    private fun inspectCurrentSystemWallpaper(target: WallpaperTarget): SystemWallpaperSnapshot? {
        val ctx = systemContext ?: return null
        val token = Binder.clearCallingIdentity()
        return try {
            val wm = WallpaperManager.getInstance(ctx)
            val info = getWallpaperInfoForTarget(wm, target)
            val compName = info?.component?.flattenToString() ?: ""
            val isLive = compName.isNotBlank() && !compName.contains(ColorOsSettings.IMAGE_WALLPAPER_CLASS)

            val cr = ctx.contentResolver
            val lockUri = if (target == WallpaperTarget.LOCK) {
                runCatching { Settings.System.getString(cr, ColorOsSettings.SYSTEM_LOCK_WALLPAPER_URI) ?: "" }
                    .getOrDefault("")
            } else {
                ""
            }
            val inspType = runCatching {
                Settings.Secure.getInt(cr, ColorOsSettings.SECURE_INSPIRATION_THEME_TYPE, 0)
            }.getOrDefault(0)

            if (isLive) {
                SystemWallpaperSnapshot(
                    isLive = true,
                    component = compName,
                    sourceFile = null,
                    sha256 = "",
                    signature = "live:$compName:$inspType",
                    colorOsLockUri = lockUri,
                    inspirationThemeType = inspType
                )
            } else {
                val file = existingSystemWallpaperFile(target, wm)
                val hash = if (file != null) computeSha256(file) else ""
                SystemWallpaperSnapshot(
                    isLive = false,
                    component = "",
                    sourceFile = file,
                    sha256 = hash,
                    signature = if (hash.isNotEmpty()) "static:$hash" else "",
                    colorOsLockUri = lockUri,
                    inspirationThemeType = 0
                )
            }
        } catch (t: Throwable) {
            logError("inspectCurrentSystemWallpaper(${target.key}) failed", t)
            null
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun getWallpaperInfoForTarget(wm: WallpaperManager, target: WallpaperTarget): android.app.WallpaperInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                wm.getWallpaperInfo(target.flag)
            } else {
                wm.wallpaperInfo
            }
        } catch (_: Throwable) {
            try {
                wm.wallpaperInfo
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun existingSystemWallpaperFile(target: WallpaperTarget, wm: WallpaperManager? = null): File? {
        val hasDedicatedLock = if (target == WallpaperTarget.LOCK && wm != null) {
            runCatching { wm.getWallpaperId(WallpaperManager.FLAG_LOCK) >= 0 }.getOrDefault(true)
        } else {
            target == WallpaperTarget.LOCK
        }

        val candidates = if (target == WallpaperTarget.HOME || !hasDedicatedLock) {
            listOf(SystemPaths.SYS_WALLPAPER, SystemPaths.SYS_WALLPAPER_ORIG)
        } else {
            listOf(
                SystemPaths.SYS_WALLPAPER_LOCK,
                SystemPaths.SYS_WALLPAPER_LOCK_ORIG,
                SystemPaths.SYS_WALLPAPER,
                SystemPaths.SYS_WALLPAPER_ORIG
            )
        }
        return candidates.map { File(it) }.firstOrNull { it.isFile && it.length() > 0L }
    }

    private fun isValidImageFile(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            opts.outWidth > 0 && opts.outHeight > 0
        } catch (_: Throwable) {
            false
        }
    }

    private fun captureCurrentWallpaperToSlot(slot: WallpaperSlot, sourceLabel: String) {
        val snap = inspectCurrentSystemWallpaper(slot.target)
        if (snap == null || snap.signature.isEmpty()) {
            logError("Capture failed for ${slot.key}: could not inspect current ${slot.target.key}")
            return
        }
        if (saveSnapshotToCapturedSlot(slot, snap, sourceLabel)) {
            saveStateFile()
        }
    }

    private fun saveSnapshotToCapturedSlot(
        slot: WallpaperSlot,
        snap: SystemWallpaperSnapshot,
        sourceLabel: String
    ): Boolean {
        ensureNovaDir()
        val now = System.currentTimeMillis()
        val newCfg = if (snap.isLive) {
            File(SystemPaths.NOVA_DIR, slot.systemFileName).delete()
            SlotConfig(
                type = SlotType.LIVE,
                version = now,
                component = snap.component,
                label = "$sourceLabel · 动态壁纸",
                sha256 = "",
                colorOsLockUri = snap.colorOsLockUri,
                inspirationThemeType = snap.inspirationThemeType
            )
        } else {
            val src = snap.sourceFile
            if (src == null || !src.isFile) {
                logError("No static source file found for ${slot.key}")
                return false
            }
            if (!isValidImageFile(src)) {
                logError("Skipping incomplete/corrupt wallpaper capture for ${slot.key}: ${src.absolutePath}")
                return false
            }
            val dst = File(SystemPaths.NOVA_DIR, slot.systemFileName)
            val tmp = File(SystemPaths.NOVA_DIR, "${slot.systemFileName}.tmp")
            try {
                FileInputStream(src).use { input ->
                    FileOutputStream(tmp).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
            } catch (t: Throwable) {
                logError("Failed copying wallpaper to ${dst.absolutePath}", t)
                tmp.delete()
                return false
            }
            SlotConfig(
                type = SlotType.STATIC_SYSTEM,
                version = now,
                component = "",
                label = sourceLabel,
                sha256 = snap.sha256,
                colorOsLockUri = snap.colorOsLockUri,
                inspirationThemeType = 0
            )
        }

        val updatedMap = state.capturedSlots.toMutableMap()
        updatedMap[slot] = newCfg
        state = state.copy(capturedSlots = updatedMap)
        logInfo("Captured ${slot.key}: type=${newCfg.type.key}, label=${newCfg.label}, comp=${newCfg.component}")
        return true
    }

    private fun clearCapturedSlot(slot: WallpaperSlot) {
        val updatedMap = state.capturedSlots.toMutableMap()
        updatedMap.remove(slot)
        File(SystemPaths.NOVA_DIR, slot.systemFileName).delete()
        state = state.copy(capturedSlots = updatedMap)
        saveStateFile()
        logInfo("Cleared captured slot ${slot.key}")
    }

    private fun refreshCurrentBaselines() {
        inspectCurrentSystemWallpaper(WallpaperTarget.HOME)?.let {
            if (it.signature.isNotEmpty()) lastHomeSignature = it.signature
        }
        inspectCurrentSystemWallpaper(WallpaperTarget.LOCK)?.let {
            if (it.signature.isNotEmpty()) lastLockSignature = it.signature
        }
    }

    private fun matchesCurrent(targetCfg: SlotConfig, current: SystemWallpaperSnapshot?): Boolean {
        if (current == null) return false
        return when (targetCfg.type) {
            SlotType.LIVE -> current.isLive && current.component == targetCfg.component
            SlotType.STATIC_SYSTEM -> !current.isLive && targetCfg.sha256.isNotEmpty() && current.sha256 == targetCfg.sha256
            SlotType.STATIC_REMOTE -> !current.isLive && targetCfg.sha256.isNotEmpty() && current.sha256 == targetCfg.sha256
            SlotType.NONE -> true
        }
    }

    private fun resolveEffectiveSlot(slot: WallpaperSlot): SlotConfig {
        val remote = readRemoteSlotConfig(slot)
        val captured = state.capturedSlots[slot]
        return SlotResolver.resolve(remote, captured)
    }

    private fun readRemoteSlotConfig(slot: WallpaperSlot): SlotConfig {
        val prefs = remotePrefs ?: return SlotConfig.EMPTY
        return SlotConfig(
            type = SlotType.fromKey(prefs.getString(DualWallPrefKeys.slotTypeKey(slot), "none")),
            version = prefs.getLong(DualWallPrefKeys.slotVersionKey(slot), 0L),
            component = prefs.getString(DualWallPrefKeys.slotComponentKey(slot), "") ?: "",
            label = prefs.getString(DualWallPrefKeys.slotLabelKey(slot), "") ?: "",
            sha256 = prefs.getString(DualWallPrefKeys.slotShaKey(slot), "") ?: ""
        )
    }

    private fun openRemoteImageStream(remoteFileName: String): InputStream? {
        return try {
            val pfd = xposed.openRemoteFile(remoteFileName)
            ParcelFileDescriptor.AutoCloseInputStream(pfd)
        } catch (t: Throwable) {
            logError("openRemoteFile($remoteFileName) failed", t)
            null
        }
    }

    private fun queryCurrentDarkMode(hintIsDark: Boolean?): Boolean {
        if (hintIsDark != null) return hintIsDark
        val snapUiMode = latestUiModeSnapshot
        if (snapUiMode > 0) {
            val nightBits = snapUiMode and Configuration.UI_MODE_NIGHT_MASK
            if (nightBits == Configuration.UI_MODE_NIGHT_YES) return true
            if (nightBits == Configuration.UI_MODE_NIGHT_NO) return false
        }
        val ctx = systemContext
        if (ctx != null) {
            val nightBits = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            if (nightBits == Configuration.UI_MODE_NIGHT_YES) return true
            if (nightBits == Configuration.UI_MODE_NIGHT_NO) return false
        }
        val uims = uiModeInstance
        if (uims != null) {
            val curUiMode = NovaReflectionUtil.getIntField(uims, "mCurUiMode", -1)
            if (curUiMode > 0) {
                val nightBits = curUiMode and Configuration.UI_MODE_NIGHT_MASK
                if (nightBits == Configuration.UI_MODE_NIGHT_YES) return true
                if (nightBits == Configuration.UI_MODE_NIGHT_NO) return false
            }
        }
        if (ctx != null) {
            val uim = ctx.getSystemService(UiModeManager::class.java)
            if (uim != null) {
                return uim.nightMode == UiModeManager.MODE_NIGHT_YES
            }
        }
        return false
    }

    private fun isEnabled(): Boolean = remotePrefs?.getBoolean(DualWallPrefKeys.ENABLED, true) ?: true
    private fun isAutoCaptureEnabled(): Boolean = remotePrefs?.getBoolean(DualWallPrefKeys.AUTO_CAPTURE, true) ?: true
    private fun isAutoDisableDarkDimEnabled(): Boolean =
        remotePrefs?.getBoolean(DualWallPrefKeys.AUTO_DISABLE_DARK_DIM, true) ?: true
    private fun isSyncColorOsExtrasEnabled(): Boolean =
        remotePrefs?.getBoolean(DualWallPrefKeys.SYNC_COLOROS_EXTRAS, true) ?: true
    private fun isApplyOnBootEnabled(): Boolean = remotePrefs?.getBoolean(DualWallPrefKeys.APPLY_ON_BOOT, true) ?: true

    private fun ensureNovaDir() {
        val dir = File(SystemPaths.NOVA_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }
    }

    private fun loadStateFile(): EngineState {
        val file = File(SystemPaths.STATE_FILE)
        if (!file.isFile) return EngineState()
        return runCatching { EngineState.fromJsonString(file.readText(Charsets.UTF_8)) }
            .getOrDefault(EngineState())
    }

    private fun saveStateFile() {
        ensureNovaDir()
        val dst = File(SystemPaths.STATE_FILE)
        val tmp = File(SystemPaths.NOVA_DIR, "state.json.tmp")
        try {
            val bytes = state.toJsonString().toByteArray(Charsets.UTF_8)
            FileOutputStream(tmp).use { output ->
                output.write(bytes)
                output.flush()
                output.fd.sync()
            }
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
        } catch (t: Throwable) {
            NovaLog.e(FEATURE, "Failed saving state.json", t)
            tmp.delete()
        }
    }

    private fun computeSha256(file: File): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun logInfo(msg: String) {
        NovaLog.i(FEATURE, msg)
        appendFileLog("I", msg)
    }

    private fun logError(msg: String, tr: Throwable? = null) {
        NovaLog.e(FEATURE, msg, tr)
        if (tr != null) {
            appendFileLog("E", "$msg: ${tr.javaClass.simpleName}: ${tr.message}")
        } else {
            appendFileLog("E", msg)
        }
    }

    /**
     * Strictly asynchronous file logging serialized on the single-threaded NovaDualWallWorker.
     * Guarantees zero synchronous disk I/O or SimpleDateFormat contention on system_server boot/lock threads.
     */
    private fun appendFileLog(level: String, msg: String) {
        val now = System.currentTimeMillis()
        worker.post {
            try {
                ensureNovaDir()
                val file = File(SystemPaths.LOG_FILE)
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val tail = file.readText(Charsets.UTF_8).takeLast(32 * 1024)
                    file.writeText(tail, Charsets.UTF_8)
                }
                val ts = logDateFormat.format(Date(now))
                FileOutputStream(file, true).use { fos ->
                    fos.write("$ts [$level] [$FEATURE] $msg\n".toByteArray(Charsets.UTF_8))
                }
            } catch (_: Throwable) {
            }
        }
    }
}
