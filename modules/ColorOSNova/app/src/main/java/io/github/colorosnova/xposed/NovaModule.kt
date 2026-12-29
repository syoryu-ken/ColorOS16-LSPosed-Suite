package io.github.colorosnova.xposed

import android.app.Application
import io.github.colorosnova.core.FeatureGuard
import io.github.colorosnova.core.NovaLog
import io.github.colorosnova.core.NovaScopes
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single LSPosed API 102 entry point for ColorOSNova (星辰美学).
 *
 * Scopes (META-INF/xposed/scope.list):
 *  - system               -> DualWall (明暗双壁纸)
 *  - com.android.systemui -> PulseBar, EdgeAura, GlassDock (SystemUI), LiquidNav, LockZen
 *  - com.android.launcher -> GlassDock (Launcher)
 *
 * Each subsystem is installed inside an isolated [FeatureGuard] and uses its own
 * RemotePreferences group with strong listener references so no failure in one
 * feature can ever cascade into another.
 */
class NovaModule : XposedModule() {

    private val systemServerHooked = AtomicBoolean(false)
    private val systemUiHooked = AtomicBoolean(false)
    private val launcherHooked = AtomicBoolean(false)

    @Volatile
    private var loadedProcessName: String = ""

    // Strong references retain all active engines & their RemotePreferences listeners for process lifetime.
    @Volatile
    private var dualWallEngine: DualWallEngine? = null

    @Volatile
    private var pulseBarEngine: PulseBarEngine? = null

    @Volatile
    private var edgeAuraEngine: EdgeAuraEngine? = null

    @Volatile
    private var glassDockRemoteStore: GlassDockRemoteStore? = null

    @Volatile
    private var glassDockLauncherEngine: GlassDockLauncherEngine? = null

    @Volatile
    private var glassDockSystemUiEngine: GlassDockSystemUiEngine? = null

    @Volatile
    private var liquidNavEngine: LiquidNavEngine? = null

    @Volatile
    private var lockZenEngine: LockZenEngine? = null

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        NovaLog.attach(this)
        loadedProcessName = param.processName

        if (!NovaScopes.isTargetProcess(param.isSystemServer, param.processName)) {
            detach()
            return
        }

        val target = if (param.isSystemServer) "system_server" else param.processName
        NovaLog.i(
            "Core",
            "ColorOSNova loaded in $target: framework=${getFrameworkName()} " +
                "${getFrameworkVersion()} (API ${getApiVersion()})"
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        if (!systemServerHooked.compareAndSet(false, true)) return
        NovaLog.attach(this)

        FeatureGuard.runIsolated("DualWall") {
            val eng = DualWallEngine(this)
            dualWallEngine = eng
            DualWallHookInstaller(this).install(param.classLoader, eng)
        }
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage) return
        NovaLog.attach(this)

        val proc = loadedProcessName.ifEmpty {
            runCatching { Application.getProcessName() }.getOrDefault("")
        }

        when (param.packageName) {
            NovaScopes.SCOPE_SYSTEMUI -> {
                if (proc.isNotEmpty() && (proc != NovaScopes.SCOPE_SYSTEMUI || proc.contains(':'))) {
                    return
                }
                if (!systemUiHooked.compareAndSet(false, true)) return
                installSystemUiSubsystems(param.classLoader)
            }

            NovaScopes.SCOPE_LAUNCHER -> {
                if (proc.isNotEmpty() && (proc != NovaScopes.SCOPE_LAUNCHER || proc.contains(':'))) {
                    return
                }
                if (!launcherHooked.compareAndSet(false, true)) return
                installLauncherSubsystems(param.classLoader)
            }
        }
    }

    private fun installSystemUiSubsystems(cl: ClassLoader) {
        NovaLog.i("Core", "Initializing 5 SystemUI subsystems in com.android.systemui...")

        val okPulseBar = FeatureGuard.runIsolated("PulseBar") {
            val eng = PulseBarEngine(this)
            pulseBarEngine = eng
            eng.initRemotePreferences()
            PulseBarHookInstaller(this).install(cl, eng)
        }

        val okEdgeAura = FeatureGuard.runIsolated("EdgeAura") {
            val eng = EdgeAuraEngine(this)
            edgeAuraEngine = eng
            eng.initRemotePreferences()
            EdgeAuraHookInstaller(this).install(cl, eng)
        }

        val okGlassDock = FeatureGuard.runIsolated("GlassDock.SystemUI") {
            val store = GlassDockRemoteStore(this, "SystemUI")
            glassDockRemoteStore = store
            store.attach()
            val eng = GlassDockSystemUiEngine(this, cl, store)
            glassDockSystemUiEngine = eng
            eng.install()
        }

        val okLiquidNav = FeatureGuard.runIsolated("LiquidNav") {
            val eng = LiquidNavEngine(this)
            liquidNavEngine = eng
            eng.initRemotePreferences()
            eng.installHooks(cl)
        }

        val okLockZen = FeatureGuard.runIsolated("LockZen") {
            val eng = LockZenEngine(this, cl)
            lockZenEngine = eng
            eng.installAllHooks()
        }

        NovaLog.i(
            "Core",
            "SystemUI startup complete: PulseBar=$okPulseBar, EdgeAura=$okEdgeAura, " +
                "GlassDock=$okGlassDock, LiquidNav=$okLiquidNav, LockZen=$okLockZen"
        )
    }

    private fun installLauncherSubsystems(cl: ClassLoader) {
        NovaLog.i("Core", "Initializing Launcher subsystem in com.android.launcher...")

        val okGlassDock = FeatureGuard.runIsolated("GlassDock.Launcher") {
            val store = GlassDockRemoteStore(this, "Launcher")
            glassDockRemoteStore = store
            store.attach()
            val eng = GlassDockLauncherEngine(this, cl, store)
            glassDockLauncherEngine = eng
            eng.install()
        }

        NovaLog.i("Core", "Launcher startup complete: GlassDock=$okGlassDock")
    }
}
