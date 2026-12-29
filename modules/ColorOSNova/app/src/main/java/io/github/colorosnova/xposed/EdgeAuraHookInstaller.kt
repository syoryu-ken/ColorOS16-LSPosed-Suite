package io.github.colorosnova.xposed

import android.content.Context
import android.view.View
import android.view.ViewGroup
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaReflectionUtil
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable

internal class EdgeAuraHookInstaller(private val xposed: XposedInterface) {

    companion object {
        private const val FEATURE = "EdgeAura"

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
                "dispatchOnEntryAdded",
                "onNotificationPosted",
                "tryAddEntry"
            ),
            "com.android.systemui.statusbar.phone.HeadsUpManagerPhone" to listOf("showNotification"),
            "com.android.systemui.statusbar.notification.headsup.HeadsUpManagerImpl" to listOf(
                "showNotification"
            ),
            "com.oplus.systemui.statusbar.notification.collection.OplusNotifCollection" to listOf(
                "dispatchOnEntryAdded",
                "onNotificationPosted"
            )
        )
    }

    private val hookedExecutables = HashSet<Executable>()

    fun install(cl: ClassLoader, eng: EdgeAuraEngine) {
        installSystemUiAppHooks(cl, eng)
        installRootWindowHooks(cl, eng)
        installNotificationHooks(cl, eng)
        eng.logHookSummary()
    }

    private fun installSystemUiAppHooks(cl: ClassLoader, eng: EdgeAuraEngine) {
        for (className in SYSTEMUI_APP_CLASSES) {
            val cls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue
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
            val cls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue

            val attachMethod = NovaReflectionUtil.findMethodExact(cls, "onAttachedToWindow")?.takeIf { m ->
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
                for (ctor in cls.declaredConstructors) {
                    ctor.isAccessible = true
                    val label = "${cls.simpleName}.<init>"
                    safeHook(ctor, label, eng) { chain ->
                        val res = chain.proceed()
                        runCatching {
                            val rootView = chain.thisObject as? ViewGroup
                            if (rootView != null) {
                                rootView.addOnAttachStateChangeListener(
                                    object : View.OnAttachStateChangeListener {
                                        override fun onViewAttachedToWindow(v: View) {
                                            eng.onRootWindowAttached(rootView, cls.simpleName)
                                        }

                                        override fun onViewDetachedFromWindow(v: View) = Unit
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
        // Suppress historical active-notification replay on NotificationListener.onListenerConnected() (EA-07)
        NovaReflectionUtil.loadClassOrNull(cl, "com.android.systemui.statusbar.NotificationListener")
            ?.let { listenerCls ->
                NovaReflectionUtil.findDeclaredMethodExact(listenerCls, "onListenerConnected")?.let { m ->
                    safeHook(m, "NotificationListener.onListenerConnected", eng) { chain ->
                        eng.onListenerConnected()
                        val res = chain.proceed()
                        eng.onListenerConnected()
                        res
                    }
                }
            }

        for ((className, methodNames) in NOTIFICATION_HOOK_TARGETS) {
            val cls = NovaReflectionUtil.loadClassOrNull(cl, className) ?: continue
            for (methodName in methodNames) {
                val methods = NovaReflectionUtil.findDeclaredMethodsByName(cls, methodName)
                    .ifEmpty { NovaReflectionUtil.findMethodsByName(cls, methodName) }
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
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            eng.recordHookInstalled(label)
        } catch (t: Throwable) {
            NovaLog.w(FEATURE, "Hook skipped for $label: ${t.message}")
        }
    }
}
