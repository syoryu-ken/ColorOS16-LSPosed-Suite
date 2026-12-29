package io.github.appvault

import io.github.appvault.model.AppRule
import io.github.appvault.model.AppSearchFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSearchFilterTest {

    private val sampleEntries = listOf(
        AppSearchFilter.AppListEntry(
            packageName = "com.tencent.mm",
            label = "微信",
            isSystemApp = false,
            rule = AppRule("com.tencent.mm", recentsPrivacy = true, highRefreshRate = true)
        ),
        AppSearchFilter.AppListEntry(
            packageName = "com.tencent.weread",
            label = "微信读书",
            isSystemApp = false,
            rule = AppRule("com.tencent.weread", keepAwake = true)
        ),
        AppSearchFilter.AppListEntry(
            packageName = "com.eg.android.AlipayGphone",
            label = "支付宝",
            isSystemApp = false,
            rule = AppRule("com.eg.android.AlipayGphone", recentsPrivacy = true, keepAwake = true, highRefreshRate = true)
        ),
        AppSearchFilter.AppListEntry(
            packageName = "com.coloros.gallery3d",
            label = "相册",
            isSystemApp = true,
            rule = AppRule("com.coloros.gallery3d", recentsPrivacy = true)
        ),
        AppSearchFilter.AppListEntry(
            packageName = "com.android.settings",
            label = "设置",
            isSystemApp = true,
            rule = AppRule("com.android.settings")
        ),
        AppSearchFilter.AppListEntry(
            packageName = "com.example.notes",
            label = "Alpha Notes",
            isSystemApp = false,
            rule = AppRule("com.example.notes")
        )
    )

    @Test
    fun `configured apps sort first by rule count, then alphabetically`() {
        val result = AppSearchFilter.filterAndSort(
            entries = sampleEntries,
            query = "",
            tab = AppSearchFilter.FilterTab.ALL,
            showSystemApps = false
        )
        // com.android.settings hidden (unconfigured system app), but com.coloros.gallery3d kept because it has a rule!
        assertEquals(
            listOf(
                "com.eg.android.AlipayGphone", // 3 rules
                "com.tencent.mm",              // 2 rules
                "com.tencent.weread",          // 1 rule, label "微信读书"
                "com.coloros.gallery3d",       // 1 rule, label "相册"
                "com.example.notes"            // 0 rules
            ),
            result.map { it.packageName }
        )
    }

    @Test
    fun `showSystemApps reveals unconfigured system packages`() {
        val result = AppSearchFilter.filterAndSort(
            entries = sampleEntries,
            query = "",
            tab = AppSearchFilter.FilterTab.ALL,
            showSystemApps = true
        )
        assertEquals(6, result.size)
        assertTrue(result.any { it.packageName == "com.android.settings" })
    }

    @Test
    fun `filter tabs isolate each rule category accurately`() {
        val configured = AppSearchFilter.filterAndSort(
            sampleEntries, "", AppSearchFilter.FilterTab.CONFIGURED, showSystemApps = true
        )
        assertEquals(4, configured.size)

        val privacy = AppSearchFilter.filterAndSort(
            sampleEntries, "", AppSearchFilter.FilterTab.RECENTS_PRIVACY, showSystemApps = false
        )
        assertEquals(
            setOf("com.eg.android.AlipayGphone", "com.tencent.mm", "com.coloros.gallery3d"),
            privacy.map { it.packageName }.toSet()
        )

        val awake = AppSearchFilter.filterAndSort(
            sampleEntries, "", AppSearchFilter.FilterTab.KEEP_AWAKE, showSystemApps = false
        )
        assertEquals(
            setOf("com.eg.android.AlipayGphone", "com.tencent.weread"),
            awake.map { it.packageName }.toSet()
        )

        val highHz = AppSearchFilter.filterAndSort(
            sampleEntries, "", AppSearchFilter.FilterTab.HIGH_REFRESH, showSystemApps = false
        )
        assertEquals(
            setOf("com.eg.android.AlipayGphone", "com.tencent.mm"),
            highHz.map { it.packageName }.toSet()
        )
    }

    @Test
    fun `query filters by label or package name case-insensitively with whitespace trimming`() {
        val byChineseLabel = AppSearchFilter.filterAndSort(
            sampleEntries, "  微信 ", AppSearchFilter.FilterTab.ALL, showSystemApps = false
        )
        assertEquals(listOf("com.tencent.mm", "com.tencent.weread"), byChineseLabel.map { it.packageName })

        val byPackageName = AppSearchFilter.filterAndSort(
            sampleEntries, "ALIPAY", AppSearchFilter.FilterTab.ALL, showSystemApps = false
        )
        assertEquals(listOf("com.eg.android.AlipayGphone"), byPackageName.map { it.packageName })

        val byEnglishLabel = AppSearchFilter.filterAndSort(
            sampleEntries, "alpha", AppSearchFilter.FilterTab.ALL, showSystemApps = false
        )
        assertEquals(listOf("com.example.notes"), byEnglishLabel.map { it.packageName })

        val noMatch = AppSearchFilter.filterAndSort(
            sampleEntries, "nonexistent_xyz", AppSearchFilter.FilterTab.ALL, showSystemApps = true
        )
        assertTrue(noMatch.isEmpty())
    }
}
