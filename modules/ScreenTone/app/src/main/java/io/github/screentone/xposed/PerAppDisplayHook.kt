package io.github.screentone.xposed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.view.Display
import io.github.screentone.model.AppDisplayPolicy
import io.github.screentone.model.ConfigPrefCodec
import io.github.screentone.model.DisplayStateResolver
import io.github.screentone.model.NightScheduleEvaluator
import io.github.screentone.model.PolicyStore
import io.github.screentone.model.PrefKeys
import io.github.screentone.model.ScreenToneConfig
import io.github.screentone.model.ToneFilterMath
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Per-App Display Policy Engine running inside system_server.
 *
 * Defensively hooks top-resumed activity transitions on ActivityTaskManagerService /
 * ActivityTaskSupervisor / ActivityRecord and dispatches ALL evaluation, brightness boost/restore,
 * and cross-process notifications asynchronously onto a dedicated worker HandlerThread so
 * system_server locks are never blocked.
 */
internal class PerAppDisplayHook(private val module: ScreenToneModule) {

    companion object {
        private const val TAG = "PerAppDisplay"

        private const val CLASS_ATMS = "com.android.server.wm.ActivityTaskManagerService"
        private const val CLASS_ATMS_LIFECYCLE = "com.android.server.wm.ActivityTaskManagerService\$Lifecycle"
        private const val CLASS_AT_SUPERVISOR = "com.android.server.wm.ActivityTaskSupervisor"
        private const val CLASS_ACTIVITY_RECORD = "com.android.server.wm.ActivityRecord"

        private const val PHASE_ACTIVITY_MANAGER_READY = 550
        private const val PHASE_THIRD_PARTY_APPS_CAN_START = 600
        private const val PHASE_BOOT_COMPLETED = 1000

        private const val FOREGROUND_DEBOUNCE_MS = 45L
    }

    private val workerThread = HandlerThread("ScreenToneSystemWorker").apply { start() }
    private val worker = Handler(workerThread.looper)

    private val prefsInitialized = AtomicBoolean(false)

    @Volatile
    private var systemContext: Context? = null

    @Volatile
    private var atmsInstance: Any? = null

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    // Strong reference is mandatory because LSPosed RemotePreferences stores listeners in a WeakHashMap.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        worker.post { onPreferencesChanged(key) }
    }

    private var config: ScreenToneConfig = ScreenToneConfig()
    private var activeForegroundPkg: String? = null
    private var pendingForegroundRunnable: Runnable? = null

    // Brightness boost & restore state
    private var isBrightnessBoosted: Boolean = false
    private var boostUsedTempApi: Boolean = false
    private var savedBrightnessMode: Int = Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    private var savedIntBrightness: Int = 128

    fun installHooks(cl: ClassLoader) {
        var hooksInstalled = 0

        // 1. ATMS$Lifecycle.onBootPhase to capture system Context & initialize RemotePreferences cleanly
        val lifecycleCls = ReflectionUtil.loadClassOrNull(cl, CLASS_ATMS_LIFECYCLE)
        if (lifecycleCls != null) {
            for (m in ReflectionUtil.findMethodsByName(lifecycleCls, "onBootPhase")) {
                if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                    if (module.safeHook(m, "ATMS.Lifecycle.onBootPhase") { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val phase = (chain.getArg(0) as? Int) ?: return@runCatching
                                val self = chain.thisObject ?: return@runCatching
                                val ctx = runCatching {
                                    ReflectionUtil.findMethodExact(self.javaClass, "getContext")
                                        ?.invoke(self) as? Context
                                }.getOrNull()
                                if (ctx != null && systemContext == null) {
                                    systemContext = ctx
                                }
                                if (phase >= PHASE_ACTIVITY_MANAGER_READY) {
                                    worker.post { ensureRemotePrefsBound(phase) }
                                }
                            }
                            res
                        }
                    ) {
                        hooksInstalled++
                    }
                }
            }
        }

        // 2. ActivityTaskManagerService: capture instance/context & top-resumed transitions
        val atmsCls = ReflectionUtil.loadClassOrNull(cl, CLASS_ATMS)
        if (atmsCls != null) {
            for (ctor in atmsCls.declaredConstructors) {
                ctor.isAccessible = true
                if (module.safeHook(ctor, "ATMS.<init>") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val instance = chain.thisObject ?: return@runCatching
                            atmsInstance = instance
                            val ctx = chain.args.firstOrNull { it is Context } as? Context
                                ?: (ReflectionUtil.getFieldValue(instance, "mContext") as? Context)
                            if (ctx != null && systemContext == null) {
                                systemContext = ctx
                            }
                        }
                        res
                    }
                ) {
                    hooksInstalled++
                }
            }

            // Primary AOSP Android 10-16 top-resumed activity hook
            for (methodName in listOf(
                "setResumedActivityUncheckLocked",
                "updateTopResumedActivityIfNeeded",
                "onTopResumedActivityChanged"
            )) {
                for (m in ReflectionUtil.findMethodsByName(atmsCls, methodName)) {
                    if (module.safeHook(m, "ATMS.$methodName") { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val pkg = extractPackageFromArgsOrTarget(chain.args, chain.thisObject)
                                if (!pkg.isNullOrBlank()) {
                                    scheduleForegroundChange(pkg, "ATMS.$methodName")
                                }
                            }
                            res
                        }
                    ) {
                        hooksInstalled++
                    }
                }
            }
        } else {
            module.log(Log.WARN, TAG, "Class not found: $CLASS_ATMS")
        }

        // 3. ActivityTaskSupervisor fallback hooks
        val supervisorCls = ReflectionUtil.loadClassOrNull(cl, CLASS_AT_SUPERVISOR)
        if (supervisorCls != null) {
            for (methodName in listOf("activityIdleInternal", "realStartActivityLocked")) {
                for (m in ReflectionUtil.findMethodsByName(supervisorCls, methodName)) {
                    if (module.safeHook(m, "ATS.$methodName") { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val pkg = extractPackageFromArgsOrTarget(chain.args, null)
                                if (!pkg.isNullOrBlank()) {
                                    scheduleForegroundChange(pkg, "ATS.$methodName")
                                }
                            }
                            res
                        }
                    ) {
                        hooksInstalled++
                    }
                }
            }
        }

        // 4. ActivityRecord.onTopResumedActivityChanged(boolean onTop)
        val recordCls = ReflectionUtil.loadClassOrNull(cl, CLASS_ACTIVITY_RECORD)
        if (recordCls != null) {
            for (m in ReflectionUtil.findMethodsByName(recordCls, "onTopResumedActivityChanged")) {
                if (m.parameterTypes.isNotEmpty() && m.parameterTypes[0] == Boolean::class.javaPrimitiveType) {
                    if (module.safeHook(m, "ActivityRecord.onTopResumedActivityChanged") { chain ->
                            val res = chain.proceed()
                            runCatching {
                                val onTop = (chain.getArg(0) as? Boolean) ?: false
                                if (onTop) {
                                    val pkg = extractPackageFromActivityRecord(chain.thisObject)
                                    if (!pkg.isNullOrBlank()) {
                                        scheduleForegroundChange(pkg, "AR.onTopResumed")
                                    }
                                }
                            }
                            res
                        }
                    ) {
                        hooksInstalled++
                    }
                }
            }
        }

        module.log(Log.INFO, TAG, "PerAppDisplayHook installed $hooksInstalled hooks in system_server")
    }

    private fun ensureRemotePrefsBound(phase: Int) {
        if (!prefsInitialized.compareAndSet(false, true)) {
            if (phase == PHASE_BOOT_COMPLETED) {
                reloadConfig()
            }
            return
        }
        try {
            val prefs = module.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            config = ConfigPrefCodec.read(prefs)
            module.log(
                Log.INFO,
                TAG,
                "RemotePreferences bound in system_server (phase=$phase, perApp=${config.perAppEnabled}, rules=${config.appPolicies.size})"
            )
        } catch (t: Throwable) {
            prefsInitialized.set(false)
            module.log(Log.WARN, TAG, "Deferred RemotePreferences init (phase=$phase): ${t.message}")
        }
    }

    private fun reloadConfig() {
        val prefs = remotePrefs ?: return
        runCatching {
            config = ConfigPrefCodec.read(prefs)
        }
    }

    private fun onPreferencesChanged(key: String?) {
        reloadConfig()
        if (config.debugLog) {
            module.log(Log.DEBUG, TAG, "system_server prefs updated: key=$key, perApp=${config.perAppEnabled}")
        }
        // Re-evaluate current app immediately (e.g., user toggled per-app mode or adjusted brightness floor)
        val pkg = activeForegroundPkg
        if (pkg != null) {
            applyPolicyForPackage(pkg, forceReapply = true)
        } else if (!config.perAppEnabled && isBrightnessBoosted) {
            restoreBrightnessIfNeeded()
        }
    }

    private fun scheduleForegroundChange(pkg: String, source: String) {
        if (PolicyStore.isTransientOverlayPackage(pkg)) return
        worker.post {
            ensureRemotePrefsBound(PHASE_THIRD_PARTY_APPS_CAN_START)
            pendingForegroundRunnable?.let { worker.removeCallbacks(it) }
            val task = Runnable {
                handleForegroundTransition(pkg, source)
            }
            pendingForegroundRunnable = task
            worker.postDelayed(task, FOREGROUND_DEBOUNCE_MS)
        }
    }

    private fun handleForegroundTransition(pkg: String, source: String) {
        if (pkg == activeForegroundPkg) return
        activeForegroundPkg = pkg
        if (config.debugLog) {
            module.log(Log.INFO, TAG, "Top app changed ($source) -> $pkg")
        }
        applyPolicyForPackage(pkg, forceReapply = false)
    }

    private fun applyPolicyForPackage(pkg: String, forceReapply: Boolean) {
        val nowMinute = currentMinuteOfDay()
        val state = DisplayStateResolver.resolve(
            config = config,
            currentMinuteOfDay = nowMinute,
            foregroundPackage = pkg
        )

        // 1. Handle High-Brightness Lock (户外地图 / 扫码支付) right inside system_server
        if (state.appliedAppPolicy == AppDisplayPolicy.HIGH_BRIGHTNESS && state.boostBrightnessFloor != null) {
            applyHighBrightnessFloor(state.boostBrightnessFloor, forceReapply)
        } else if (isBrightnessBoosted) {
            restoreBrightnessIfNeeded()
        }

        // 2. Notify ToneOverlayController in com.android.systemui about the top foreground package
        notifySystemUiForeground(pkg)
    }

    private fun notifySystemUiForeground(pkg: String) {
        val ctx = systemContext ?: (ReflectionUtil.getFieldValue(atmsInstance, "mContext") as? Context)
            ?.also { systemContext = it } ?: return

        val token = Binder.clearCallingIdentity()
        try {
            val intent = Intent(PrefKeys.ACTION_FOREGROUND_APP).apply {
                setPackage(PrefKeys.SCOPE_SYSTEMUI)
                putExtra(PrefKeys.EXTRA_PACKAGE, pkg)
                addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND)
            }
            val sendAsUser = ReflectionUtil.findMethodExact(
                Context::class.java,
                "sendBroadcastAsUser",
                Intent::class.java,
                UserHandle::class.java
            )
            val allUsers = ReflectionUtil.findField(UserHandle::class.java, "ALL")
                ?.let { runCatching { it.get(null) as? UserHandle }.getOrNull() }
            if (sendAsUser != null && allUsers != null) {
                sendAsUser.invoke(ctx, intent, allUsers)
            } else {
                ctx.sendBroadcast(intent)
            }
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Failed to notify SystemUI foreground=$pkg: ${t.message}")
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun applyHighBrightnessFloor(floorPercent: Int, forceReapply: Boolean) {
        val ctx = systemContext ?: return
        val safeFloor = ToneFilterMath.sanitizeBoostBrightness(floorPercent)
        val targetFloat = (safeFloor / 100f).coerceIn(0.5f, 1.0f)

        val token = Binder.clearCallingIdentity()
        try {
            val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val cr = ctx.contentResolver

            if (!isBrightnessBoosted) {
                savedBrightnessMode = Settings.System.getInt(
                    cr,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                )
                savedIntBrightness = Settings.System.getInt(
                    cr,
                    Settings.System.SCREEN_BRIGHTNESS,
                    128
                )
            }

            // Check if current brightness already exceeds the requested floor
            val currentFloat = readCurrentNormalizedBrightness(ctx, dm)
            if (!forceReapply && currentFloat != null && currentFloat >= targetFloat - 0.02f) {
                if (config.debugLog) {
                    module.log(
                        Log.DEBUG,
                        TAG,
                        "Current brightness (${(currentFloat * 100).toInt()}%) >= floor (${safeFloor}%), skip boost"
                    )
                }
                return
            }

            // Preferred on Android 12-16: DisplayManager.setTemporaryBrightness(DEFAULT_DISPLAY, float)
            if (dm != null && tryInvokeSetTemporaryBrightness(dm, targetFloat)) {
                isBrightnessBoosted = true
                boostUsedTempApi = true
                module.log(Log.INFO, TAG, "High-brightness boost active via DisplayManager temp API -> ${safeFloor}%")
                return
            }

            // Fallback: Settings.System scaled dynamically to PowerManager max brightness (supports 255 / 4095 / 8191)
            val maxSetting = readMaxBrightnessSetting(ctx)
            val targetInt = (maxSetting * targetFloat).toInt().coerceIn(1, maxSetting)
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, targetInt)
            isBrightnessBoosted = true
            boostUsedTempApi = false
            module.log(Log.INFO, TAG, "High-brightness boost active via Settings.System -> $targetInt/$maxSetting (${safeFloor}%)")
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "High-brightness boost failed: ${t.message}")
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun restoreBrightnessIfNeeded() {
        if (!isBrightnessBoosted) return
        val ctx = systemContext ?: run {
            isBrightnessBoosted = false
            return
        }
        val token = Binder.clearCallingIdentity()
        try {
            val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            if (boostUsedTempApi && dm != null) {
                // Passing NaN cancels temporary override and smoothly restores user/auto brightness
                tryInvokeSetTemporaryBrightness(dm, Float.NaN)
            } else {
                val cr = ctx.contentResolver
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, savedIntBrightness)
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, savedBrightnessMode)
            }
            module.log(Log.INFO, TAG, "Restored brightness after exiting high-brightness app")
        } catch (t: Throwable) {
            module.log(Log.WARN, TAG, "Brightness restore failed: ${t.message}")
        } finally {
            isBrightnessBoosted = false
            boostUsedTempApi = false
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun tryInvokeSetTemporaryBrightness(dm: DisplayManager, value: Float): Boolean {
        val m2 = ReflectionUtil.findMethodExact(
            dm.javaClass,
            "setTemporaryBrightness",
            Int::class.javaPrimitiveType!!,
            Float::class.javaPrimitiveType!!
        )
        if (m2 != null) {
            return runCatching {
                m2.invoke(dm, Display.DEFAULT_DISPLAY, value)
                true
            }.getOrDefault(false)
        }
        val m1 = ReflectionUtil.findMethodExact(
            dm.javaClass,
            "setTemporaryBrightness",
            Float::class.javaPrimitiveType!!
        )
        if (m1 != null) {
            return runCatching {
                m1.invoke(dm, value)
                true
            }.getOrDefault(false)
        }
        return false
    }

    private fun readCurrentNormalizedBrightness(ctx: Context, dm: DisplayManager?): Float? {
        if (dm != null) {
            val getBr = ReflectionUtil.findMethodExact(
                dm.javaClass,
                "getBrightness",
                Int::class.javaPrimitiveType!!
            )
            if (getBr != null) {
                val v = runCatching { getBr.invoke(dm, Display.DEFAULT_DISPLAY) as? Float }.getOrNull()
                if (v != null && !v.isNaN() && v in 0f..1f) {
                    return v
                }
            }
        }
        return runCatching {
            val maxSetting = readMaxBrightnessSetting(ctx).coerceAtLeast(1)
            val curInt = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, -1)
            if (curInt >= 0) (curInt.toFloat() / maxSetting.toFloat()).coerceIn(0f, 1f) else null
        }.getOrNull()
    }

    private fun readMaxBrightnessSetting(ctx: Context): Int {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return 255
        val m = ReflectionUtil.findMethodExact(pm.javaClass, "getMaximumScreenBrightnessSetting")
        val value = runCatching { m?.invoke(pm) as? Int }.getOrNull()
        return if (value != null && value > 0) value else 255
    }

    private fun extractPackageFromArgsOrTarget(args: List<Any?>, target: Any?): String? {
        for (arg in args) {
            val pkg = extractPackageFromActivityRecord(arg)
            if (!pkg.isNullOrBlank()) return pkg
        }
        if (target != null) {
            val lastResumed = ReflectionUtil.getFieldValue(target, "mLastResumedActivity")
            val pkg = extractPackageFromActivityRecord(lastResumed)
            if (!pkg.isNullOrBlank()) return pkg
        }
        return null
    }

    private fun extractPackageFromActivityRecord(obj: Any?): String? {
        if (obj == null) return null
        if (obj is ComponentName) return obj.packageName
        val clsName = obj.javaClass.name
        if (!clsName.contains("ActivityRecord") && !clsName.contains("WindowProcessController")) {
            return null
        }
        val directPkg = ReflectionUtil.getFieldValue(obj, "packageName") as? String
        if (!directPkg.isNullOrBlank()) return directPkg

        val comp = ReflectionUtil.getFieldValue(obj, "mActivityComponent") as? ComponentName
        if (comp != null && comp.packageName.isNotBlank()) return comp.packageName

        val info = ReflectionUtil.getFieldValue(obj, "info")
        val infoPkg = ReflectionUtil.getFieldValue(info, "packageName") as? String
        if (!infoPkg.isNullOrBlank()) return infoPkg

        return null
    }

    private fun currentMinuteOfDay(): Int {
        val cal = Calendar.getInstance()
        return NightScheduleEvaluator.toMinuteOfDay(
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
    }
}
