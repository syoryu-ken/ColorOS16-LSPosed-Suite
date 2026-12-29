package io.github.appvault.xposed

import android.view.WindowManager
import io.github.appvault.model.PolicyResolver
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.WeakHashMap

/**
 * Feature 2 (`system_server`): Per-App Auto Keep-Screen-On.
 *
 * Defensively hooks `DisplayPolicy` (`applyPostLayoutPolicyLw`, `updateSystemBarAttributes`,
 * `updateSystemUiVisibilityLw`), `WindowState`, and `WindowManagerService` (`relayoutWindow`)
 * so user-selected reading/notes/navigation/recipe apps automatically receive
 * `WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON` while foregrounded and revert immediately
 * upon leaving the app or disabling the rule.
 *
 * Only tracks & clears flags injected by AppVault (via [injectedWindows] WeakHashMap),
 * never interfering with an app's own native `FLAG_KEEP_SCREEN_ON`.
 */
internal class PerAppKeepAwakeHook(
    private val xposed: XposedInterface,
    private val store: RemoteConfigStore
) {
    companion object {
        private const val TAG = "PerAppKeepAwakeHook"
        private const val CLASS_DISPLAY_POLICY = "com.android.server.wm.DisplayPolicy"
        private const val CLASS_WINDOW_STATE = "com.android.server.wm.WindowState"
        private const val CLASS_WMS = "com.android.server.wm.WindowManagerService"
    }

    // Tracks WindowState instances to which AppVault injected FLAG_KEEP_SCREEN_ON.
    private val lock = Any()
    private val injectedWindows = WeakHashMap<Any, Boolean>()

    fun install(classLoader: ClassLoader): Int {
        var count = 0

        // 1. DisplayPolicy.applyPostLayoutPolicyLw(WindowState win, LayoutParams attrs, ...)
        ReflectionUtil.loadClassOrNull(classLoader, CLASS_DISPLAY_POLICY)?.let { dpCls ->
            for (m in ReflectionUtil.findMethodsByName(dpCls, "applyPostLayoutPolicyLw")) {
                if (m.parameterTypes.size < 2) continue
                if (safeHook(m, "DisplayPolicy.applyPostLayoutPolicyLw") { chain ->
                        val win = chain.args.getOrNull(0)
                        val attrs = chain.args.getOrNull(1) as? WindowManager.LayoutParams
                        applyKeepAwakePolicy(win, attrs, "DisplayPolicy.applyPostLayoutPolicyLw")
                        chain.proceed()
                    }) {
                    count++
                }
            }

            // Secondary focus / system UI visibility triggers so live config toggles apply immediately
            for (methodName in listOf("updateSystemBarAttributes", "updateSystemUiVisibilityLw")) {
                for (m in ReflectionUtil.findMethodsByName(dpCls, methodName)) {
                    if (safeHook(m, "DisplayPolicy.$methodName") { chain ->
                            val dp = chain.thisObject
                            val focusedWin = ReflectionUtil.getFieldValue(dp, "mFocusedWindow")
                                ?: ReflectionUtil.getFieldValue(dp, "mTopFullscreenOpaqueWindowState")
                            if (focusedWin != null) {
                                val attrs = ReflectionUtil.getFieldValue(focusedWin, "mAttrs")
                                    as? WindowManager.LayoutParams
                                applyKeepAwakePolicy(focusedWin, attrs, "DisplayPolicy.$methodName")
                            }
                            chain.proceed()
                        }) {
                        count++
                    }
                }
            }
        }

        // 2. WindowState.setAttributes(WindowManager.LayoutParams) / updateAttrs
        ReflectionUtil.loadClassOrNull(classLoader, CLASS_WINDOW_STATE)?.let { wsCls ->
            for (methodName in listOf("setAttributes", "updateAttrs")) {
                for (m in ReflectionUtil.findMethodsByName(wsCls, methodName)) {
                    if (safeHook(m, "WindowState.$methodName") { chain ->
                            val res = chain.proceed()
                            val win = chain.thisObject
                            val attrs = (chain.args.firstOrNull { it is WindowManager.LayoutParams }
                                as? WindowManager.LayoutParams)
                                ?: (ReflectionUtil.getFieldValue(win, "mAttrs") as? WindowManager.LayoutParams)
                            applyKeepAwakePolicy(win, attrs, "WindowState.$methodName")
                            res
                        }) {
                        count++
                    }
                }
            }
        }

        // 3. WindowManagerService.relayoutWindow(...) -> mutate incoming LayoutParams before WM computes holdScreenWindow
        ReflectionUtil.loadClassOrNull(classLoader, CLASS_WMS)?.let { wmsCls ->
            for (m in ReflectionUtil.findMethodsByName(wmsCls, "relayoutWindow")) {
                if (safeHook(m, "WMS.relayoutWindow") { chain ->
                        val attrs = chain.args.firstOrNull { it is WindowManager.LayoutParams }
                            as? WindowManager.LayoutParams
                        if (attrs != null) {
                            applyKeepAwakeToParamsOnly(attrs)
                        }
                        chain.proceed()
                    }) {
                    count++
                }
            }
        }

        return count
    }

    private fun applyKeepAwakePolicy(
        windowState: Any?,
        passedAttrs: WindowManager.LayoutParams?,
        source: String
    ) {
        if (windowState == null) return
        val winAttrs = ReflectionUtil.getFieldValue(windowState, "mAttrs") as? WindowManager.LayoutParams
        val effectiveAttrs = passedAttrs ?: winAttrs ?: return
        if (!ReflectionUtil.isApplicationWindowType(effectiveAttrs.type)) return

        val pkg = ReflectionUtil.extractPackageFromWindowState(windowState, effectiveAttrs) ?: return
        val cfg = store.config
        val shouldHold = PolicyResolver.shouldKeepScreenOn(cfg, pkg)

        if (shouldHold) {
            var injectedNow = false
            if ((effectiveAttrs.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) == 0) {
                effectiveAttrs.flags = effectiveAttrs.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                injectedNow = true
            }
            if (winAttrs != null && winAttrs !== effectiveAttrs &&
                (winAttrs.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) == 0
            ) {
                winAttrs.flags = winAttrs.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                injectedNow = true
            }
            if (injectedNow) {
                synchronized(lock) {
                    injectedWindows[windowState] = true
                }
                store.keepAwakeHits.incrementAndGet()
                store.logVerbose(TAG, "Injected FLAG_KEEP_SCREEN_ON for $pkg via $source")
            }
        } else {
            val wasInjected = synchronized(lock) {
                injectedWindows.remove(windowState) != null
            }
            if (wasInjected) {
                effectiveAttrs.flags =
                    effectiveAttrs.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
                if (winAttrs != null && winAttrs !== effectiveAttrs) {
                    winAttrs.flags =
                        winAttrs.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
                }
                store.logVerbose(TAG, "Cleared injected FLAG_KEEP_SCREEN_ON for $pkg via $source")
            }
        }
    }

    private fun applyKeepAwakeToParamsOnly(attrs: WindowManager.LayoutParams) {
        if (!ReflectionUtil.isApplicationWindowType(attrs.type)) return
        val pkg = attrs.packageName ?: return
        if (PolicyResolver.shouldKeepScreenOn(store.config, pkg)) {
            if ((attrs.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) == 0) {
                attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                store.keepAwakeHits.incrementAndGet()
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
