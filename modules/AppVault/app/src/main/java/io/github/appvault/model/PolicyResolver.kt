package io.github.appvault.model

/**
 * Pure policy resolution logic shared by all system_server & SystemUI hooks.
 * Kept free of Android framework dependencies so every branch is 100% JVM unit-tested.
 */
object PolicyResolver {

    // AOSP AbsAppSnapshotController snapshot mode constants (Android 13–16)
    const val SNAPSHOT_MODE_REAL = 0
    const val SNAPSHOT_MODE_APP_THEME = 1
    const val SNAPSHOT_MODE_NONE = 2

    /**
     * Critical system / camera / IME packages excluded from blanket "Global 120Hz All Apps"
     * to prevent camera viewfinder fps glitches or unnecessary system overlay voting.
     * Users can still explicitly configure any package in per-app rules if desired.
     */
    val GLOBAL_120HZ_EXCLUSIONS: Set<String> = setOf(
        "android",
        "system",
        "com.android.systemui",
        "com.android.camera",
        "com.android.camera2",
        "com.oplus.camera",
        "com.oneplus.camera",
        "com.oppo.camera",
        "com.google.android.GoogleCamera",
        "com.android.bluetooth",
        "com.android.nfc",
        "com.android.phone",
        "com.android.server.telecom"
    )

    /**
     * Packages that should never have Recents snapshot forcibly suppressed even if misconfigured.
     */
    val RECENTS_NEVER_BLOCK: Set<String> = setOf(
        "android",
        "system",
        "com.android.systemui"
    )

    /**
     * Checks whether Recents task thumbnail privacy protection is active for [packageName].
     */
    fun shouldProtectRecents(config: AppVaultConfig, packageName: String?): Boolean {
        if (!config.globalEnabled || !config.recentsPrivacyEnabled) return false
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg in RECENTS_NEVER_BLOCK) return false
        return config.rules[pkg]?.recentsPrivacy == true
    }

    /**
     * Resolves the effective `AbsAppSnapshotController` snapshot mode for [packageName].
     */
    fun resolveRecentsSnapshotMode(
        config: AppVaultConfig,
        packageName: String?,
        originalMode: Int
    ): Int {
        if (!shouldProtectRecents(config, packageName)) return originalMode
        return when (config.recentsPrivacyMode) {
            RecentsPrivacyMode.DISABLE_SNAPSHOT -> SNAPSHOT_MODE_NONE
            RecentsPrivacyMode.APP_THEME -> SNAPSHOT_MODE_APP_THEME
            RecentsPrivacyMode.BLUR_OVERLAY -> SNAPSHOT_MODE_APP_THEME
        }
    }

    /**
     * Whether real hardware pixel capture should be completely skipped for [packageName].
     */
    fun shouldDisableSnapshotCapture(config: AppVaultConfig, packageName: String?): Boolean {
        if (!shouldProtectRecents(config, packageName)) return false
        return config.recentsPrivacyMode == RecentsPrivacyMode.DISABLE_SNAPSHOT
    }

    /**
     * Whether a previously cached snapshot returned from `TaskSnapshotController.getSnapshot`
     * should be hidden/invalidated so pre-existing screenshots do not leak after enabling privacy.
     */
    fun shouldRedactCachedSnapshot(
        config: AppVaultConfig,
        packageName: String?,
        isRealSnapshot: Boolean
    ): Boolean {
        if (!shouldProtectRecents(config, packageName)) return false
        return isRealSnapshot
    }

    /**
     * Checks whether [packageName] should automatically keep the screen awake while foregrounded.
     */
    fun shouldKeepScreenOn(config: AppVaultConfig, packageName: String?): Boolean {
        if (!config.globalEnabled || !config.keepAwakeEnabled) return false
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false
        return config.rules[pkg]?.keepAwake == true
    }

    /**
     * Checks whether [packageName] is excluded from blanket Global 120Hz mode.
     */
    fun isGlobal120HzExcluded(packageName: String?): Boolean {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return true
        if (pkg in GLOBAL_120HZ_EXCLUSIONS) return true
        // Exclude camera packages generically to avoid viewfinder stutter
        if (pkg.endsWith(".camera") || pkg.contains(".inputmethod.")) return true
        return false
    }

    /**
     * Resolves the target refresh rate in Hz for [packageName], or `0f` if AppVault should not
     * override the system's default refresh rate policy.
     */
    fun resolveTargetRefreshRate(config: AppVaultConfig, packageName: String?): Float {
        if (!config.globalEnabled || !config.refreshRateEnabled) return 0f
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isEmpty()) return 0f

        val rule = config.rules[pkg]
        if (rule != null && rule.highRefreshRate) {
            val hz = if (rule.preferredHz > 0) rule.preferredHz else config.defaultTargetHz
            return hz.coerceIn(60, 144).toFloat()
        }

        if (config.global120HzAllApps && !isGlobal120HzExcluded(pkg)) {
            return config.defaultTargetHz.coerceIn(60, 144).toFloat()
        }

        return 0f
    }

    /**
     * Resolves the effective refresh rate vote when an OEM or framework requests [originalHz].
     * Always preserves higher refresh rates if the app already requests more than [targetHz].
     */
    fun resolveElevatedRefreshRate(originalHz: Float, targetHz: Float): Float {
        if (targetHz <= 0f) return originalHz
        if (originalHz <= 0f || originalHz < targetHz) return targetHz
        return originalHz
    }

    /**
     * Safely parses a package name from either a raw package string or a flattened ComponentName
     * string like "com.tencent.mm/.ui.LauncherUI".
     */
    fun extractPackageName(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val slash = trimmed.indexOf('/')
        val pkg = if (slash > 0) trimmed.substring(0, slash) else trimmed
        return if (pkg.contains('.')) pkg else null
    }
}
