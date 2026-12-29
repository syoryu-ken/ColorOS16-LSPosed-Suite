package io.github.volumepro.model

/**
 * Pure, deterministic state machine for per-app automatic media volume profiles
 * and previous-volume restoration.
 *
 * Key invariants:
 * 1. Staying within the same package (e.g., navigating between Activities in the same app)
 *    never re-applies the rule, preserving any manual adjustments the user made inside the app.
 * 2. Switching directly from one ruled app (e.g., Douyin 30%) to another ruled app (e.g., Bilibili 45%)
 *    preserves the original pre-rule baseline volume instead of overwriting it with Douyin's 30%.
 * 3. Transient system overlays (SystemUI shade, permission dialogs, Android resolver) are ignored so
 *    pulling down quick settings does not prematurely restore or alter media volume.
 * 4. If media volume step count changes while inside a ruled app, restoration scales the saved
 *    baseline proportionally to the current max steps.
 */
class AppVolumeStateMachine {

    companion object {
        val IGNORED_TRANSIENT_PACKAGES: Set<String> = setOf(
            "android",
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.oplus.exsystemservice",
            "com.coloros.exsystemservice",
            "com.oplus.gesture",
            "com.oplus.uxdesign",
            "com.android.intentresolver"
        )
    }

    sealed class VolumeAction {
        data object NoOp : VolumeAction()

        data class ApplyRule(
            val packageName: String,
            val appLabel: String,
            val targetPercent: Int,
            val targetIndex: Int,
            val alreadyAtTarget: Boolean
        ) : VolumeAction()

        data class RestorePrevious(
            val fromPackage: String,
            val toPackage: String,
            val targetPercent: Int,
            val targetIndex: Int,
            val alreadyAtTarget: Boolean
        ) : VolumeAction()
    }

    var currentForegroundPackage: String? = null
        private set

    var activeRulePackage: String? = null
        private set

    var savedBaselineIndex: Int? = null
        private set

    var savedBaselineMaxSteps: Int? = null
        private set

    fun isTransientPackage(packageName: String): Boolean {
        val trimmed = packageName.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed in IGNORED_TRANSIENT_PACKAGES) return true
        return false
    }

    fun reset() {
        currentForegroundPackage = null
        activeRulePackage = null
        savedBaselineIndex = null
        savedBaselineMaxSteps = null
    }

    fun onPackageResumed(
        rawPackageName: String,
        currentIndex: Int,
        currentMaxSteps: Int,
        config: VolumeConfig
    ): VolumeAction {
        val pkg = rawPackageName.trim()
        if (isTransientPackage(pkg)) {
            return VolumeAction.NoOp
        }

        if (!config.masterEnabled || !config.appProfilesEnabled) {
            currentForegroundPackage = pkg
            activeRulePackage = null
            savedBaselineIndex = null
            savedBaselineMaxSteps = null
            return VolumeAction.NoOp
        }

        val safeMax = currentMaxSteps.coerceAtLeast(1)
        val safeCurrent = currentIndex.coerceIn(0, safeMax)

        // Same package activity transition -> do not override user's manual adjustment
        if (pkg == currentForegroundPackage) {
            return VolumeAction.NoOp
        }

        currentForegroundPackage = pkg
        val matchedRule = config.findEnabledRule(pkg)

        if (matchedRule != null) {
            // Only capture baseline when transitioning from a non-ruled app into a ruled app
            if (activeRulePackage == null) {
                savedBaselineIndex = safeCurrent
                savedBaselineMaxSteps = safeMax
            }
            activeRulePackage = pkg
            val targetIndex = VolumeMath.percentToIndex(matchedRule.volumePercent, safeMax)
            return VolumeAction.ApplyRule(
                packageName = matchedRule.packageName,
                appLabel = matchedRule.appLabel,
                targetPercent = matchedRule.volumePercent,
                targetIndex = targetIndex,
                alreadyAtTarget = (safeCurrent == targetIndex)
            )
        }

        // Entering a non-ruled app
        val previousRulePkg = activeRulePackage
        val baselineIndex = savedBaselineIndex
        val baselineMax = savedBaselineMaxSteps

        activeRulePackage = null
        savedBaselineIndex = null
        savedBaselineMaxSteps = null

        if (previousRulePkg != null && config.restoreVolumeOnExit &&
            baselineIndex != null && baselineMax != null
        ) {
            val restoredIndex = VolumeMath.scaleIndex(baselineIndex, baselineMax, safeMax)
            val restoredPercent = VolumeMath.indexToPercent(restoredIndex, safeMax)
            return VolumeAction.RestorePrevious(
                fromPackage = previousRulePkg,
                toPackage = pkg,
                targetPercent = restoredPercent,
                targetIndex = restoredIndex,
                alreadyAtTarget = (safeCurrent == restoredIndex)
            )
        }

        return VolumeAction.NoOp
    }
}
