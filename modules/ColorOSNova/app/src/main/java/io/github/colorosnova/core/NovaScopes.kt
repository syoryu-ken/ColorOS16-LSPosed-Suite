package io.github.colorosnova.core

/**
 * Canonical LSPosed API 102 scope identifiers, isolated RemotePreferences group names,
 * and unified logging metadata for ColorOSNova (星辰美学).
 */
object NovaScopes {
    const val LOG_TAG = "ColorOSNova"

    const val SCOPE_SYSTEM = "system"
    const val SCOPE_SYSTEMUI = "com.android.systemui"
    const val SCOPE_LAUNCHER = "com.android.launcher"

    val ALL_SCOPES: List<String> = listOf(
        SCOPE_SYSTEM,
        SCOPE_SYSTEMUI,
        SCOPE_LAUNCHER
    )

    // Strictly isolated RemotePreferences group per subsystem
    const val PREF_DUALWALL = "nova_dualwall"
    const val PREF_PULSEBAR = "nova_pulsebar"
    const val PREF_EDGEAURA = "nova_edgeaura"
    const val PREF_GLASSDOCK = "nova_glassdock"
    const val PREF_LIQUIDNAV = "nova_liquidnav"
    const val PREF_LOCKZEN = "nova_lockzen"

    val ALL_PREF_GROUPS: List<String> = listOf(
        PREF_DUALWALL,
        PREF_PULSEBAR,
        PREF_EDGEAURA,
        PREF_GLASSDOCK,
        PREF_LIQUIDNAV,
        PREF_LOCKZEN
    )

    fun isTargetProcess(isSystemServer: Boolean, processName: String?): Boolean {
        if (isSystemServer) return true
        return processName == SCOPE_SYSTEMUI || processName == SCOPE_LAUNCHER
    }
}

enum class NovaSubsystem(
    val logPrefix: String,
    val displayName: String,
    val prefGroup: String,
    val scopes: List<String>
) {
    DUALWALL(
        logPrefix = "DualWall",
        displayName = "明暗双壁纸",
        prefGroup = NovaScopes.PREF_DUALWALL,
        scopes = listOf(NovaScopes.SCOPE_SYSTEM)
    ),
    PULSEBAR(
        logPrefix = "PulseBar",
        displayName = "灵动状态栏",
        prefGroup = NovaScopes.PREF_PULSEBAR,
        scopes = listOf(NovaScopes.SCOPE_SYSTEMUI)
    ),
    EDGEAURA(
        logPrefix = "EdgeAura",
        displayName = "曲面极光",
        prefGroup = NovaScopes.PREF_EDGEAURA,
        scopes = listOf(NovaScopes.SCOPE_SYSTEMUI)
    ),
    GLASSDOCK(
        logPrefix = "GlassDock",
        displayName = "毛玻璃美学",
        prefGroup = NovaScopes.PREF_GLASSDOCK,
        scopes = listOf(NovaScopes.SCOPE_LAUNCHER, NovaScopes.SCOPE_SYSTEMUI)
    ),
    LIQUIDNAV(
        logPrefix = "LiquidNav",
        displayName = "灵动小白条",
        prefGroup = NovaScopes.PREF_LIQUIDNAV,
        scopes = listOf(NovaScopes.SCOPE_SYSTEMUI)
    ),
    LOCKZEN(
        logPrefix = "LockZen",
        displayName = "禅意锁屏",
        prefGroup = NovaScopes.PREF_LOCKZEN,
        scopes = listOf(NovaScopes.SCOPE_SYSTEMUI)
    )
}
