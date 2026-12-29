package io.github.appvault.model

/**
 * Curated one-tap rule presets tailored for ColorOS 16 / OnePlus Ace 5 Pro users.
 */
object PresetLibrary {

    enum class PresetType(val label: String) {
        PRIVACY_COMMON("隐私常用: 微信/QQ/支付宝/相册"),
        READING_KEEP_AWAKE("阅读常亮"),
        ALL_APPS_120HZ("全应用 120Hz")
    }

    /** Core defaults applied when matched against installed apps (or seeded if none installed). */
    val PRIVACY_CORE_PACKAGES: List<String> = listOf(
        "com.tencent.mm",                  // 微信
        "com.tencent.mobileqq",            // QQ
        "com.eg.android.AlipayGphone",     // 支付宝
        "com.coloros.gallery3d"            // ColorOS 相册
    )

    val PRIVACY_EXTENDED_PACKAGES: List<String> = PRIVACY_CORE_PACKAGES + listOf(
        "com.oneplus.gallery",             // 一加相册
        "com.oplus.gallery",               // OPlus 相册
        "com.google.android.apps.photos",  // Google 相册
        "org.telegram.messenger",          // Telegram
        "org.telegram.messenger.web",      // Telegram Direct
        "org.telegram.plus",               // Plus Messenger
        "com.tencent.wework",              // 企业微信
        "com.alibaba.android.rimet",       // 钉钉
        "com.ss.android.lark",             // 飞书
        "com.unionpay",                    // 云闪付
        "cmb.pb",                          // 招商银行
        "com.icbc",                        // 工商银行
        "com.chinamworld.main",            // 建设银行
        "com.android.bankabc",             // 农业银行
        "com.chinamworld.bocmbci",         // 中国银行
        "com.bankcomm.Bankcomm",           // 交通银行
        "com.pingan.paces.ccms",           // 平安口袋银行
        "com.coloros.note",                // 便签
        "com.oplus.encryption"             // 私密保险箱
    )

    val READING_CORE_PACKAGES: List<String> = listOf(
        "com.tencent.weread",              // 微信读书
        "com.qidian.QDReader",             // 起点读书
        "com.dragon.read",                 // 番茄免费小说
        "com.zhihu.android"                // 知乎
    )

    val READING_EXTENDED_PACKAGES: List<String> = READING_CORE_PACKAGES + listOf(
        "com.chaozh.iReaderFree",          // 掌阅
        "com.bilibili.comic",              // 哔哩哔哩漫画
        "com.amazon.kindle",               // Kindle
        "com.flyersoft.moonreader",        // 静读天下
        "com.flyersoft.moonreaderp",       // 静读天下 Pro
        "io.legado.app.release",           // 阅读 Legado
        "com.gedoor.monkeybook",           // 阅读 2.0
        "com.coloros.note",                // ColorOS 便签
        "md.obsidian",                     // Obsidian
        "notion.id",                       // Notion
        "com.autonavi.minimap",            // 高德地图
        "com.baidu.BaiduMap",              // 百度地图
        "com.xiachufang",                  // 下厨房
        "com.douban.frodo"                 // 豆瓣
    )

    data class PresetApplyResult(
        val config: AppVaultConfig,
        val matchedPackages: List<String>,
        val newlyEnabledCount: Int,
        val globalToggleState: Boolean? = null
    )

    /**
     * Applies a quick preset cleanly onto [currentConfig].
     * For package-based presets, intersects with [installedPackages] when non-empty; if no
     * installed app matches (e.g. emulator / clean test device), falls back to the preset's
     * core package set so the preset remains demonstrable and ready when apps are installed.
     */
    fun applyPreset(
        currentConfig: AppVaultConfig,
        preset: PresetType,
        installedPackages: Set<String>
    ): PresetApplyResult {
        return when (preset) {
            PresetType.PRIVACY_COMMON -> {
                val targets = selectTargets(
                    extended = PRIVACY_EXTENDED_PACKAGES,
                    core = PRIVACY_CORE_PACKAGES,
                    installedPackages = installedPackages
                )
                var newlyEnabled = 0
                val updates = targets.map { pkg ->
                    val existing = currentConfig.ruleFor(pkg)
                    if (!existing.recentsPrivacy) newlyEnabled++
                    existing.copy(recentsPrivacy = true)
                }
                PresetApplyResult(
                    config = currentConfig.copy(
                        globalEnabled = true,
                        recentsPrivacyEnabled = true
                    ).withMergedRules(updates),
                    matchedPackages = targets,
                    newlyEnabledCount = newlyEnabled
                )
            }

            PresetType.READING_KEEP_AWAKE -> {
                val targets = selectTargets(
                    extended = READING_EXTENDED_PACKAGES,
                    core = READING_CORE_PACKAGES,
                    installedPackages = installedPackages
                )
                var newlyEnabled = 0
                val updates = targets.map { pkg ->
                    val existing = currentConfig.ruleFor(pkg)
                    if (!existing.keepAwake) newlyEnabled++
                    existing.copy(keepAwake = true)
                }
                PresetApplyResult(
                    config = currentConfig.copy(
                        globalEnabled = true,
                        keepAwakeEnabled = true
                    ).withMergedRules(updates),
                    matchedPackages = targets,
                    newlyEnabledCount = newlyEnabled
                )
            }

            PresetType.ALL_APPS_120HZ -> {
                val nextState = !currentConfig.global120HzAllApps
                PresetApplyResult(
                    config = currentConfig.copy(
                        globalEnabled = true,
                        refreshRateEnabled = if (nextState) true else currentConfig.refreshRateEnabled,
                        global120HzAllApps = nextState
                    ),
                    matchedPackages = emptyList(),
                    newlyEnabledCount = if (nextState) 1 else 0,
                    globalToggleState = nextState
                )
            }
        }
    }

    private fun selectTargets(
        extended: List<String>,
        core: List<String>,
        installedPackages: Set<String>
    ): List<String> {
        if (installedPackages.isEmpty()) return core
        val installedMatches = extended.filter { it in installedPackages }
        return if (installedMatches.isNotEmpty()) installedMatches else core
    }
}
