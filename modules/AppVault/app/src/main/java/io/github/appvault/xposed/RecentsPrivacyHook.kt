package io.github.appvault.xposed

import io.github.appvault.model.PolicyResolver
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable

/**
 * Feature 1 (`system_server`): Recents Task Thumbnail Privacy Blur / Cover.
 *
 * Defensively hooks `com.android.server.wm.TaskSnapshotController` and
 * `com.android.server.wm.AbsAppSnapshotController` (`getSnapshotMode`, `captureSnapshot`,
 * `snapshot`, `shouldDisableSnapshots`, `getSnapshot`) so protected apps never leak
 * sensitive screen contents in Recents on Android 16 / ColorOS 16.
 */
internal class RecentsPrivacyHook(
    private val xposed: XposedInterface,
    private val store: RemoteConfigStore
) {
    companion object {
        private const val TAG = "RecentsPrivacyHook"
        private const val CLASS_TASK_SNAPSHOT_CTRL = "com.android.server.wm.TaskSnapshotController"
        private const val CLASS_ABS_SNAPSHOT_CTRL = "com.android.server.wm.AbsAppSnapshotController"
        private const val CLASS_TASK_SNAPSHOT_CACHE = "com.android.server.wm.TaskSnapshotCache"
    }

    fun install(classLoader: ClassLoader): Int {
        var count = 0
        val targets = listOfNotNull(
            ReflectionUtil.loadClassOrNull(classLoader, CLASS_TASK_SNAPSHOT_CTRL),
            ReflectionUtil.loadClassOrNull(classLoader, CLASS_ABS_SNAPSHOT_CTRL)
        )

        if (targets.isEmpty()) {
            store.logWarn("[$TAG] Snapshot controller classes not found; skipping Recents hooks")
            return 0
        }

        val hookedMethods = HashSet<String>()

        for (cls in targets) {
            // 1. getSnapshotMode(Task / TYPE) -> override to SNAPSHOT_MODE_APP_THEME or SNAPSHOT_MODE_NONE
            for (m in ReflectionUtil.findMethodsByName(cls, "getSnapshotMode")) {
                if (m.parameterTypes.isEmpty()) continue
                if (m.returnType != Int::class.javaPrimitiveType && m.returnType != Int::class.javaObjectType) {
                    continue
                }
                val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                if (!hookedMethods.add(key)) continue
                if (safeHook(m, "${cls.simpleName}.getSnapshotMode") { chain ->
                        val original = (chain.proceed() as? Int) ?: PolicyResolver.SNAPSHOT_MODE_REAL
                        val cfg = store.config
                        if (!cfg.globalEnabled || !cfg.recentsPrivacyEnabled) return@safeHook original
                        val source = chain.args.firstOrNull() ?: return@safeHook original
                        val protectedPkg = findProtectedPackage(cfg, source) ?: return@safeHook original
                        val resolved = PolicyResolver.resolveRecentsSnapshotMode(cfg, protectedPkg, original)
                        if (resolved != original) {
                            store.recentsHits.incrementAndGet()
                            store.logVerbose(
                                TAG,
                                "getSnapshotMode($protectedPkg): $original -> $resolved (${cfg.recentsPrivacyMode.key})"
                            )
                        }
                        resolved
                    }) {
                    count++
                }
            }

            // 2. shouldDisableSnapshots(...) -> ONLY intercept overloads taking a Task/source arg
            //    (never alter the 0-arg global shouldDisableSnapshots() used for low-RAM devices!)
            for (methodName in listOf("shouldDisableSnapshots", "isSnapshotDisabled", "isAppSnapshotDisabled")) {
                for (m in ReflectionUtil.findMethodsByName(cls, methodName)) {
                    if (m.parameterTypes.isEmpty()) continue
                    if (m.returnType != Boolean::class.javaPrimitiveType && m.returnType != Boolean::class.javaObjectType) {
                        continue
                    }
                    val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                    if (!hookedMethods.add(key)) continue
                    if (safeHook(m, "${cls.simpleName}.$methodName") { chain ->
                            val cfg = store.config
                            val source = chain.args.firstOrNull()
                            if (cfg.globalEnabled && cfg.recentsPrivacyEnabled && source != null) {
                                val protectedPkg = findProtectedPackage(cfg, source)
                                if (protectedPkg != null &&
                                    PolicyResolver.shouldDisableSnapshotCapture(cfg, protectedPkg)
                                ) {
                                    store.recentsHits.incrementAndGet()
                                    store.logVerbose(TAG, "$methodName($protectedPkg) -> true")
                                    return@safeHook true
                                }
                            }
                            chain.proceed()
                        }) {
                        count++
                    }
                }
            }

            // 3. captureSnapshot(...) / recordSnapshotInner(...) -> hard guard for DISABLE_SNAPSHOT mode
            for (methodName in listOf("captureSnapshot", "captureTaskSnapshot", "recordSnapshotInner")) {
                for (m in ReflectionUtil.findMethodsByName(cls, methodName)) {
                    if (m.parameterTypes.isEmpty()) continue
                    if (m.returnType.isPrimitive && m.returnType != Void.TYPE) continue
                    val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                    if (!hookedMethods.add(key)) continue
                    if (safeHook(m, "${cls.simpleName}.$methodName") { chain ->
                            val cfg = store.config
                            if (cfg.globalEnabled && cfg.recentsPrivacyEnabled) {
                                val source = chain.args.firstOrNull()
                                val protectedPkg = findProtectedPackage(cfg, source)
                                if (protectedPkg != null &&
                                    PolicyResolver.shouldDisableSnapshotCapture(cfg, protectedPkg)
                                ) {
                                    store.recentsHits.incrementAndGet()
                                    store.logVerbose(TAG, "$methodName($protectedPkg) blocked (DISABLE_SNAPSHOT)")
                                    return@safeHook null
                                }
                            }
                            chain.proceed()
                        }) {
                        count++
                    }
                }
            }

            // 4. snapshot(TYPE source, ...) -> captures raw real SurfaceControl pixels!
            //    If any OEM fast-path bypasses getSnapshotMode and calls snapshot() directly for a
            //    protected app, redirect to drawAppThemeSnapshot(source) or block returning null.
            for (m in ReflectionUtil.findMethodsByName(cls, "snapshot")) {
                if (m.parameterTypes.isEmpty()) continue
                if (m.returnType.isPrimitive && m.returnType != Void.TYPE) continue
                val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                if (!hookedMethods.add(key)) continue
                if (safeHook(m, "${cls.simpleName}.snapshot") { chain ->
                        val cfg = store.config
                        if (cfg.globalEnabled && cfg.recentsPrivacyEnabled) {
                            val source = chain.args.firstOrNull()
                            val protectedPkg = findProtectedPackage(cfg, source)
                            if (protectedPkg != null) {
                                store.recentsHits.incrementAndGet()
                                if (PolicyResolver.shouldDisableSnapshotCapture(cfg, protectedPkg)) {
                                    store.logVerbose(TAG, "snapshot($protectedPkg) blocked -> null")
                                    return@safeHook null
                                }
                                // Redirect raw pixel capture to native AppTheme blank privacy cover
                                val themeCover = tryDrawAppThemeSnapshot(chain.thisObject, source)
                                store.logVerbose(
                                    TAG,
                                    "snapshot($protectedPkg) redirected to appThemeCover=${themeCover != null}"
                                )
                                return@safeHook themeCover
                            }
                        }
                        chain.proceed()
                    }) {
                    count++
                }
            }

            // 5. getSnapshot(taskId, userId, ...) -> immediately hide stale pre-protection real snapshots!
            for (m in ReflectionUtil.findMethodsByName(cls, "getSnapshot")) {
                if (m.returnType.isPrimitive) continue
                val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                if (!hookedMethods.add(key)) continue
                if (safeHook(m, "${cls.simpleName}.getSnapshot") { chain ->
                        val snapshot = chain.proceed() ?: return@safeHook null
                        val cfg = store.config
                        if (!cfg.globalEnabled || !cfg.recentsPrivacyEnabled) return@safeHook snapshot
                        val pkg = ReflectionUtil.extractPackageFromTaskSnapshot(snapshot)
                            ?: return@safeHook snapshot
                        val isReal = ReflectionUtil.isRealTaskSnapshot(snapshot)
                        if (PolicyResolver.shouldRedactCachedSnapshot(cfg, pkg, isReal)) {
                            store.recentsHits.incrementAndGet()
                            store.logVerbose(TAG, "getSnapshot($pkg) redacted stale real snapshot")
                            return@safeHook null
                        }
                        snapshot
                    }) {
                    count++
                }
            }
        }

        // 6. Optional companion guard on TaskSnapshotCache.getSnapshot if present
        ReflectionUtil.loadClassOrNull(classLoader, CLASS_TASK_SNAPSHOT_CACHE)?.let { cacheCls ->
            for (m in ReflectionUtil.findMethodsByName(cacheCls, "getSnapshot")) {
                if (m.returnType.isPrimitive) continue
                val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                if (!hookedMethods.add(key)) continue
                if (safeHook(m, "TaskSnapshotCache.getSnapshot") { chain ->
                        val snapshot = chain.proceed() ?: return@safeHook null
                        val cfg = store.config
                        if (!cfg.globalEnabled || !cfg.recentsPrivacyEnabled) return@safeHook snapshot
                        val pkg = ReflectionUtil.extractPackageFromTaskSnapshot(snapshot)
                            ?: return@safeHook snapshot
                        val isReal = ReflectionUtil.isRealTaskSnapshot(snapshot)
                        if (PolicyResolver.shouldRedactCachedSnapshot(cfg, pkg, isReal)) {
                            store.recentsHits.incrementAndGet()
                            store.logVerbose(TAG, "TaskSnapshotCache.getSnapshot($pkg) redacted stale snapshot")
                            return@safeHook null
                        }
                        snapshot
                    }) {
                    count++
                }
            }
        }

        return count
    }

    private fun findProtectedPackage(cfg: io.github.appvault.model.AppVaultConfig, source: Any?): String? {
        if (source == null) return null
        val candidates = ReflectionUtil.extractCandidatePackagesFromTaskOrActivity(source)
        return candidates.firstOrNull { PolicyResolver.shouldProtectRecents(cfg, it) }
    }

    private fun tryDrawAppThemeSnapshot(controller: Any?, source: Any?): Any? {
        if (controller == null || source == null) return null
        val methods = ReflectionUtil.findMethodsByName(controller.javaClass, "drawAppThemeSnapshot")
        val target = methods.firstOrNull {
            it.parameterTypes.size == 1 && it.parameterTypes[0].isInstance(source)
        } ?: return null
        return try {
            target.invoke(controller, source)
        } catch (_: Throwable) {
            null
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
