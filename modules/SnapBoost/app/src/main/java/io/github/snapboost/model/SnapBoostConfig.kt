package io.github.snapboost.model

import org.json.JSONArray

/**
 * Immutable configuration snapshot synchronized through RemotePreferences("snapboost_config").
 */
data class SnapBoostConfig(
    val enabled: Boolean = true,
    val screenshotAutoCopy: Boolean = true,
    val screenshotSilenceShutter: Boolean = true,
    val screenshotHapticTick: Boolean = true,
    val screenshotAutoCleanSec: Int = 0,
    val screenshotRecencyWindowMs: Long = PrefKeys.DEFAULT_RECENCY_MS,
    val shareFilterEnabled: Boolean = true,
    val shareBlacklist: Set<String> = emptySet(),
    val sharePinned: List<String> = emptyList(),
    val verboseLog: Boolean = false
)

/**
 * Supported auto-clean delay presets for temporary screenshots after auto-copy.
 */
enum class AutoCleanDelay(val seconds: Int, val labelZh: String, val shortLabelZh: String) {
    OFF(0, "关闭（永久保留相册原图）", "关闭"),
    SEC_30(30, "30 秒后自动删除临时截屏", "30 秒"),
    MIN_1(60, "1 分钟后自动删除临时截屏", "1 分钟"),
    MIN_5(300, "5 分钟后自动删除临时截屏", "5 分钟"),
    MIN_15(900, "15 分钟后自动删除临时截屏", "15 分钟");

    companion object {
        fun fromSeconds(seconds: Int): AutoCleanDelay {
            return entries.firstOrNull { it.seconds == seconds } ?: OFF
        }
    }
}

/**
 * Pure JVM JSON serialization/deserialization helpers for blacklist and pinned package rules.
 */
object ShareRuleCodec {

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)*$")

    fun isValidPackageName(pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        return PACKAGE_NAME_REGEX.matches(pkg.trim())
    }

    fun encodePackageList(packages: Collection<String>): String {
        val arr = JSONArray()
        val seen = LinkedHashSet<String>()
        for (raw in packages) {
            val trimmed = raw.trim()
            if (isValidPackageName(trimmed) && seen.add(trimmed)) {
                arr.put(trimmed)
            }
        }
        return arr.toString()
    }

    fun encodeBlacklist(packages: Collection<String>): String {
        val sanitized = packages
            .map { it.trim() }
            .filter { isValidPackageName(it) && !ShareSheetFilterLogic.isProtectedPackage(it) }
        return encodePackageList(sanitized)
    }

    fun decodePackageList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val result = ArrayList<String>(arr.length())
            val seen = HashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val raw = arr.optString(i, "").trim()
                if (isValidPackageName(raw) && seen.add(raw)) {
                    result.add(raw)
                }
            }
            result
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun decodeBlacklist(json: String?): Set<String> {
        val decoded = decodePackageList(json)
        if (decoded.isEmpty()) return emptySet()
        val result = LinkedHashSet<String>(decoded.size)
        for (pkg in decoded) {
            if (!ShareSheetFilterLogic.isProtectedPackage(pkg)) {
                result.add(pkg)
            }
        }
        return result
    }
}
