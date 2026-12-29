package io.github.edgeaura.xposed

import android.content.Context
import android.util.Log
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Executable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed API 102 entry point for EdgeAura (曲面极光).
 * Scoped strictly to com.android.systemui (META-INF/xposed/scope.list).
 */
class EdgeAuraModule : XposedModule() {

    companion object {
        private const val TAG = "EdgeAura"
        private const val TARGET_PACKAGE = "com.android.systemui"

        private val ROOT_WINDOW_CLASSES = listOf(
            "com.android.systemui.shade.NotificationShadeWindowView",
            "com.android.systemui.statusbar.phone.NotificationShadeWindowView",
            "com.android.systemui.statusbar.phone.StatusBarWindowView",
            "com.oplus.systemui.statusbar.phone.OplusNotificationShadeWindowView"
        )

        private val SYSTEMUI_APP_CLASSES = listOf(
            "com.android.systemui.SystemUIApplication",
            "com.oplus.systemui.OplusSystemUIApplication"
        )

        private val NOTIFICATION_HOOK_TARGETS: List<Pair<String, List<String>>> = listOf(
            "com.android.systemui.statusbar.NotificationListener" to listOf("onNotificationPosted"),
            "com.android.systemui.statusbar.notification.collection.NotifCollection" to listOf(
                "onNotificationPosted",
                "coercedNotificationPosted",
                "tryAddEntry"
            ),
            "com.android.systemui.statusbar.notification.NotificationEntryManager" to listOf(
                "addNotification"
            ),
            "com.android.systemui.statusbar.phone.HeadsUpManagerPhone" to listOf("showNotification"),
            "com.android.systemui.statusbar.notification.headsup.HeadsUpManagerImpl" to listOf(
                "showNotification"
            ),
            "com.oplus.systemui.statusbar.notification.OplusNotificationEntryManager" to listOf(
                "addNotification",
                "onNotificationPosted"
            ),
            "com.oplus.systemui.statusbar.notification.collection.OplusNotifCollection" to listOf(
                "onNotificationPosted"
            )
        )
    }

    private val hooksInstalled = AtomicBoolean(false)
    private val hookedExecutables = HashSet<Executable>()

    @Volatile
    private var loadedProcessName: String = ""

    @Volatile
    private var engine: EdgeAuraEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (param.isSystemServer) {
            detach()
            return
        }
        loadedProcessName = param.processName
        if (param.processName != TARGET_PACKAGE) {
            detach()
            return
        }
        val banner = "Loaded in $loadedProcessName: framework=${getFrameworkName()} ${getFrameworkVersion()} (API ${getApiVersion()})"
        runCatching { Log.i(TAG, banner) }
        runCatching { log(Log.INFO, TAG, banner) }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != TARGET_PACKAGE || !param.isFirstPackage) return
        if (loadedProcessName.isNotEmpty() && loadedProcessName != TARGET_PACKAGE) return
        if (!hooksInstalled.compareAndSet(false, true)) return

        val cl = param.classLoader
        val eng = EdgeAuraEngine(this)
        engine = eng
        eng.initRemotePreferences()

        installSystemUiAppHooks(cl, eng)
        installRootWindowHooks(cl, eng)
        installNotificationHooks(cl, eng)
        eng.logHookSummary()
    }

    private fun installSystemUiAppHooks(cl: ClassLoader, eng: EdgeAuraEngine) {
        for (className in SYSTEMUI_APP_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            val onCreate = runCatching { cls.getDeclaredMethod("onCreate") }.getOrNull() ?: continue
            onCreate.isAccessible = true
            safeHook(onCreate, "${cls.simpleName}.onCreate", eng) { chain ->
                val res = chain.proceed()
                runCatching {
                    val ctx = chain.thisObject as? Context
                    if (ctx != null) {
                        eng.onSystemUiContextAvailable(ctx, "${cls.simpleName}.onCreate")
                    }
                }
                res
            }
        }
    }

    private fun installRootWindowHooks(cl: ClassLoader, eng: EdgeAuraEngine) {
        for (className in ROOT_WINDOW_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue

            // Only hook onAttachedToWindow if overridden inside SystemUI/Oplus (never android.view.View!)
            val attachMethod = ReflectionUtil.findMethodExact(cls, "onAttachedToWindow")?.takeIf { m ->
                val pkg = m.declaringClass.name
                !pkg.startsWith("android.view.") && !pkg.startsWith("android.widget.")
            }

            if (attachMethod != null) {
                val label = "${cls.simpleName}.onAttachedToWindow"
                safeHook(attachMethod, label, eng) { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val rootView = chain.thisObject as? ViewGroup
                        if (rootView != null && cls.isInstance(rootView)) {
                            eng.onRootWindowAttached(rootView, cls.simpleName)
                        }
                    }
                    res
                }
            } else {
                // Subclass inherits View.onAttachedToWindow: observe attach via constructor listener cleanly
                for (ctor in cls.declaredConstructors) {
                    ctor.isAccessible = true
                    val label = "${cls.simpleName}.<init>"
                    safeHook(ctor, label, eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val rootView = chain.thisObject as? ViewGroup
                            if (rootView != null) {
                                rootView.addOnAttachStateChangeListener(
                                    object : android.view.View.OnAttachStateChangeListener {
                                        override fun onViewAttachedToWindow(v: android.view.View) {
                                            eng.onRootWindowAttached(rootView, cls.simpleName)
                                        }

                                        override fun onViewDetachedFromWindow(v: android.view.View) {
                                            // No-op; EdgeAuraView cancels its animator on detach
                                        }
                                    }
                                )
                            }
                        }
                        res
                    }
                }
            }
        }
    }

    private fun installNotificationHooks(cl: ClassLoader, eng: EdgeAuraEngine) {
        for ((className, methodNames) in NOTIFICATION_HOOK_TARGETS) {
            val cls = ReflectionUtil.loadClassOrNull(cl, className) ?: continue
            for (methodName in methodNames) {
                val methods = ReflectionUtil.findDeclaredMethodsByName(cls, methodName)
                    .ifEmpty { ReflectionUtil.findMethodsByName(cls, methodName) }
                for (method in methods) {
                    if (method.parameterTypes.isEmpty()) continue
                    val declaring = method.declaringClass.name
                    if (declaring.startsWith("java.") || declaring.startsWith("android.service.")) {
                        continue
                    }
                    val label = "${cls.simpleName}.$methodName"
                    safeHook(method, label, eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            eng.onNotificationHookTriggered(label, chain.args)
                        }
                        res
                    }
                }
            }
        }
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        eng: EdgeAuraEngine,
        hooker: XposedInterface.Hooker
    ) {
        if (!hookedExecutables.add(executable)) return
        try {
            hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            eng.recordHookInstalled(label)
        } catch (t: Throwable) {
            eng.logWarn("Hook skipped for $label: ${t.message}")
        }
    }
}
