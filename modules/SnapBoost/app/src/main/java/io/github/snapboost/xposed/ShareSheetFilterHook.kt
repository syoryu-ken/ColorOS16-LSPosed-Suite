package io.github.snapboost.xposed

import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.Binder
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.snapboost.model.ShareSheetFilterLogic
import java.lang.reflect.Method

/**
 * Hooks inside `system_server` (`system` scope) to filter blacklisted apps and promote pinned
 * favorites in Android's Share Sheet (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`) without interfering
 * with normal intents, explicit intents, system pickers, or SnapBoost's own app manager UI.
 */
class ShareSheetFilterHook(
    private val module: XposedInterface,
    private val configHolder: RemoteConfigHolder
) {

    private val handles = ArrayList<XposedInterface.HookHandle>()
    private val reentrancyGuard = ThreadLocal.withInitial { false }

    @Volatile
    private var moduleAppId: Int = -1

    fun install(classLoader: ClassLoader): List<XposedInterface.HookHandle> {
        moduleAppId = runCatching {
            appIdOf(module.moduleApplicationInfo.uid)
        }.getOrDefault(-1)

        val computerEngineClass = loadClassOrNull(classLoader, "com.android.server.pm.ComputerEngine")
        val pmsClass = loadClassOrNull(classLoader, "com.android.server.pm.PackageManagerService")

        var hookedCount = 0
        if (computerEngineClass != null) {
            hookedCount += hookQueryMethodsOnClass(computerEngineClass)
        }
        if (hookedCount == 0 && pmsClass != null) {
            hookedCount += hookQueryMethodsOnClass(pmsClass)
        }

        module.log(
            Log.INFO,
            TAG,
            "ShareSheetFilterHook installed in system_server (hooked=$hookedCount, moduleAppId=$moduleAppId)"
        )
        return handles.toList()
    }

    private fun hookQueryMethodsOnClass(clazz: Class<*>): Int {
        var count = 0
        for (method in clazz.declaredMethods) {
            if (method.name != "queryIntentActivitiesInternal") continue
            if (!List::class.java.isAssignableFrom(method.returnType)) continue
            val params = method.parameterTypes
            if (params.isEmpty() || params[0] != Intent::class.java) continue

            val callingUidArgIndex = resolveCallingUidArgIndex(params)
            if (installMethodHook(method, callingUidArgIndex)) {
                count++
            }
        }
        return count
    }

    private fun installMethodHook(method: Method, callingUidArgIndex: Int): Boolean {
        return runCatching {
            val handle = module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    // Prevent double-filtering when an overload delegates to another hooked overload.
                    if (reentrancyGuard.get() == true) {
                        return@intercept chain.proceed()
                    }

                    val cfg = configHolder.current
                    if (!cfg.enabled || !cfg.shareFilterEnabled) {
                        return@intercept chain.proceed()
                    }

                    val intent = chain.getArg(0) as? Intent
                        ?: return@intercept chain.proceed()

                    val callerIsSelf = isCallerSnapBoost(chain, callingUidArgIndex)
                    val shouldFilter = ShareSheetFilterLogic.shouldFilterIntent(
                        action = intent.action,
                        explicitPackage = intent.`package`,
                        hasExplicitComponent = intent.component != null,
                        callerIsSelf = callerIsSelf,
                        config = cfg
                    )
                    if (!shouldFilter) {
                        return@intercept chain.proceed()
                    }

                    reentrancyGuard.set(true)
                    val rawResult = try {
                        chain.proceed()
                    } finally {
                        reentrancyGuard.set(false)
                    }

                    val rawList = rawResult as? List<*> ?: return@intercept rawResult
                    if (rawList.isEmpty()) return@intercept rawResult

                    @Suppress("UNCHECKED_CAST")
                    val resolveInfos = rawList as List<ResolveInfo>
                    val outcome = ShareSheetFilterLogic.filterAndOrderTargets(
                        items = resolveInfos,
                        config = cfg,
                        packageExtractor = { ri -> ri.activityInfo?.packageName ?: ri.resolvePackageName },
                        activityExtractor = { ri -> ri.activityInfo?.name }
                    )

                    if (outcome.changed) {
                        if (cfg.verboseLog) {
                            module.log(
                                Log.DEBUG,
                                TAG,
                                "Filtered share query (${intent.action}): total=${resolveInfos.size}, " +
                                    "hidden=${outcome.hiddenCount}, pinned=${outcome.pinnedItemCount}"
                            )
                        }
                        outcome.result
                    } else {
                        rawResult
                    }
                }
            handles.add(handle)
            true
        }.onFailure { err ->
            module.log(Log.WARN, TAG, "Failed to hook ${method.declaringClass.name}.${method.name}", err)
        }.getOrDefault(false)
    }

    /**
     * Resolves the parameter index of `filterCallingUid` across Android 9–17 signatures:
     * - (Intent, String, long, long, int filterCallingUid, int userId, boolean, boolean) -> index 4
     * - (Intent, String, long, int filterCallingUid, int userId) -> index 3
     * - (Intent, String, int, int filterCallingUid, int userId) -> index 3
     */
    private fun resolveCallingUidArgIndex(params: Array<Class<*>>): Int {
        return when {
            params.size >= 6 &&
                params[2] == Long::class.javaPrimitiveType &&
                params[3] == Long::class.javaPrimitiveType &&
                params[4] == Int::class.javaPrimitiveType -> 4
            params.size >= 5 && params[3] == Int::class.javaPrimitiveType -> 3
            else -> -1
        }
    }

    private fun isCallerSnapBoost(chain: XposedInterface.Chain, callingUidArgIndex: Int): Boolean {
        val selfAppId = moduleAppId
        if (selfAppId < 0) return false

        val binderUid = Binder.getCallingUid()
        if (appIdOf(binderUid) == selfAppId) return true

        if (callingUidArgIndex >= 0 && callingUidArgIndex < chain.args.size) {
            val argUid = chain.getArg(callingUidArgIndex) as? Int
            if (argUid != null && appIdOf(argUid) == selfAppId) return true
        }
        return false
    }

    private fun appIdOf(uid: Int): Int = if (uid >= 0) uid % PER_USER_RANGE else -1

    private fun loadClassOrNull(classLoader: ClassLoader, name: String): Class<*>? {
        return runCatching { Class.forName(name, false, classLoader) }.getOrNull()
    }

    companion object {
        private const val TAG = "SnapBoost-ShareFilter"
        private const val PER_USER_RANGE = 100_000
    }
}
