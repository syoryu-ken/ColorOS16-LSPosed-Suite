package io.github.edgeaura.model

import android.content.SharedPreferences
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Available animated edge lighting styles rendered by EdgeAuraView.
 */
enum class AuraStyle(
    val key: String,
    val displayName: String,
    val subtitle: String
) {
    ORBIT_SWEEP(
        key = "orbit_sweep",
        displayName = "流光环绕",
        subtitle = "旋转 SweepGradient 霓虹沿屏幕圆角流畅环绕"
    ),
    DUAL_PULSE(
        key = "dual_pulse",
        displayName = "双侧呼吸波",
        subtitle = "左右曲面边缘柔和脉动光带与外晕呼吸"
    ),
    CHARGE_SURGE(
        key = "charge_surge",
        displayName = "充电流光涌动",
        subtitle = "能量流光自底部接口沿双侧涌动并在顶部汇合"
    ),
    TOP_HALO(
        key = "top_halo",
        displayName = "顶栏涟漪星环",
        subtitle = "聚焦顶部挖孔与上缘弧面的动态星环涟漪"
    );

    companion object {
        fun fromKey(key: String?): AuraStyle =
            entries.firstOrNull { it.key == key } ?: ORBIT_SWEEP
    }
}

/**
 * Curated multi-stop neon palettes designed for high-contrast OLED screens.
 * Every palette forms a closed loop (first == last) for seamless SweepGradient rotation.
 */
enum class AuraTheme(
    val key: String,
    val displayName: String,
    val accentColor: Int,
    private val stops: IntArray
) {
    AURORA(
        key = "aurora",
        displayName = "极光霓虹",
        accentColor = 0xFF00F5FF.toInt(),
        stops = intArrayOf(
            0xFF00F5FF.toInt(),
            0xFF7B2FFF.toInt(),
            0xFFFF2E93.toInt(),
            0xFF00FFA3.toInt(),
            0xFF00F5FF.toInt()
        )
    ),
    CYBERPUNK(
        key = "cyberpunk",
        displayName = "赛博青粉",
        accentColor = 0xFFFF00C8.toInt(),
        stops = intArrayOf(
            0xFF00F0FF.toInt(),
            0xFF00A8FF.toInt(),
            0xFFFF00C8.toInt(),
            0xFFFF2A85.toInt(),
            0xFF00F0FF.toInt()
        )
    ),
    WARM_AMBER(
        key = "warm_amber",
        displayName = "琥珀暖金",
        accentColor = 0xFFFF9F1C.toInt(),
        stops = intArrayOf(
            0xFFFFE066.toInt(),
            0xFFFF9F1C.toInt(),
            0xFFFF5400.toInt(),
            0xFFFFC300.toInt(),
            0xFFFFE066.toInt()
        )
    ),
    GLACIER_BLUE(
        key = "glacier_blue",
        displayName = "冰川极蓝",
        accentColor = 0xFF00B4D8.toInt(),
        stops = intArrayOf(
            0xFF90F1FF.toInt(),
            0xFF00B4D8.toInt(),
            0xFF0077FF.toInt(),
            0xFF48CAE4.toInt(),
            0xFF90F1FF.toInt()
        )
    ),
    EMERALD(
        key = "emerald",
        displayName = "翡翠生机",
        accentColor = 0xFF00E676.toInt(),
        stops = intArrayOf(
            0xFF64FFDA.toInt(),
            0xFF00E676.toInt(),
            0xFF00BFA5.toInt(),
            0xFF1DE9B6.toInt(),
            0xFF64FFDA.toInt()
        )
    ),
    CRIMSON(
        key = "crimson",
        displayName = "烈焰赤红",
        accentColor = 0xFFFF2A55.toInt(),
        stops = intArrayOf(
            0xFFFF6B6B.toInt(),
            0xFFFF0A54.toInt(),
            0xFFFF758F.toInt(),
            0xFFE50046.toInt(),
            0xFFFF6B6B.toInt()
        )
    );

    fun paletteColors(): IntArray = stops.copyOf()

    companion object {
        fun fromKey(key: String?): AuraTheme =
            entries.firstOrNull { it.key == key } ?: AURORA
    }
}

/**
 * Full user-configurable parameters synced between Module App and SystemUI via RemotePreferences.
 */
data class EdgeAuraConfig(
    val enabled: Boolean = DEFAULT_ENABLED,
    val notifyEnabled: Boolean = DEFAULT_NOTIFY_ENABLED,
    val chargeEnabled: Boolean = DEFAULT_CHARGE_ENABLED,
    val perAppColorEnabled: Boolean = DEFAULT_PER_APP_COLOR,
    val ignoreSilentOrOngoing: Boolean = DEFAULT_IGNORE_SILENT_ONGOING,
    val style: AuraStyle = AuraStyle.ORBIT_SWEEP,
    val theme: AuraTheme = AuraTheme.AURORA,
    val strokeWidthDp: Float = DEFAULT_STROKE_WIDTH_DP,
    val glowIntensity: Int = DEFAULT_GLOW_INTENSITY,
    val cornerRadiusDp: Float = DEFAULT_CORNER_RADIUS_DP,
    val speedMultiplier: Float = DEFAULT_SPEED_MULTIPLIER,
    val durationMs: Int = DEFAULT_DURATION_MS,
    val repeatCount: Int = DEFAULT_REPEAT_COUNT
) {
    companion object {
        const val DEFAULT_ENABLED = true
        const val DEFAULT_NOTIFY_ENABLED = true
        const val DEFAULT_CHARGE_ENABLED = true
        const val DEFAULT_PER_APP_COLOR = true
        const val DEFAULT_IGNORE_SILENT_ONGOING = true

        const val MIN_STROKE_WIDTH_DP = 2f
        const val MAX_STROKE_WIDTH_DP = 12f
        const val DEFAULT_STROKE_WIDTH_DP = 5.5f

        const val MIN_GLOW_INTENSITY = 0
        const val MAX_GLOW_INTENSITY = 100
        const val DEFAULT_GLOW_INTENSITY = 82

        const val MIN_CORNER_RADIUS_DP = 0f
        const val MAX_CORNER_RADIUS_DP = 64f
        const val DEFAULT_CORNER_RADIUS_DP = 42f // OnePlus Ace 5 Pro corner curvature

        const val MIN_SPEED_MULTIPLIER = 0.5f
        const val MAX_SPEED_MULTIPLIER = 2.5f
        const val DEFAULT_SPEED_MULTIPLIER = 1.0f

        const val MIN_DURATION_MS = 1500
        const val MAX_DURATION_MS = 8000
        const val DEFAULT_DURATION_MS = 3600

        const val MIN_REPEAT_COUNT = 1
        const val MAX_REPEAT_COUNT = 5
        const val DEFAULT_REPEAT_COUNT = 2

        val DEFAULT = EdgeAuraConfig()

        private fun safeClampFloat(value: Float, minVal: Float, maxVal: Float, fallback: Float): Float {
            if (!value.isFinite()) return fallback
            return value.coerceIn(minVal, maxVal)
        }
    }

    fun clamped(): EdgeAuraConfig = copy(
        strokeWidthDp = safeClampFloat(
            strokeWidthDp,
            MIN_STROKE_WIDTH_DP,
            MAX_STROKE_WIDTH_DP,
            DEFAULT_STROKE_WIDTH_DP
        ),
        glowIntensity = glowIntensity.coerceIn(MIN_GLOW_INTENSITY, MAX_GLOW_INTENSITY),
        cornerRadiusDp = safeClampFloat(
            cornerRadiusDp,
            MIN_CORNER_RADIUS_DP,
            MAX_CORNER_RADIUS_DP,
            DEFAULT_CORNER_RADIUS_DP
        ),
        speedMultiplier = safeClampFloat(
            speedMultiplier,
            MIN_SPEED_MULTIPLIER,
            MAX_SPEED_MULTIPLIER,
            DEFAULT_SPEED_MULTIPLIER
        ),
        durationMs = durationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS),
        repeatCount = repeatCount.coerceIn(MIN_REPEAT_COUNT, MAX_REPEAT_COUNT)
    )

    fun glowFraction(): Float = glowIntensity.coerceIn(0, 100) / 100f

    /**
     * Effective animation cycle speed factor: higher multiplier means faster sweeps/pulses.
     */
    fun effectiveCyclesForOneShot(): Float {
        val safeRepeat = repeatCount.coerceIn(MIN_REPEAT_COUNT, MAX_REPEAT_COUNT).toFloat()
        val safeSpeed = safeClampFloat(
            speedMultiplier,
            MIN_SPEED_MULTIPLIER,
            MAX_SPEED_MULTIPLIER,
            DEFAULT_SPEED_MULTIPLIER
        )
        return (safeRepeat * safeSpeed).coerceIn(0.5f, 12f)
    }
}

/**
 * Shared preference keys synchronized between the Module App and SystemUI via LSPosed RemotePreferences.
 */
object PrefKeys {
    const val PREF_GROUP = "edgeaura_prefs"

    const val ENABLED = "enabled"
    const val NOTIFY_ENABLED = "notify_enabled"
    const val CHARGE_ENABLED = "charge_enabled"
    const val PER_APP_COLOR_ENABLED = "per_app_color_enabled"
    const val IGNORE_SILENT_ONGOING = "ignore_silent_ongoing"

    const val STYLE = "style"
    const val THEME = "theme"
    const val STROKE_WIDTH_DP = "stroke_width_dp"
    const val GLOW_INTENSITY = "glow_intensity"
    const val CORNER_RADIUS_DP = "corner_radius_dp"
    const val SPEED_MULTIPLIER = "speed_multiplier"
    const val DURATION_MS = "duration_ms"
    const val REPEAT_COUNT = "repeat_count"

    // Remote trigger command keys for 1-tap SystemUI live testing
    const val CMD_TEST_SEQ = "cmd_test_seq"
    const val CMD_TEST_TYPE = "cmd_test_type"

    const val TEST_TYPE_NOTIFY = "notify"
    const val TEST_TYPE_CHARGE = "charge"
    const val TEST_TYPE_WECHAT = "wechat"
    const val TEST_TYPE_BILI = "bili"

    fun readConfig(prefs: SharedPreferences?): EdgeAuraConfig {
        if (prefs == null) return EdgeAuraConfig.DEFAULT
        return readConfigFromValues(
            enabled = prefs.getBoolean(ENABLED, EdgeAuraConfig.DEFAULT_ENABLED),
            notifyEnabled = prefs.getBoolean(NOTIFY_ENABLED, EdgeAuraConfig.DEFAULT_NOTIFY_ENABLED),
            chargeEnabled = prefs.getBoolean(CHARGE_ENABLED, EdgeAuraConfig.DEFAULT_CHARGE_ENABLED),
            perAppColorEnabled = prefs.getBoolean(PER_APP_COLOR_ENABLED, EdgeAuraConfig.DEFAULT_PER_APP_COLOR),
            ignoreSilentOrOngoing = prefs.getBoolean(
                IGNORE_SILENT_ONGOING,
                EdgeAuraConfig.DEFAULT_IGNORE_SILENT_ONGOING
            ),
            styleKey = prefs.getString(STYLE, AuraStyle.ORBIT_SWEEP.key),
            themeKey = prefs.getString(THEME, AuraTheme.AURORA.key),
            strokeWidthDp = prefs.getFloat(STROKE_WIDTH_DP, EdgeAuraConfig.DEFAULT_STROKE_WIDTH_DP),
            glowIntensity = prefs.getInt(GLOW_INTENSITY, EdgeAuraConfig.DEFAULT_GLOW_INTENSITY),
            cornerRadiusDp = prefs.getFloat(CORNER_RADIUS_DP, EdgeAuraConfig.DEFAULT_CORNER_RADIUS_DP),
            speedMultiplier = prefs.getFloat(SPEED_MULTIPLIER, EdgeAuraConfig.DEFAULT_SPEED_MULTIPLIER),
            durationMs = prefs.getInt(DURATION_MS, EdgeAuraConfig.DEFAULT_DURATION_MS),
            repeatCount = prefs.getInt(REPEAT_COUNT, EdgeAuraConfig.DEFAULT_REPEAT_COUNT)
        )
    }

    fun readConfigFromValues(
        enabled: Boolean = EdgeAuraConfig.DEFAULT_ENABLED,
        notifyEnabled: Boolean = EdgeAuraConfig.DEFAULT_NOTIFY_ENABLED,
        chargeEnabled: Boolean = EdgeAuraConfig.DEFAULT_CHARGE_ENABLED,
        perAppColorEnabled: Boolean = EdgeAuraConfig.DEFAULT_PER_APP_COLOR,
        ignoreSilentOrOngoing: Boolean = EdgeAuraConfig.DEFAULT_IGNORE_SILENT_ONGOING,
        styleKey: String? = AuraStyle.ORBIT_SWEEP.key,
        themeKey: String? = AuraTheme.AURORA.key,
        strokeWidthDp: Float = EdgeAuraConfig.DEFAULT_STROKE_WIDTH_DP,
        glowIntensity: Int = EdgeAuraConfig.DEFAULT_GLOW_INTENSITY,
        cornerRadiusDp: Float = EdgeAuraConfig.DEFAULT_CORNER_RADIUS_DP,
        speedMultiplier: Float = EdgeAuraConfig.DEFAULT_SPEED_MULTIPLIER,
        durationMs: Int = EdgeAuraConfig.DEFAULT_DURATION_MS,
        repeatCount: Int = EdgeAuraConfig.DEFAULT_REPEAT_COUNT
    ): EdgeAuraConfig = EdgeAuraConfig(
        enabled = enabled,
        notifyEnabled = notifyEnabled,
        chargeEnabled = chargeEnabled,
        perAppColorEnabled = perAppColorEnabled,
        ignoreSilentOrOngoing = ignoreSilentOrOngoing,
        style = AuraStyle.fromKey(styleKey),
        theme = AuraTheme.fromKey(themeKey),
        strokeWidthDp = strokeWidthDp,
        glowIntensity = glowIntensity,
        cornerRadiusDp = cornerRadiusDp,
        speedMultiplier = speedMultiplier,
        durationMs = durationMs,
        repeatCount = repeatCount
    ).clamped()

    fun writeConfig(editor: SharedPreferences.Editor, config: EdgeAuraConfig): SharedPreferences.Editor {
        val c = config.clamped()
        return editor
            .putBoolean(ENABLED, c.enabled)
            .putBoolean(NOTIFY_ENABLED, c.notifyEnabled)
            .putBoolean(CHARGE_ENABLED, c.chargeEnabled)
            .putBoolean(PER_APP_COLOR_ENABLED, c.perAppColorEnabled)
            .putBoolean(IGNORE_SILENT_ONGOING, c.ignoreSilentOrOngoing)
            .putString(STYLE, c.style.key)
            .putString(THEME, c.theme.key)
            .putFloat(STROKE_WIDTH_DP, c.strokeWidthDp)
            .putInt(GLOW_INTENSITY, c.glowIntensity)
            .putFloat(CORNER_RADIUS_DP, c.cornerRadiusDp)
            .putFloat(SPEED_MULTIPLIER, c.speedMultiplier)
            .putInt(DURATION_MS, c.durationMs)
            .putInt(REPEAT_COUNT, c.repeatCount)
    }
}

/**
 * Curated per-app smart color descriptor.
 */
data class AppBrandColor(
    val displayName: String,
    val primaryPackage: String,
    val colorInt: Int,
    val aliases: Set<String> = emptySet()
)

/**
 * Resolves notification source package names to curated neon brand colors and multi-stop palettes.
 * Implemented using pure integer ARGB math so it runs identically on Android and JVM unit tests.
 */
object AppColorResolver {

    val WECHAT = AppBrandColor("微信", "com.tencent.mm", 0xFF07C160.toInt())
    val QQ = AppBrandColor(
        "QQ",
        "com.tencent.mobileqq",
        0xFF12B7F5.toInt(),
        setOf("com.tencent.tim", "com.tencent.qqlite")
    )
    val BILIBILI = AppBrandColor(
        "哔哩哔哩",
        "tv.danmaku.bili",
        0xFFFB7299.toInt(),
        setOf("com.bilibili.app.in", "com.bilibili.comic")
    )
    val WEIBO = AppBrandColor(
        "微博",
        "com.sina.weibo",
        0xFFFF8200.toInt(),
        setOf("com.weico.international")
    )
    val ALIPAY = AppBrandColor("支付宝", "com.eg.android.AlipayGphone", 0xFF1677FF.toInt())
    val DOUYIN = AppBrandColor(
        "抖音",
        "com.ss.android.ugc.aweme",
        0xFFFE2C55.toInt(),
        setOf("com.ss.android.ugc.aweme.lite")
    )
    val TAOBAO = AppBrandColor("淘宝", "com.taobao.taobao", 0xFFFF5000.toInt())
    val NETEASE_MUSIC = AppBrandColor("网易云", "com.netease.cloudmusic", 0xFFE60026.toInt())
    val TELEGRAM = AppBrandColor(
        "Telegram",
        "org.telegram.messenger",
        0xFF26A5E4.toInt(),
        setOf(
            "org.telegram.messenger.web",
            "org.thunderdog.challegram",
            "tw.nekomimi.nekogram"
        )
    )
    val DISCORD = AppBrandColor("Discord", "com.discord", 0xFF5865F2.toInt())

    val CURATED_APPS: List<AppBrandColor> = listOf(
        WECHAT,
        QQ,
        BILIBILI,
        WEIBO,
        ALIPAY,
        DOUYIN,
        TAOBAO,
        NETEASE_MUSIC,
        TELEGRAM,
        DISCORD
    )

    private val packageToBrand: Map<String, AppBrandColor> = buildMap {
        for (entry in CURATED_APPS) {
            put(entry.primaryPackage, entry)
            for (alias in entry.aliases) {
                put(alias, entry)
            }
        }
    }

    fun resolveBrand(packageName: String?): AppBrandColor? {
        if (packageName.isNullOrBlank()) return null
        return packageToBrand[packageName.trim()]
    }

    fun resolveBrandColor(packageName: String?): Int? = resolveBrand(packageName)?.colorInt

    fun resolveAppDisplayName(packageName: String?): String? = resolveBrand(packageName)?.displayName

    /**
     * Generates a closed 5-stop luminous neon palette around a single brand ARGB color.
     */
    fun buildNeonPalette(brandColor: Int): IntArray {
        val opaque = brandColor or (0xFF shl 24)
        val highlight = blendToward(opaque, 0xFFFFFFFF.toInt(), 0.42f)
        val deepAccent = darkenRich(opaque, 0.72f)
        val shimmer = blendToward(opaque, 0xFFE0FFFF.toInt(), 0.24f)
        return intArrayOf(opaque, highlight, deepAccent, shimmer, opaque)
    }

    /**
     * Resolves the final gradient palette for an incoming notification based on user config.
     */
    fun resolveNotificationPalette(packageName: String?, config: EdgeAuraConfig): IntArray {
        if (config.perAppColorEnabled) {
            val brandColor = resolveBrandColor(packageName)
            if (brandColor != null) {
                return buildNeonPalette(brandColor)
            }
        }
        return config.theme.paletteColors()
    }

    internal fun blendToward(colorA: Int, colorB: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val rA = (colorA ushr 16) and 0xFF
        val gA = (colorA ushr 8) and 0xFF
        val bA = colorA and 0xFF
        val rB = (colorB ushr 16) and 0xFF
        val gB = (colorB ushr 8) and 0xFF
        val bB = colorB and 0xFF
        val r = (rA + (rB - rA) * t).roundToInt().coerceIn(0, 255)
        val g = (gA + (gB - gA) * t).roundToInt().coerceIn(0, 255)
        val b = (bA + (bB - bA) * t).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    internal fun darkenRich(color: Int, factor: Float): Int {
        val f = factor.coerceIn(0f, 1f)
        val r = (((color ushr 16) and 0xFF) * f).roundToInt().coerceIn(0, 255)
        val g = (((color ushr 8) and 0xFF) * f).roundToInt().coerceIn(0, 255)
        val b = ((color and 0xFF) * f).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * Battery-level color mapping for the Charge Surge animation.
 */
object ChargeColorMapper {

    enum class ChargeTier(val label: String) {
        LOW("低电量快充"),
        MEDIUM("中电量极速充"),
        HIGH("高电量涓流充"),
        FULL("满电充盈")
    }

    private val LOW_PALETTE = intArrayOf(
        0xFFFF3B30.toInt(),
        0xFFFF7A30.toInt(),
        0xFFFFB347.toInt(),
        0xFFFF2D55.toInt(),
        0xFFFF3B30.toInt()
    )

    private val MEDIUM_PALETTE = intArrayOf(
        0xFFFF9F1C.toInt(),
        0xFFFFD166.toInt(),
        0xFF00E5FF.toInt(),
        0xFFFFB703.toInt(),
        0xFFFF9F1C.toInt()
    )

    private val HIGH_PALETTE = intArrayOf(
        0xFF00E676.toInt(),
        0xFF00F5D4.toInt(),
        0xFF00BBF9.toInt(),
        0xFF1DE9B6.toInt(),
        0xFF00E676.toInt()
    )

    private val FULL_PALETTE = intArrayOf(
        0xFF00FFA3.toInt(),
        0xFF64FFDA.toInt(),
        0xFF39FF88.toInt(),
        0xFFA7FFEB.toInt(),
        0xFF00FFA3.toInt()
    )

    fun tierForBatteryLevel(level: Int): ChargeTier {
        if (level < 0) return ChargeTier.HIGH
        val clamped = level.coerceIn(0, 100)
        return when {
            clamped <= 20 -> ChargeTier.LOW
            clamped <= 59 -> ChargeTier.MEDIUM
            clamped <= 89 -> ChargeTier.HIGH
            else -> ChargeTier.FULL
        }
    }

    fun paletteForBatteryLevel(level: Int): IntArray = when (tierForBatteryLevel(level)) {
        ChargeTier.LOW -> LOW_PALETTE.copyOf()
        ChargeTier.MEDIUM -> MEDIUM_PALETTE.copyOf()
        ChargeTier.HIGH -> HIGH_PALETTE.copyOf()
        ChargeTier.FULL -> FULL_PALETTE.copyOf()
    }

    fun primaryColorForBatteryLevel(level: Int): Int = paletteForBatteryLevel(level)[0]
}

/**
 * Deduplicates rapid notification bursts and multi-hook duplicate arrivals within [windowMs] (default 600ms).
 */
class NotificationBurstFilter(
    val windowMs: Long = DEFAULT_BURST_WINDOW_MS,
    val sameKeyCooldownMs: Long = DEFAULT_SAME_KEY_COOLDOWN_MS
) {
    companion object {
        const val DEFAULT_BURST_WINDOW_MS = 600L
        const val DEFAULT_SAME_KEY_COOLDOWN_MS = 1500L
        private const val MAX_TRACKED_KEYS = 64
    }

    private var lastGlobalTriggerMs: Long = Long.MIN_VALUE
    private val recentKeys = LinkedHashMap<String, Long>()

    @Synchronized
    fun shouldAllow(packageName: String?, notifKey: String? = null, nowMs: Long): Boolean {
        if (packageName.isNullOrBlank()) return false

        // Guard against clock jumping backward
        if (lastGlobalTriggerMs != Long.MIN_VALUE && nowMs < lastGlobalTriggerMs) {
            lastGlobalTriggerMs = Long.MIN_VALUE
            recentKeys.clear()
        }

        val effectiveWindow = max(0L, windowMs)
        if (lastGlobalTriggerMs != Long.MIN_VALUE && (nowMs - lastGlobalTriggerMs) < effectiveWindow) {
            return false
        }

        if (!notifKey.isNullOrBlank()) {
            val prevKeyTs = recentKeys[notifKey]
            val keyWindow = max(effectiveWindow, sameKeyCooldownMs)
            if (prevKeyTs != null && (nowMs - prevKeyTs) < keyWindow) {
                return false
            }
        }

        lastGlobalTriggerMs = nowMs
        if (!notifKey.isNullOrBlank()) {
            recentKeys[notifKey] = nowMs
            pruneExpiredKeysLocked(nowMs, max(effectiveWindow, sameKeyCooldownMs))
        }
        return true
    }

    @Synchronized
    fun reset() {
        lastGlobalTriggerMs = Long.MIN_VALUE
        recentKeys.clear()
    }

    private fun pruneExpiredKeysLocked(nowMs: Long, expiryMs: Long) {
        val threshold = nowMs - max(expiryMs * 2L, 3000L)
        val iter = recentKeys.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.value < threshold || recentKeys.size > MAX_TRACKED_KEYS) {
                iter.remove()
            } else {
                break
            }
        }
    }
}

/**
 * Pure filtering logic for deciding whether an incoming notification should trigger EdgeAura.
 */
object NotificationFilterRules {
    const val FLAG_ONGOING_EVENT = 0x00000002
    const val FLAG_NO_CLEAR = 0x00000020
    const val FLAG_FOREGROUND_SERVICE = 0x00000040
    const val FLAG_GROUP_SUMMARY = 0x00000200

    // NotificationManager.IMPORTANCE_LOW = 2, IMPORTANCE_MIN = 1, IMPORTANCE_NONE = 0
    const val IMPORTANCE_LOW = 2

    private val INTERNAL_IGNORED_PACKAGES = setOf(
        "com.android.systemui",
        "android",
        "com.android.providers.downloads",
        "com.coloros.systemui"
    )

    fun isInternalSystemNoise(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return true
        return INTERNAL_IGNORED_PACKAGES.contains(packageName)
    }

    fun shouldIgnoreNotification(
        packageName: String?,
        flags: Int,
        isOngoing: Boolean,
        importance: Int? = null,
        isAmbientOrSilent: Boolean = false,
        ignoreSilentOrOngoing: Boolean = true
    ): Boolean {
        if (isInternalSystemNoise(packageName)) return true
        // Group summary notifications are container headers, never real individual alerts
        if ((flags and FLAG_GROUP_SUMMARY) != 0) return true

        if (!ignoreSilentOrOngoing) return false

        if (isOngoing) return true
        if ((flags and FLAG_ONGOING_EVENT) != 0) return true
        if ((flags and FLAG_FOREGROUND_SERVICE) != 0) return true
        if (isAmbientOrSilent) return true
        if (importance != null && importance <= IMPORTANCE_LOW) return true

        return false
    }

    fun computeEnvelopeAlpha(progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        val fadeInEnd = 0.12f
        val fadeOutStart = 0.78f
        return when {
            p < fadeInEnd -> {
                val t = p / fadeInEnd
                val inv = 1f - t
                1f - inv * inv * inv // ease-out cubic
            }
            p > fadeOutStart -> {
                val t = (p - fadeOutStart) / (1f - fadeOutStart)
                val eased = t * t * (3f - 2f * t) // smoothstep fade out
                min(1f, max(0f, 1f - eased))
            }
            else -> 1f
        }
    }
}
