package io.github.screentone.model

import org.json.JSONObject
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shared preference keys, broadcast actions, and scope constants for ScreenTone.
 */
object PrefKeys {
    const val PREF_GROUP = "screentone_config"

    const val SCOPE_SYSTEM = "system"
    const val SCOPE_SYSTEMUI = "com.android.systemui"

    const val MASTER_ENABLED = "master_enabled"
    const val ACTIVE_PRESET = "active_preset"
    const val DIM_INTENSITY = "dim_intensity"
    const val WARMTH_INTENSITY = "warmth_intensity"

    const val NIGHT_SCHEDULE_ENABLED = "night_schedule_enabled"
    const val NIGHT_START_MIN = "night_start_min"
    const val NIGHT_END_MIN = "night_end_min"
    const val NIGHT_PRESET = "night_preset"
    const val NIGHT_DIM_INTENSITY = "night_dim_intensity"
    const val NIGHT_WARMTH_INTENSITY = "night_warmth_intensity"

    const val PER_APP_ENABLED = "per_app_enabled"
    const val APP_POLICIES_JSON = "app_policies_json"
    const val POLICIES_INITIALIZED = "policies_initialized"
    const val BOOST_BRIGHTNESS_FLOOR = "boost_brightness_floor"

    const val DEBUG_LOG = "debug_log"

    // Cross-process notifications between system_server, com.android.systemui, and module UI/Tile
    const val ACTION_FOREGROUND_APP = "io.github.screentone.ACTION_FOREGROUND_APP"
    const val ACTION_REFRESH_CONFIG = "io.github.screentone.ACTION_REFRESH_CONFIG"
    const val EXTRA_PACKAGE = "package"
    const val EXTRA_MASTER_ENABLED = "master_enabled"
    const val EXTRA_PRESET = "preset"
    const val EXTRA_DIM_INTENSITY = "dim_intensity"
    const val EXTRA_WARMTH_INTENSITY = "warmth_intensity"
}

/**
 * Five curated color temperature & extra-dim presets tuned for OLED displays on ColorOS 16.
 */
enum class TonePreset(
    val key: String,
    val titleZh: String,
    val subtitleEn: String,
    val descriptionZh: String,
    val defaultDim: Int,
    val defaultWarmth: Int,
    val tintR: Int,
    val tintG: Int,
    val tintB: Int,
    val maxTintAlpha: Float,
    val targetKelvinAtFull: Int,
    val swatchColorRgb: Int
) {
    EXTRA_DIM(
        key = "extra_dim",
        titleZh = "深夜极暗",
        subtitleEn = "Pure Extra Dim",
        descriptionZh = "纯净无色偏硬件级降亮滤层，保留自然色彩同时消除深夜刺眼感",
        defaultDim = 42,
        defaultWarmth = 0,
        tintR = 16,
        tintG = 18,
        tintB = 24,
        maxTintAlpha = 0.08f,
        targetKelvinAtFull = 6500,
        swatchColorRgb = 0xFF2B303C.toInt()
    ),
    PAPER_WARM(
        key = "paper_warm",
        titleZh = "纸质暖黄",
        subtitleEn = "Paper Warm 2700K",
        descriptionZh = "仿电子书纸面 2700K 柔和暖黄，适合长文阅读、新闻与夜间浏览",
        defaultDim = 18,
        defaultWarmth = 58,
        tintR = 255,
        tintG = 196,
        tintB = 112,
        maxTintAlpha = 0.34f,
        targetKelvinAtFull = 2700,
        swatchColorRgb = 0xFFFFC978.toInt()
    ),
    AMBER_NIGHT(
        key = "amber_night",
        titleZh = "琥珀护眼",
        subtitleEn = "Amber Night 2200K",
        descriptionZh = "深度 2200K 琥珀色温削减高能蓝光，睡前放松舒缓双目",
        defaultDim = 30,
        defaultWarmth = 78,
        tintR = 255,
        tintG = 142,
        tintB = 46,
        maxTintAlpha = 0.44f,
        targetKelvinAtFull = 2200,
        swatchColorRgb = 0xFFFF9638.toInt()
    ),
    SOFT_SAGE(
        key = "soft_sage",
        titleZh = "柔绿护目",
        subtitleEn = "Soft Sage",
        descriptionZh = "温和豆沙护目柔绿，平衡对比度，适合文档、表格与代码阅读",
        defaultDim = 16,
        defaultWarmth = 48,
        tintR = 158,
        tintG = 220,
        tintB = 166,
        maxTintAlpha = 0.28f,
        targetKelvinAtFull = 5100,
        swatchColorRgb = 0xFF8CD397.toInt()
    ),
    COOL_CRISP(
        key = "cool_crisp",
        titleZh = "冷清锐白",
        subtitleEn = "Cool Crisp",
        descriptionZh = "清透微冷色调校正低亮度屏显偏黄，兼顾轻量防眩降亮",
        defaultDim = 14,
        defaultWarmth = 42,
        tintR = 164,
        tintG = 208,
        tintB = 255,
        maxTintAlpha = 0.24f,
        targetKelvinAtFull = 7600,
        swatchColorRgb = 0xFF8EC5FF.toInt()
    );

    companion object {
        fun fromKey(key: String?): TonePreset =
            entries.firstOrNull { it.key == key } ?: PAPER_WARM
    }
}

/**
 * Per-app display override modes enforced by PerAppDisplayHook (system_server)
 * and ToneOverlayController (com.android.systemui).
 */
enum class AppDisplayPolicy(
    val key: String,
    val titleZh: String,
    val shortBadgeZh: String,
    val descriptionZh: String
) {
    FOLLOW_GLOBAL(
        key = "follow_global",
        titleZh = "跟随全局",
        shortBadgeZh = "全局",
        descriptionZh = "遵循当前全局极暗/护眼开关与夜间计划"
    ),
    ORIGINAL_COLOR(
        key = "original_color",
        titleZh = "原彩豁免模式",
        shortBadgeZh = "原彩豁免",
        descriptionZh = "进入应用时自动暂停暖色与极暗滤层，保证相册/相机/视频 100% 准确显色"
    ),
    PAPER_READING(
        key = "paper_reading",
        titleZh = "纸质护眼模式",
        shortBadgeZh = "纸质护眼",
        descriptionZh = "进入阅读/小说/浏览器应用时自动叠加 2700K 柔和纸质暖黄护眼层"
    ),
    HIGH_BRIGHTNESS(
        key = "high_brightness",
        titleZh = "高亮锁定模式",
        shortBadgeZh = "高亮锁定",
        descriptionZh = "进入户外地图/扫码支付应用时暂停滤镜并自动提升亮度至设定下限，退出即还原"
    );

    companion object {
        fun fromKey(key: String?): AppDisplayPolicy =
            entries.firstOrNull { it.key == key } ?: FOLLOW_GLOBAL
    }
}

/**
 * Complete user configuration snapshot.
 */
data class ScreenToneConfig(
    val masterEnabled: Boolean = false,
    val activePreset: TonePreset = TonePreset.PAPER_WARM,
    val dimIntensity: Int = 22,
    val warmthIntensity: Int = 58,
    val nightScheduleEnabled: Boolean = true,
    val nightStartMinute: Int = 22 * 60 + 30, // 22:30
    val nightEndMinute: Int = 6 * 60 + 30,    // 06:30
    val nightPreset: TonePreset = TonePreset.AMBER_NIGHT,
    val nightDimIntensity: Int = 30,
    val nightWarmthIntensity: Int = 72,
    val perAppEnabled: Boolean = true,
    val appPolicies: Map<String, AppDisplayPolicy> = PolicyStore.DEFAULT_APP_POLICIES,
    val boostBrightnessFloor: Int = ToneFilterMath.DEFAULT_BOOST_BRIGHTNESS,
    val debugLog: Boolean = true
) {
    fun sanitized(): ScreenToneConfig = copy(
        dimIntensity = ToneFilterMath.sanitizeDimPercent(dimIntensity),
        warmthIntensity = ToneFilterMath.sanitizeWarmthPercent(warmthIntensity),
        nightStartMinute = NightScheduleEvaluator.normalizeMinute(nightStartMinute),
        nightEndMinute = NightScheduleEvaluator.normalizeMinute(nightEndMinute),
        nightDimIntensity = ToneFilterMath.sanitizeDimPercent(nightDimIntensity),
        nightWarmthIntensity = ToneFilterMath.sanitizeWarmthPercent(nightWarmthIntensity),
        boostBrightnessFloor = ToneFilterMath.sanitizeBoostBrightness(boostBrightnessFloor)
    )
}

/**
 * Detailed output of ARGB tint + dim composition with safety telemetry.
 */
data class OverlayCompositionStats(
    val argb: Int,
    val clampedDimPercent: Int,
    val clampedWarmthPercent: Int,
    val rawCombinedAlpha: Float,
    val effectiveAlpha: Float,
    val effectiveAlphaPercent: Int,
    val safetyCapTriggered: Boolean,
    val estimatedKelvin: Int
)

/**
 * Safety-capped ARGB composition math.
 *
 * Anti-blackout guarantees:
 * 1. User dimming slider & persisted dim values are hard-capped to [0, 70]%.
 * 2. Final Porter-Duff SRC_OVER combined overlay opacity is hard-capped to <= 75% (alpha byte <= 191/255).
 *    The screen can NEVER be pitched completely black under any combination of preset/slider/pref tampering.
 */
object ToneFilterMath {
    const val MAX_USER_DIM_PERCENT = 70
    const val MAX_WARMTH_PERCENT = 100
    const val MAX_OVERLAY_ALPHA = 0.75f
    const val MAX_OVERLAY_ALPHA_BYTE = 191 // floor(0.75 * 255) = 191 (74.90% <= 75%)

    const val MIN_BOOST_BRIGHTNESS = 50
    const val MAX_BOOST_BRIGHTNESS = 100
    const val DEFAULT_BOOST_BRIGHTNESS = 85

    private const val NEUTRAL_KELVIN = 6500

    fun sanitizeDimPercent(dimPercent: Int): Int =
        dimPercent.coerceIn(0, MAX_USER_DIM_PERCENT)

    fun sanitizeWarmthPercent(warmthPercent: Int): Int =
        warmthPercent.coerceIn(0, MAX_WARMTH_PERCENT)

    fun sanitizeBoostBrightness(percent: Int): Int =
        percent.coerceIn(MIN_BOOST_BRIGHTNESS, MAX_BOOST_BRIGHTNESS)

    /**
     * Defense-in-depth safety clamp applied right before rendering any overlay color.
     */
    fun clampOverlayArgbSafety(argb: Int): Int {
        val alpha = (argb ushr 24) and 0xFF
        val safeAlpha = min(alpha, MAX_OVERLAY_ALPHA_BYTE)
        return (safeAlpha shl 24) or (argb and 0x00FFFFFF)
    }

    /**
     * Composes black dimming layer (alpha = dimPercent/100) over preset color tint layer
     * (alpha = preset.maxTintAlpha * warmthPercent/100) using Porter-Duff SRC_OVER into a single
     * lightweight ARGB color with strict <= 75% opacity cap.
     */
    fun composeOverlayArgb(preset: TonePreset, dimPercent: Int, warmthPercent: Int): Int =
        computeOverlayStats(preset, dimPercent, warmthPercent).argb

    fun computeOverlayStats(
        preset: TonePreset,
        dimPercent: Int,
        warmthPercent: Int
    ): OverlayCompositionStats {
        val safeDim = sanitizeDimPercent(dimPercent)
        val safeWarmth = sanitizeWarmthPercent(warmthPercent)

        val dimAlpha = safeDim / 100f
        val warmthFrac = safeWarmth / 100f
        val tintAlpha = (preset.maxTintAlpha * warmthFrac).coerceIn(0f, 1f)

        val rawCombinedAlpha = dimAlpha + tintAlpha * (1f - dimAlpha)
        val safetyCapTriggered = rawCombinedAlpha > MAX_OVERLAY_ALPHA
        val effectiveAlpha = min(rawCombinedAlpha, MAX_OVERLAY_ALPHA).coerceIn(0f, MAX_OVERLAY_ALPHA)

        val estimatedKelvin = (
            NEUTRAL_KELVIN + (preset.targetKelvinAtFull - NEUTRAL_KELVIN) * warmthFrac
            ).roundToInt()

        if (rawCombinedAlpha <= 0.0001f || effectiveAlpha <= 0.0001f) {
            return OverlayCompositionStats(
                argb = 0,
                clampedDimPercent = safeDim,
                clampedWarmthPercent = safeWarmth,
                rawCombinedAlpha = 0f,
                effectiveAlpha = 0f,
                effectiveAlphaPercent = 0,
                safetyCapTriggered = false,
                estimatedKelvin = estimatedKelvin
            )
        }

        // Preserve chromaticity ratio of the SRC_OVER result even when total alpha is safety-capped.
        val tintWeight = ((1f - dimAlpha) * tintAlpha) / rawCombinedAlpha
        val outR = (preset.tintR * tintWeight).roundToInt().coerceIn(0, 255)
        val outG = (preset.tintG * tintWeight).roundToInt().coerceIn(0, 255)
        val outB = (preset.tintB * tintWeight).roundToInt().coerceIn(0, 255)
        val outA = (effectiveAlpha * 255f).roundToInt().coerceIn(0, MAX_OVERLAY_ALPHA_BYTE)

        val argb = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
        val finalAlphaFloat = outA / 255f

        return OverlayCompositionStats(
            argb = argb,
            clampedDimPercent = safeDim,
            clampedWarmthPercent = safeWarmth,
            rawCombinedAlpha = rawCombinedAlpha,
            effectiveAlpha = finalAlphaFloat,
            effectiveAlphaPercent = (finalAlphaFloat * 100f).roundToInt(),
            safetyCapTriggered = safetyCapTriggered,
            estimatedKelvin = estimatedKelvin
        )
    }

    /**
     * Interpolates two ARGB colors channel-by-channel for smooth overlay transitions
     * while enforcing the 75% safety cap on the output.
     */
    fun lerpArgb(startArgb: Int, endArgb: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val sa = (startArgb ushr 24) and 0xFF
        val sr = (startArgb ushr 16) and 0xFF
        val sg = (startArgb ushr 8) and 0xFF
        val sb = startArgb and 0xFF

        val ea = (endArgb ushr 24) and 0xFF
        val er = (endArgb ushr 16) and 0xFF
        val eg = (endArgb ushr 8) and 0xFF
        val eb = endArgb and 0xFF

        val a = (sa + (ea - sa) * t).roundToInt().coerceIn(0, MAX_OVERLAY_ALPHA_BYTE)
        val r = (sr + (er - sr) * t).roundToInt().coerceIn(0, 255)
        val g = (sg + (eg - sg) * t).roundToInt().coerceIn(0, 255)
        val b = (sb + (eb - sb) * t).roundToInt().coerceIn(0, 255)

        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/**
 * Evaluates daily and midnight-crossing schedules (e.g., 22:30 -> 06:30).
 */
object NightScheduleEvaluator {
    const val MINUTES_PER_DAY = 24 * 60

    fun normalizeMinute(minute: Int): Int {
        val m = minute % MINUTES_PER_DAY
        return if (m < 0) m + MINUTES_PER_DAY else m
    }

    fun toMinuteOfDay(hour24: Int, minute: Int): Int =
        normalizeMinute(hour24 * 60 + minute)

    fun isInNightWindow(
        enabled: Boolean,
        startMinute: Int,
        endMinute: Int,
        currentMinute: Int
    ): Boolean {
        if (!enabled) return false
        val start = normalizeMinute(startMinute)
        val end = normalizeMinute(endMinute)
        val now = normalizeMinute(currentMinute)
        if (start == end) return false
        return if (start < end) {
            now in start until end
        } else {
            // Midnight-crossing window, e.g., 22:30 (1350) -> 06:30 (390)
            now >= start || now < end
        }
    }

    fun formatMinute(minute: Int): String {
        val norm = normalizeMinute(minute)
        val h = norm / 60
        val m = norm % 60
        return "%02d:%02d".format(h, m)
    }
}

/**
 * Curated default per-app policies + pure-Kotlin JSON serialization.
 */
object PolicyStore {

    val DEFAULT_APP_POLICIES: Map<String, AppDisplayPolicy> = linkedMapOf(
        // 原彩豁免模式：相册、相机、视频平台
        "com.coloros.gallery3d" to AppDisplayPolicy.ORIGINAL_COLOR,
        "com.oneplus.gallery" to AppDisplayPolicy.ORIGINAL_COLOR,
        "com.oplus.camera" to AppDisplayPolicy.ORIGINAL_COLOR,
        "tv.danmaku.bili" to AppDisplayPolicy.ORIGINAL_COLOR,
        "com.google.android.apps.photos" to AppDisplayPolicy.ORIGINAL_COLOR,
        // 纸质护眼模式：阅读、小说、浏览器
        "com.tencent.weread" to AppDisplayPolicy.PAPER_READING,
        "com.dragon.read" to AppDisplayPolicy.PAPER_READING,
        "com.qidian.QDReader" to AppDisplayPolicy.PAPER_READING,
        "com.chaozh.iReaderFree" to AppDisplayPolicy.PAPER_READING,
        "com.heytap.browser" to AppDisplayPolicy.PAPER_READING,
        // 高亮锁定模式：户外地图、扫码支付
        "com.autonavi.minimap" to AppDisplayPolicy.HIGH_BRIGHTNESS,
        "com.baidu.BaiduMap" to AppDisplayPolicy.HIGH_BRIGHTNESS,
        "com.eg.android.AlipayGphone" to AppDisplayPolicy.HIGH_BRIGHTNESS
    )

    val KNOWN_APP_LABELS: Map<String, String> = mapOf(
        "com.coloros.gallery3d" to "ColorOS 相册",
        "com.oneplus.gallery" to "一加相册",
        "com.oplus.camera" to "系统相机",
        "tv.danmaku.bili" to "哔哩哔哩",
        "com.google.android.apps.photos" to "Google 相册",
        "com.tencent.weread" to "微信读书",
        "com.dragon.read" to "番茄免费小说",
        "com.qidian.QDReader" to "起点读书",
        "com.chaozh.iReaderFree" to "掌阅",
        "com.heytap.browser" to "系统浏览器",
        "com.autonavi.minimap" to "高德地图",
        "com.baidu.BaiduMap" to "百度地图",
        "com.eg.android.AlipayGphone" to "支付宝"
    )

    /**
     * System overlays/permission sheets/IMEs that briefly gain focus without changing the user's actual app.
     */
    val IGNORED_TRANSIENT_PACKAGES: Set<String> = setOf(
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.oplus.gesture",
        "com.coloros.floatassistant",
        "com.oplus.screenshot",
        "com.oplus.exsystemservice",
        "com.sohu.inputmethod.sogou.oplus",
        "com.baidu.input_oppo",
        "com.google.android.inputmethod.latin"
    )

    fun isTransientOverlayPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return true
        return IGNORED_TRANSIENT_PACKAGES.contains(packageName)
    }

    fun toJson(policies: Map<String, AppDisplayPolicy>): String {
        val obj = JSONObject()
        policies.entries
            .sortedBy { it.key }
            .forEach { (pkg, policy) ->
                if (pkg.isNotBlank() && policy != AppDisplayPolicy.FOLLOW_GLOBAL) {
                    obj.put(pkg.trim(), policy.key)
                }
            }
        return obj.toString()
    }

    fun fromJson(json: String?): Map<String, AppDisplayPolicy> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(json)
            val result = linkedMapOf<String, AppDisplayPolicy>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next().trim()
                if (pkg.isEmpty()) continue
                val policy = AppDisplayPolicy.fromKey(obj.optString(pkg, ""))
                if (policy != AppDisplayPolicy.FOLLOW_GLOBAL) {
                    result[pkg] = policy
                }
            }
            result
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    fun resolvePolicy(
        policies: Map<String, AppDisplayPolicy>,
        packageName: String?
    ): AppDisplayPolicy {
        if (packageName.isNullOrBlank()) return AppDisplayPolicy.FOLLOW_GLOBAL
        return policies[packageName] ?: AppDisplayPolicy.FOLLOW_GLOBAL
    }
}

enum class EffectiveModeSource {
    DISABLED,
    GLOBAL_MANUAL,
    NIGHT_SCHEDULE,
    APP_ORIGINAL_COLOR,
    APP_PAPER_READING,
    APP_HIGH_BRIGHTNESS
}

/**
 * Resolved runtime display instruction consumed by both ToneOverlayController and PerAppDisplayHook.
 */
data class EffectiveDisplayState(
    val overlayActive: Boolean,
    val overlayArgb: Int,
    val activePreset: TonePreset?,
    val effectiveDimPercent: Int,
    val effectiveWarmthPercent: Int,
    val boostBrightnessFloor: Int?,
    val appliedAppPolicy: AppDisplayPolicy,
    val foregroundPackage: String?,
    val source: EffectiveModeSource,
    val reasonZh: String
)

/**
 * Single deterministic state resolver shared by SystemUI overlay, system_server hook, and UI preview.
 */
object DisplayStateResolver {

    private const val PAPER_POLICY_MIN_WARMTH = 62
    private const val PAPER_POLICY_DEFAULT_DIM = 14

    fun resolve(
        config: ScreenToneConfig,
        currentMinuteOfDay: Int,
        foregroundPackage: String? = null
    ): EffectiveDisplayState {
        val safeCfg = config.sanitized()
        val inNightWindow = NightScheduleEvaluator.isInNightWindow(
            enabled = safeCfg.nightScheduleEnabled,
            startMinute = safeCfg.nightStartMinute,
            endMinute = safeCfg.nightEndMinute,
            currentMinute = currentMinuteOfDay
        )

        val appPolicy = if (safeCfg.perAppEnabled && !foregroundPackage.isNullOrBlank()) {
            PolicyStore.resolvePolicy(safeCfg.appPolicies, foregroundPackage)
        } else {
            AppDisplayPolicy.FOLLOW_GLOBAL
        }

        // 1. Per-App policy takes highest priority
        when (appPolicy) {
            AppDisplayPolicy.ORIGINAL_COLOR -> {
                return EffectiveDisplayState(
                    overlayActive = false,
                    overlayArgb = 0,
                    activePreset = null,
                    effectiveDimPercent = 0,
                    effectiveWarmthPercent = 0,
                    boostBrightnessFloor = null,
                    appliedAppPolicy = AppDisplayPolicy.ORIGINAL_COLOR,
                    foregroundPackage = foregroundPackage,
                    source = EffectiveModeSource.APP_ORIGINAL_COLOR,
                    reasonZh = "原彩豁免模式（暂停滤镜）"
                )
            }

            AppDisplayPolicy.HIGH_BRIGHTNESS -> {
                val floor = ToneFilterMath.sanitizeBoostBrightness(safeCfg.boostBrightnessFloor)
                return EffectiveDisplayState(
                    overlayActive = false,
                    overlayArgb = 0,
                    activePreset = null,
                    effectiveDimPercent = 0,
                    effectiveWarmthPercent = 0,
                    boostBrightnessFloor = floor,
                    appliedAppPolicy = AppDisplayPolicy.HIGH_BRIGHTNESS,
                    foregroundPackage = foregroundPackage,
                    source = EffectiveModeSource.APP_HIGH_BRIGHTNESS,
                    reasonZh = "高亮锁定模式（亮度下限 ${floor}%）"
                )
            }

            AppDisplayPolicy.PAPER_READING -> {
                val dim = when {
                    safeCfg.masterEnabled -> safeCfg.dimIntensity
                    inNightWindow -> safeCfg.nightDimIntensity
                    else -> PAPER_POLICY_DEFAULT_DIM
                }
                val warmth = when {
                    safeCfg.masterEnabled && safeCfg.activePreset == TonePreset.PAPER_WARM ->
                        maxOf(safeCfg.warmthIntensity, PAPER_POLICY_MIN_WARMTH)
                    else -> PAPER_POLICY_MIN_WARMTH
                }
                val stats = ToneFilterMath.computeOverlayStats(TonePreset.PAPER_WARM, dim, warmth)
                return EffectiveDisplayState(
                    overlayActive = stats.argb != 0,
                    overlayArgb = stats.argb,
                    activePreset = TonePreset.PAPER_WARM,
                    effectiveDimPercent = stats.clampedDimPercent,
                    effectiveWarmthPercent = stats.clampedWarmthPercent,
                    boostBrightnessFloor = null,
                    appliedAppPolicy = AppDisplayPolicy.PAPER_READING,
                    foregroundPackage = foregroundPackage,
                    source = EffectiveModeSource.APP_PAPER_READING,
                    reasonZh = "纸质护眼模式（2700K 自动生效）"
                )
            }

            AppDisplayPolicy.FOLLOW_GLOBAL -> {
                // Fall through to global / night schedule
            }
        }

        // 2. Manual Master Switch
        if (safeCfg.masterEnabled) {
            val stats = ToneFilterMath.computeOverlayStats(
                preset = safeCfg.activePreset,
                dimPercent = safeCfg.dimIntensity,
                warmthPercent = safeCfg.warmthIntensity
            )
            return EffectiveDisplayState(
                overlayActive = stats.argb != 0,
                overlayArgb = stats.argb,
                activePreset = safeCfg.activePreset,
                effectiveDimPercent = stats.clampedDimPercent,
                effectiveWarmthPercent = stats.clampedWarmthPercent,
                boostBrightnessFloor = null,
                appliedAppPolicy = AppDisplayPolicy.FOLLOW_GLOBAL,
                foregroundPackage = foregroundPackage,
                source = EffectiveModeSource.GLOBAL_MANUAL,
                reasonZh = "${safeCfg.activePreset.titleZh}（手动开启）"
            )
        }

        // 3. Auto Night Schedule
        if (inNightWindow) {
            val stats = ToneFilterMath.computeOverlayStats(
                preset = safeCfg.nightPreset,
                dimPercent = safeCfg.nightDimIntensity,
                warmthPercent = safeCfg.nightWarmthIntensity
            )
            return EffectiveDisplayState(
                overlayActive = stats.argb != 0,
                overlayArgb = stats.argb,
                activePreset = safeCfg.nightPreset,
                effectiveDimPercent = stats.clampedDimPercent,
                effectiveWarmthPercent = stats.clampedWarmthPercent,
                boostBrightnessFloor = null,
                appliedAppPolicy = AppDisplayPolicy.FOLLOW_GLOBAL,
                foregroundPackage = foregroundPackage,
                source = EffectiveModeSource.NIGHT_SCHEDULE,
                reasonZh = "夜间计划生效（${safeCfg.nightPreset.titleZh}）"
            )
        }

        // 4. Disabled
        return EffectiveDisplayState(
            overlayActive = false,
            overlayArgb = 0,
            activePreset = null,
            effectiveDimPercent = 0,
            effectiveWarmthPercent = 0,
            boostBrightnessFloor = null,
            appliedAppPolicy = AppDisplayPolicy.FOLLOW_GLOBAL,
            foregroundPackage = foregroundPackage,
            source = EffectiveModeSource.DISABLED,
            reasonZh = "护眼滤镜已关闭"
        )
    }
}
