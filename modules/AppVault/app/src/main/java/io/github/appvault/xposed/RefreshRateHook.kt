package io.github.appvault.xposed

import android.view.WindowManager
import io.github.appvault.model.PolicyResolver
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.WeakHashMap

/**
 * Feature 3 (`system_server`): Per-App High Refresh Rate (120Hz) Unlock.
 *
 * Defensively hooks:
 * 1. `com.android.server.wm.RefreshRatePolicy` (`getPreferredRefreshRate`,
 *    `getPreferredMinRefreshRate`, `getPreferredMaxRefreshRate`, `getPreferredModeId`)
 * 2. `com.android.server.wm.DisplayPolicy` / `WindowState` (`preferredRefreshRate` on LayoutParams)
 * 3. `com.android.server.display.mode.DisplayModeDirector$AppRequestObserver` (and legacy package fallback)
 *    `setAppRequest(...)` + `RefreshRateVote` elevation for app-requested votes
 *
 * Designed specifically for Android 16 / ColorOS 16 so user-chosen apps (or Global 120Hz mode)
 * request smooth 120Hz instead of OEM 60Hz throttling without altering display resolution or
 * breaking thermal/battery hardware protections.
 */
internal class RefreshRateHook(
    private val xposed: XposedInterface,
    private val store: RemoteConfigStore
) {
    companion object {
        private const val TAG = "RefreshRateHook"
        private const val CLASS_REFRESH_RATE_POLICY = "com.android.server.wm.RefreshRatePolicy"
        private const val CLASS_DISPLAY_POLICY = "com.android.server.wm.DisplayPolicy"
        private const val CLASS_WINDOW_STATE = "com.android.server.wm.WindowState"
        private const val CLASS_APP_REQUEST_OBSERVER_NEW =
            "com.android.server.display.mode.DisplayModeDirector\$AppRequestObserver"
        private const val CLASS_APP_REQUEST_OBSERVER_OLD =
            "com.android.server.display.DisplayModeDirector\$AppRequestObserver"
        private const val CLASS_REFRESH_RATE_VOTE =
            "com.android.server.display.mode.RefreshRateVote"
    }

    @Volatile
    private var activeAppPackage: String? = null

    private val lock = Any()
    // Stores the original preferredRefreshRate for windows modified by AppVault so disabling reverts cleanly.
    private val modifiedWindows = WeakHashMap<Any, Float>()

    fun install(classLoader: ClassLoader): Int {
        var count = 0

        // 1. RefreshRatePolicy (primary AOSP 14-16 per-WindowState refresh rate voting engine)
        ReflectionUtil.loadClassOrNull(classLoader, CLASS_REFRESH_RATE_POLICY)?.let { rrpCls ->
            count += hookRefreshRatePolicyFloatMethod(rrpCls, "getPreferredRefreshRate")
            count += hookRefreshRatePolicyFloatMethod(rrpCls, "getPreferredMinRefreshRate")
            count += hookRefreshRatePolicyFloatMethod(rrpCls, "getPreferredMaxRefreshRate")

            // Bypass OEM mNonHighRefreshRatePackages list when package is unlocked by AppVault
            for (m in ReflectionUtil.findMethodsByName(rrpCls, "addNonHighRefreshRatePackage")) {
                if (m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == String::class.java &&
                    m.returnType == Void.TYPE
                ) {
                    if (safeHook(m, "RefreshRatePolicy.addNonHighRefreshRatePackage") { chain ->
                            val pkg = chain.args.firstOrNull() as? String
                            if (pkg != null && PolicyResolver.resolveTargetRefreshRate(store.config, pkg) > 0f) {
                                store.logVerbose(TAG, "Skipped non-high-refresh cap for $pkg")
                                return@safeHook null
                            }
                            chain.proceed()
                        }) {
                        count++
                    }
                }
            }
        }

        // 2. DisplayPolicy.applyPostLayoutPolicyLw -> stamp preferredRefreshRate on app window LayoutParams
        ReflectionUtil.loadClassOrNull(classLoader, CLASS_DISPLAY_POLICY)?.let { dpCls ->
            for (m in ReflectionUtil.findMethodsByName(dpCls, "applyPostLayoutPolicyLw")) {
                if (m.parameterTypes.size < 2) continue
                if (safeHook(m, "DisplayPolicy.applyPostLayoutPolicyLw[Hz]") { chain ->
                        val win = chain.args.getOrNull(0)
                        val attrs = chain.args.getOrNull(1) as? WindowManager.LayoutParams
                        applyWindowPreferredRefreshRate(win, attrs)
                        chain.proceed()
                    }) {
                    count++
                }
            }
        }

        // 3. WindowState.getPreferredRefreshRate() if exposed on ROM
        ReflectionUtil.loadClassOrNull(classLoader, CLASS_WINDOW_STATE)?.let { wsCls ->
            for (m in ReflectionUtil.findMethodsByName(wsCls, "getPreferredRefreshRate")) {
                if (m.parameterTypes.isNotEmpty()) continue
                if (m.returnType != Float::class.javaPrimitiveType && m.returnType != Float::class.javaObjectType) {
                    continue
                }
                if (safeHook(m, "WindowState.getPreferredRefreshRate") { chain ->
                        val orig = (chain.proceed() as? Float) ?: 0f
                        val win = chain.thisObject ?: return@safeHook orig
                        val attrs = ReflectionUtil.getFieldValue(win, "mAttrs") as? WindowManager.LayoutParams
                        if (attrs != null && !ReflectionUtil.isApplicationWindowType(attrs.type)) {
                            return@safeHook orig
                        }
                        val pkg = ReflectionUtil.extractPackageFromWindowState(win, attrs)
                            ?: return@safeHook orig
                        val targetHz = PolicyResolver.resolveTargetRefreshRate(store.config, pkg)
                        if (targetHz > 0f) {
                            val elevated = PolicyResolver.resolveElevatedRefreshRate(orig, targetHz)
                            if (elevated != orig) {
                                store.refreshRateHits.incrementAndGet()
                            }
                            return@safeHook elevated
                        }
                        orig
                    }) {
                    count++
                }
            }
        }

        // 4. DisplayModeDirector$AppRequestObserver.setAppRequest(...)
        val observerCls = ReflectionUtil.loadFirstClass(
            classLoader,
            CLASS_APP_REQUEST_OBSERVER_NEW,
            CLASS_APP_REQUEST_OBSERVER_OLD
        )
        if (observerCls != null) {
            for (m in ReflectionUtil.findMethodsByName(observerCls, "setAppRequest")) {
                val floatIndices = m.parameterTypes.indices.filter {
                    m.parameterTypes[it] == Float::class.javaPrimitiveType ||
                        m.parameterTypes[it] == Float::class.javaObjectType
                }
                if (floatIndices.isEmpty()) continue
                if (safeHook(m, "DisplayModeDirector.AppRequestObserver.setAppRequest") { chain ->
                        val pkg = activeAppPackage
                        val targetHz = PolicyResolver.resolveTargetRefreshRate(store.config, pkg)
                        if (targetHz > 0f) {
                            val args = chain.args.toTypedArray()
                            var changed = false
                            for (idx in floatIndices) {
                                val current = (args[idx] as? Float) ?: 0f
                                // Elevate positive capped refresh rates (e.g. OEM 60f) or primary requested Hz
                                if (current > 0f && current < targetHz) {
                                    args[idx] = targetHz
                                    changed = true
                                }
                            }
                            if (changed) {
                                store.refreshRateHits.incrementAndGet()
                                store.logVerbose(
                                    TAG,
                                    "AppRequestObserver.setAppRequest($pkg) elevated to ${targetHz}Hz"
                                )
                                return@safeHook chain.proceed(args)
                            }
                        }
                        chain.proceed()
                    }) {
                    count++
                }
            }
        }

        // Log presence of RefreshRateVote (informational for diagnostics on Android 16)
        if (ReflectionUtil.loadClassOrNull(classLoader, CLASS_REFRESH_RATE_VOTE) != null) {
            store.logInfo("[$TAG] Detected AOSP 15/16 RefreshRateVote architecture")
        }

        return count
    }

    private fun hookRefreshRatePolicyFloatMethod(rrpCls: Class<*>, methodName: String): Int {
        var hooked = 0
        for (m in ReflectionUtil.findMethodsByName(rrpCls, methodName)) {
            if (m.parameterTypes.isEmpty()) continue
            if (m.returnType != Float::class.javaPrimitiveType && m.returnType != Float::class.javaObjectType) {
                continue
            }
            if (safeHook(m, "RefreshRatePolicy.$methodName") { chain ->
                    val orig = (chain.proceed() as? Float) ?: 0f
                    val win = chain.args.firstOrNull() ?: return@safeHook orig
                    val attrs = ReflectionUtil.getFieldValue(win, "mAttrs") as? WindowManager.LayoutParams
                    if (attrs != null && !ReflectionUtil.isApplicationWindowType(attrs.type)) {
                        return@safeHook orig
                    }
                    val pkg = ReflectionUtil.extractPackageFromWindowState(win, attrs)
                        ?: return@safeHook orig
                    activeAppPackage = pkg
                    val targetHz = PolicyResolver.resolveTargetRefreshRate(store.config, pkg)
                    if (targetHz <= 0f) return@safeHook orig

                    val elevated = when (methodName) {
                        // For max refresh rate, only raise if OEM explicitly capped it (>0 && <targetHz)
                        "getPreferredMaxRefreshRate" -> {
                            if (orig > 0f && orig < targetHz) targetHz else orig
                        }
                        else -> PolicyResolver.resolveElevatedRefreshRate(orig, targetHz)
                    }
                    if (elevated != orig) {
                        store.refreshRateHits.incrementAndGet()
                        store.logVerbose(TAG, "$methodName($pkg): ${orig}Hz -> ${elevated}Hz")
                    }
                    elevated
                }) {
                hooked++
            }
        }
        return hooked
    }

    private fun applyWindowPreferredRefreshRate(
        windowState: Any?,
        passedAttrs: WindowManager.LayoutParams?
    ) {
        if (windowState == null) return
        val winAttrs = ReflectionUtil.getFieldValue(windowState, "mAttrs") as? WindowManager.LayoutParams
        val effectiveAttrs = passedAttrs ?: winAttrs ?: return
        if (!ReflectionUtil.isApplicationWindowType(effectiveAttrs.type)) return

        val pkg = ReflectionUtil.extractPackageFromWindowState(windowState, effectiveAttrs) ?: return
        activeAppPackage = pkg

        val targetHz = PolicyResolver.resolveTargetRefreshRate(store.config, pkg)
        if (targetHz > 0f) {
            val cur = effectiveAttrs.preferredRefreshRate
            if (cur < targetHz) {
                synchronized(lock) {
                    if (!modifiedWindows.containsKey(windowState)) {
                        modifiedWindows[windowState] = cur
                    }
                }
                effectiveAttrs.preferredRefreshRate = targetHz
                if (winAttrs != null && winAttrs !== effectiveAttrs && winAttrs.preferredRefreshRate < targetHz) {
                    winAttrs.preferredRefreshRate = targetHz
                }
                store.refreshRateHits.incrementAndGet()
            }
        } else {
            val originalHz = synchronized(lock) {
                modifiedWindows.remove(windowState)
            }
            if (originalHz != null) {
                effectiveAttrs.preferredRefreshRate = originalHz
                if (winAttrs != null && winAttrs !== effectiveAttrs) {
                    winAttrs.preferredRefreshRate = originalHz
                }
            }
        }
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ): Boolean {
        return try {
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            store.recordHookInstalled(label)
            true
        } catch (t: Throwable) {
            store.logWarn("[$TAG] Hook skipped for $label: ${t.message}")
            false
        }
    }
}
