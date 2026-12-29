package io.github.snapboost.model

/**
 * Pure JVM share-sheet filtering and favorite-pinning engine shared by unit tests and
 * system_server's PackageManagerService/ComputerEngine hook.
 */
object ShareSheetFilterLogic {

    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    /**
     * System picker, resolver, and module packages that MUST NEVER be filtered out
     * regardless of user configuration or corrupted preferences.
     */
    val PROTECTED_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.intentresolver",
        "com.google.android.intentresolver",
        "com.android.systemui",
        "com.oplus.resolver",
        "com.coloros.resolver",
        "io.github.snapboost"
    )

    private val PROTECTED_ACTIVITY_SUFFIXES: Set<String> = setOf(
        ".ResolverActivity",
        ".ChooserActivity",
        ".OplusResolverActivity",
        ".OplusChooserActivity",
        "com.android.internal.app.ResolverActivity",
        "com.android.internal.app.ChooserActivity"
    )

    data class FilterOutcome<T>(
        val result: List<T>,
        val hiddenCount: Int,
        val pinnedItemCount: Int,
        val changed: Boolean
    )

    fun isShareAction(action: String?): Boolean {
        return action == ACTION_SEND || action == ACTION_SEND_MULTIPLE
    }

    fun isProtectedPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return packageName.trim() in PROTECTED_PACKAGES
    }

    fun isProtectedTarget(packageName: String?, activityName: String? = null): Boolean {
        if (isProtectedPackage(packageName)) return true
        if (!activityName.isNullOrBlank()) {
            val trimmed = activityName.trim()
            if (PROTECTED_ACTIVITY_SUFFIXES.any { trimmed == it || trimmed.endsWith(it) }) {
                return true
            }
        }
        return false
    }

    /**
     * Fast-path gate determining whether a PackageManager queryIntentActivities call should
     * undergo share-sheet decluttering and favorite pinning.
     */
    fun shouldFilterIntent(
        action: String?,
        explicitPackage: String?,
        hasExplicitComponent: Boolean,
        callerIsSelf: Boolean,
        config: SnapBoostConfig
    ): Boolean {
        if (!config.enabled || !config.shareFilterEnabled) return false
        if (callerIsSelf) return false
        if (!isShareAction(action)) return false
        // Never interfere with explicit intents aimed at a specific component or package
        if (hasExplicitComponent || !explicitPackage.isNullOrEmpty()) return false
        if (config.shareBlacklist.isEmpty() && config.sharePinned.isEmpty()) return false
        return true
    }

    /**
     * Filters blacklisted share targets (while always preserving protected system pickers)
     * and moves pinned favorite packages to the front in user-specified pin order without
     * mutating ResolveInfo priority fields (avoiding AOSP ResolverListController.filterLowPriority pitfalls).
     */
    fun <T> filterAndOrderTargets(
        items: List<T>,
        config: SnapBoostConfig,
        packageExtractor: (T) -> String?,
        activityExtractor: (T) -> String? = { null }
    ): FilterOutcome<T> {
        if (items.isEmpty()) {
            return FilterOutcome(items, hiddenCount = 0, pinnedItemCount = 0, changed = false)
        }

        val pinRank = HashMap<String, Int>(config.sharePinned.size)
        config.sharePinned.forEachIndexed { idx, pkg ->
            if (pkg.isNotBlank() && !pinRank.containsKey(pkg)) {
                pinRank[pkg] = idx
            }
        }

        // Pinned packages take precedence over blacklist; protected packages can never be hidden.
        val effectiveBlacklist = if (config.shareBlacklist.isEmpty()) {
            emptySet()
        } else {
            config.shareBlacklist.filterTo(HashSet(config.shareBlacklist.size)) { pkg ->
                !isProtectedPackage(pkg) && !pinRank.containsKey(pkg)
            }
        }

        val pinnedBuckets = if (pinRank.isNotEmpty()) {
            Array(pinRank.size) { ArrayList<T>(2) }
        } else {
            emptyArray()
        }
        val normalItems = ArrayList<T>(items.size)
        var hiddenCount = 0
        var pinnedItemCount = 0

        for (item in items) {
            val pkg = packageExtractor(item)
            val act = activityExtractor(item)
            val isProtected = isProtectedTarget(pkg, act)
            if (!isProtected && !pkg.isNullOrEmpty() && pkg in effectiveBlacklist) {
                hiddenCount++
                continue
            }

            val rank = if (!pkg.isNullOrEmpty()) pinRank[pkg] else null
            if (rank != null && rank in pinnedBuckets.indices) {
                pinnedBuckets[rank].add(item)
                pinnedItemCount++
            } else {
                normalItems.add(item)
            }
        }

        val ordered = ArrayList<T>(items.size - hiddenCount)
        for (bucket in pinnedBuckets) {
            ordered.addAll(bucket)
        }
        ordered.addAll(normalItems)

        val changed = hiddenCount > 0 || !sameElementOrder(items, ordered)
        return FilterOutcome(
            result = if (changed) ordered else items,
            hiddenCount = hiddenCount,
            pinnedItemCount = pinnedItemCount,
            changed = changed
        )
    }

    private fun <T> sameElementOrder(original: List<T>, updated: List<T>): Boolean {
        if (original.size != updated.size) return false
        for (i in original.indices) {
            if (original[i] !== updated[i]) return false
        }
        return true
    }
}
