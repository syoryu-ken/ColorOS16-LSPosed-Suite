package io.github.volumepro.xposed

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import io.github.volumepro.model.AppVolumeStateMachine
import io.github.volumepro.model.VolumeMath
import java.lang.reflect.Field
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * system_server per-app automatic volume tracker.
 *
 * Hooks ActivityTaskManagerService / RootWindowContainer / ActivityTaskSupervisor top-resumed
 * activity changes with ZERO blocking work under WindowManagerGlobalLock; all AudioManager
 * queries, state machine evaluation, and smooth volume ramps execute asynchronously on a
 * dedicated HandlerThread ("VolumeProWorker").
 */
internal class AppVolumeTracker(
    private val module: VolumeProModule,
    private val configStore: ConfigStore
) {
    companion object {
        private const val TAG = "AppVolumeTracker"
        private const val CLASS_ATMS = "com.android.server.wm.ActivityTaskManagerService"
        private const val CLASS_ROOT_WC = "com.android.server.wm.RootWindowContainer"
        private const val CLASS_ATS = "com.android.server.wm.ActivityTaskSupervisor"
        private const val CLASS_ACTIVITY_RECORD = "com.android.server.wm.ActivityRecord"

        private const val PACKAGE_DEBOUNCE_MS = 180L
        private const val RAMP_STEP_INTERVAL_MS = 35L
        private const val SELF_ADJUST_WINDOW_MS = 150L
    }

    private val workerThread = HandlerThread("VolumeProWorker").apply { start() }
    private val worker = Handler(workerThread.looper)

    private val stateMachine = AppVolumeStateMachine()
    private val packageFieldCache = ConcurrentHashMap<Class<*>, Field?>()
    private val componentFieldCache = ConcurrentHashMap<Class<*>, Field?>()

    @Volatile
    private var systemContext: Context? = null

    @Volatile
    private var activityRecordClass: Class<*>? = null

    private val rampGeneration = AtomicLong(0L)
    private val selfAdjustUntilElapsedMs = AtomicLong(0L)
    private val hooksInstalled = AtomicInteger(0)

    private var pendingPackageRunnable: Runnable? = null

    fun setSystemContext(context: Context) {
        if (systemContext == null) {
            systemContext = context
            logInfo("System Context bound to AppVolumeTracker")
        }
    }

    /**
     * Called when AudioService observes a manual volume key press; cancels any ongoing smooth
     * volume ramp so we never fight the user's fingers.
     */
    fun onManualVolumeAdjustment() {
        if (SystemClock.elapsedRealtime() <= selfAdjustUntilElapsedMs.get()) {
            return
        }
        rampGeneration.incrementAndGet()
    }

    fun install(classLoader: ClassLoader) {
        activityRecordClass = ReflectionUtil.loadClassOrNull(classLoader, CLASS_ACTIVITY_RECORD)

        configStore.addObserver { _, newCfg, _ ->
            if (!newCfg.masterEnabled || !newCfg.appProfilesEnabled) {
                worker.post {
                    rampGeneration.incrementAndGet()
                    stateMachine.reset()
                }
            }
        }

        // 1. ActivityTaskManagerService: setLastResumedActivityUncheckLocked & updateTopResumedActivityIfNeeded
        val atmsCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_ATMS)
        if (atmsCls != null) {
            for (methodName in listOf(
                "setLastResumedActivityUncheckLocked",
                "onTopResumedActivityChanged"
            )) {
                for (m in ReflectionUtil.findMethodsByName(atmsCls, methodName)) {
                    if (module.safeHook(m, "ATMS.$methodName") { chain ->
                            val res = chain.proceed()
                            val pkg = extractPackageFromArgs(chain.args)
                            if (pkg != null) {
                                dispatchPackageAsync(pkg)
                            }
                            res
                        }) {
                        hooksInstalled.incrementAndGet()
                    }
                }
            }
        } else {
            logWarn("Class not found: $CLASS_ATMS")
        }

        // 2. RootWindowContainer.updateTopResumedActivityIfNeeded (fallback / complementary on Android 14–16)
        val rwcCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_ROOT_WC)
        if (rwcCls != null) {
            for (m in ReflectionUtil.findMethodsByName(rwcCls, "updateTopResumedActivityIfNeeded")) {
                if (module.safeHook(m, "RootWindowContainer.updateTopResumedActivityIfNeeded") { chain ->
                        val res = chain.proceed()
                        val pkg = extractPackageFromObject(res)
                            ?: extractPackageFromArgs(chain.args)
                            ?: extractTopResumedFromRoot(chain.thisObject)
                        if (pkg != null) {
                            dispatchPackageAsync(pkg)
                        }
                        res
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        // 3. ActivityTaskSupervisor: fallback hook if ATMS signature differs on ColorOS
        val atsCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_ATS)
        if (atsCls != null) {
            for (methodName in listOf("activityResumedLocked", "onTopResumedActivityChanged")) {
                for (m in ReflectionUtil.findMethodsByName(atsCls, methodName)) {
                    if (module.safeHook(m, "ATS.$methodName") { chain ->
                            val res = chain.proceed()
                            val pkg = extractPackageFromArgs(chain.args)
                            if (pkg != null) {
                                dispatchPackageAsync(pkg)
                            }
                            res
                        }) {
                        hooksInstalled.incrementAndGet()
                    }
                }
            }
        }

        logInfo("AppVolumeTracker installed (${hooksInstalled.get()} hooks)")
    }

    private fun dispatchPackageAsync(packageName: String) {
        val cfg = configStore.config
        if (!cfg.masterEnabled || !cfg.appProfilesEnabled) return
        if (stateMachine.isTransientPackage(packageName)) return

        worker.post {
            pendingPackageRunnable?.let { worker.removeCallbacks(it) }
            val task = Runnable { processForegroundPackage(packageName) }
            pendingPackageRunnable = task
            worker.postDelayed(task, PACKAGE_DEBOUNCE_MS)
        }
    }

    private fun processForegroundPackage(packageName: String) {
        val cfg = configStore.config
        val ctx = systemContext ?: return
        val audioManager = ctx.getSystemService(AudioManager::class.java) ?: return

        val token = Binder.clearCallingIdentity()
        try {
            val currentIdx = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val maxSteps = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

            when (val action = stateMachine.onPackageResumed(packageName, currentIdx, maxSteps, cfg)) {
                is AppVolumeStateMachine.VolumeAction.NoOp -> Unit

                is AppVolumeStateMachine.VolumeAction.ApplyRule -> {
                    if (!action.alreadyAtTarget) {
                        logInfo(
                            "Applying profile for ${action.appLabel} (${action.packageName}): " +
                                "$currentIdx -> ${action.targetIndex}/$maxSteps (${action.targetPercent}%)"
                        )
                        applyVolumeTransition(audioManager, currentIdx, action.targetIndex, cfg.smoothTransition)
                    }
                }

                is AppVolumeStateMachine.VolumeAction.RestorePrevious -> {
                    if (!action.alreadyAtTarget) {
                        logInfo(
                            "Restoring previous volume after leaving ${action.fromPackage} -> ${action.toPackage}: " +
                                "$currentIdx -> ${action.targetIndex}/$maxSteps (${action.targetPercent}%)"
                        )
                        applyVolumeTransition(audioManager, currentIdx, action.targetIndex, cfg.smoothTransition)
                    }
                }
            }
        } catch (t: Throwable) {
            logWarn("Failed applying per-app volume for $packageName: ${t.message}")
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun applyVolumeTransition(
        audioManager: AudioManager,
        fromIndex: Int,
        toIndex: Int,
        smooth: Boolean
    ) {
        val gen = rampGeneration.incrementAndGet()
        if (!smooth) {
            setMusicVolumeSilent(audioManager, toIndex)
            return
        }

        val ramp = VolumeMath.computeSmoothRamp(fromIndex, toIndex)
        if (ramp.isEmpty()) return

        for ((stepIdx, volumeIndex) in ramp.withIndex()) {
            val delayMs = stepIdx * RAMP_STEP_INTERVAL_MS
            worker.postDelayed({
                if (rampGeneration.get() != gen) return@postDelayed
                setMusicVolumeSilent(audioManager, volumeIndex)
            }, delayMs)
        }
    }

    private fun setMusicVolumeSilent(audioManager: AudioManager, index: Int) {
        val token = Binder.clearCallingIdentity()
        try {
            selfAdjustUntilElapsedMs.set(SystemClock.elapsedRealtime() + SELF_ADJUST_WINDOW_MS)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
        } catch (t: Throwable) {
            logWarn("setStreamVolume($index) failed: ${t.message}")
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun extractPackageFromArgs(args: List<Any?>): String? {
        for (arg in args) {
            val pkg = extractPackageFromObject(arg)
            if (pkg != null) return pkg
        }
        return null
    }

    private fun extractTopResumedFromRoot(root: Any?): String? {
        if (root == null) return null
        val topRecord = ReflectionUtil.getFieldValue(root, "mTopResumedActivity")
            ?: ReflectionUtil.getFieldValue(root, "mLastResumedActivity")
        return extractPackageFromObject(topRecord)
    }

    private fun extractPackageFromObject(obj: Any?): String? {
        if (obj == null) return null
        if (obj is ComponentName) return obj.packageName
        val cls = obj.javaClass

        val arCls = activityRecordClass
        if (arCls != null && !arCls.isAssignableFrom(cls)) {
            return null
        }

        val pkgField = packageFieldCache.computeIfAbsent(cls) { c ->
            ReflectionUtil.findField(c, "packageName")
        }
        if (pkgField != null) {
            val v = runCatching { pkgField.get(obj) as? String }.getOrNull()
            if (!v.isNullOrBlank()) return v
        }

        val compField = componentFieldCache.computeIfAbsent(cls) { c ->
            ReflectionUtil.findField(c, "mActivityComponent")
        }
        if (compField != null) {
            val comp = runCatching { compField.get(obj) as? ComponentName }.getOrNull()
            if (comp != null && comp.packageName.isNotBlank()) return comp.packageName
        }

        return null
    }

    private fun logInfo(msg: String) {
        module.log(Log.INFO, TAG, msg)
        Log.i(TAG, msg)
    }

    private fun logWarn(msg: String) {
        module.log(Log.WARN, TAG, msg)
        Log.w(TAG, msg)
    }
}
