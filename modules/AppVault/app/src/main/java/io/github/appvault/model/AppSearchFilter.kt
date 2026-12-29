package io.github.appvault.model

import java.util.Locale

/**
 * Pure search & filter logic for the installed app picker and per-app rule list.
 */
object AppSearchFilter {

    enum class FilterTab(val label: String) {
        ALL("全部应用"),
        CONFIGURED("已配置"),
        RECENTS_PRIVACY("隐私保护"),
        KEEP_AWAKE("保持常亮"),
        HIGH_REFRESH("高刷 120Hz")
    }

    data class AppListEntry(
        val packageName: String,
        val label: String,
        val isSystemApp: Boolean,
        val rule: AppRule,
        val isInstalled: Boolean = true
    )

    fun filterAndSort(
        entries: List<AppListEntry>,
        query: String,
        tab: FilterTab,
        showSystemApps: Boolean
    ): List<AppListEntry> {
        val needle = query.trim().lowercase(Locale.ROOT)

        return entries
            .asSequence()
            .filter { entry ->
                // Always keep entries with explicit rules visible even if system app toggle is off
                if (entry.isSystemApp && !showSystemApps && !entry.rule.hasAnyRule) {
                    return@filter false
                }
                when (tab) {
                    FilterTab.ALL -> true
                    FilterTab.CONFIGURED -> entry.rule.hasAnyRule
                    FilterTab.RECENTS_PRIVACY -> entry.rule.recentsPrivacy
                    FilterTab.KEEP_AWAKE -> entry.rule.keepAwake
                    FilterTab.HIGH_REFRESH -> entry.rule.highRefreshRate
                }
            }
            .filter { entry ->
                if (needle.isEmpty()) return@filter true
                entry.label.lowercase(Locale.ROOT).contains(needle) ||
                    entry.packageName.lowercase(Locale.ROOT).contains(needle)
            }
            .sortedWith(
                compareByDescending<AppListEntry> { it.rule.hasAnyRule }
                    .thenByDescending {
                        (if (it.rule.recentsPrivacy) 1 else 0) +
                            (if (it.rule.keepAwake) 1 else 0) +
                            (if (it.rule.highRefreshRate) 1 else 0)
                    }
                    .thenBy { it.label.lowercase(Locale.ROOT) }
                    .thenBy { it.packageName }
            )
            .toList()
    }
}
