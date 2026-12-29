package io.github.hapticcraft.model

import kotlin.math.exp

enum class HapticEvent(
    val key: String,
    val titleZh: String,
    val subtitleZh: String,
    val presetId: String
) {
    CHARGING_CONNECTED(
        key = "charging_connected",
        titleZh = "插入充电 / 100W 闪充连接",
        subtitleZh = "电源接入与快充握手时播放双段上升轻击",
        presetId = "charge_rise"
    ),
    BATTERY_FULL(
        key = "battery_full",
        titleZh = "电池充满 100%",
        subtitleZh = "充电达到满电状态时播放温和三重轻振",
        presetId = "battery_full"
    ),
    UNLOCK_SUCCESS(
        key = "unlock_success",
        titleZh = "指纹 / 面部解锁成功",
        subtitleZh = "进入桌面瞬间播放极短清脆微击 (ACTION_USER_PRESENT)",
        presetId = "micro_tick"
    ),
    SCREENSHOT_COMPLETE(
        key = "screenshot_complete",
        titleZh = "截屏完成",
        subtitleZh = "截屏保存完成时播放机械相机快门双击",
        presetId = "shutter_double"
    )
}

data class WaveformPreset(
    val id: String,
    val titleZh: String,
    val subtitleEn: String,
    val badgeZh: String,
    val timings: LongArray,
    val amplitudes: IntArray
) {
    val totalDurationMs: Long
        get() = timings.sum()

    val peakAmplitude: Int
        get() = amplitudes.maxOrNull() ?: 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WaveformPreset) return false
        return id == other.id
    }

    override fun hashCode(): Int = id.hashCode()
}

/**
 * 8 curated X-axis linear-motor waveform presets for live hardware auditioning and SystemUI event signatures.
 */
object WaveformCatalog {

    val ALL: List<WaveformPreset> = listOf(
        WaveformPreset(
            id = "micro_tick",
            titleZh = "清脆微击",
            subtitleEn = "Micro Tick",
            badgeZh = "解锁签名",
            timings = longArrayOf(0L, 10L),
            amplitudes = intArrayOf(0, 185)
        ),
        WaveformPreset(
            id = "shutter_double",
            titleZh = "快门双击",
            subtitleEn = "Shutter Double",
            badgeZh = "截屏签名",
            timings = longArrayOf(0L, 14L, 42L, 18L),
            amplitudes = intArrayOf(0, 210, 0, 245)
        ),
        WaveformPreset(
            id = "charge_rise",
            titleZh = "闪充双升",
            subtitleEn = "SuperVOOC Rise",
            badgeZh = "充电签名",
            timings = longArrayOf(0L, 18L, 48L, 28L, 36L, 16L),
            amplitudes = intArrayOf(0, 130, 0, 215, 0, 250)
        ),
        WaveformPreset(
            id = "battery_full",
            titleZh = "满电三重奏",
            subtitleEn = "Full Chime",
            badgeZh = "满电签名",
            timings = longArrayOf(0L, 16L, 65L, 18L, 65L, 26L),
            amplitudes = intArrayOf(0, 115, 0, 165, 0, 225)
        ),
        WaveformPreset(
            id = "mech_switch",
            titleZh = "机械轴体",
            subtitleEn = "Mech Switch",
            badgeZh = "段落回弹",
            timings = longArrayOf(0L, 12L, 22L, 15L),
            amplitudes = intArrayOf(0, 240, 0, 150)
        ),
        WaveformPreset(
            id = "detent_scroll",
            titleZh = "丝滑滚轮",
            subtitleEn = "Detent Crown",
            badgeZh = "渐进棘轮",
            timings = longArrayOf(0L, 9L, 28L, 9L, 28L, 10L, 28L, 10L, 28L, 12L),
            amplitudes = intArrayOf(0, 95, 0, 125, 0, 155, 0, 185, 0, 215)
        ),
        WaveformPreset(
            id = "heartbeat",
            titleZh = "心跳双搏",
            subtitleEn = "Double Pulse",
            badgeZh = "拟真律动",
            timings = longArrayOf(0L, 26L, 70L, 34L, 180L, 24L, 70L, 30L),
            amplitudes = intArrayOf(0, 150, 0, 235, 0, 135, 0, 210)
        ),
        WaveformPreset(
            id = "tactical_thump",
            titleZh = "战术重击",
            subtitleEn = "Tactical Thump",
            badgeZh = "强力确认",
            timings = longArrayOf(0L, 22L, 18L, 36L, 20L, 14L),
            amplitudes = intArrayOf(0, 255, 0, 220, 0, 95)
        )
    )

    fun byId(id: String): WaveformPreset {
        return ALL.firstOrNull { it.id == id } ?: ALL.first()
    }

    fun forEvent(event: HapticEvent): WaveformPreset = byId(event.presetId)
}

/**
 * Generates normalized [0f..1f] tactile envelope curves representing LRA mechanical attack & damping,
 * used by WaveformPreviewView and verified by JVM unit tests.
 */
object WaveformEnvelope {

    /**
     * Samples the piecewise waveform into [sampleCount] evenly spaced normalized envelope points in [0f..1f].
     * Applies a fast X-axis linear motor attack/ring-down smoothing kernel so visualization matches physical inertia.
     */
    fun sampleEnvelope(
        timings: LongArray,
        amplitudes: IntArray,
        sampleCount: Int = 96
    ): FloatArray {
        val count = sampleCount.coerceAtLeast(2)
        val out = FloatArray(count)
        val len = minOf(timings.size, amplitudes.size)
        if (len == 0) return out

        val totalDuration = timings.take(len).sumOf { it.coerceAtLeast(0L) }
        if (totalDuration <= 0L) return out

        // Build cumulative timeline and raw stepped samples
        val raw = FloatArray(count)
        val stepMs = totalDuration.toDouble() / (count - 1).toDouble()

        for (i in 0 until count) {
            val tMs = i * stepMs
            var cursor = 0.0
            var ampNorm = 0f
            for (seg in 0 until len) {
                val segDur = timings[seg].coerceAtLeast(0L).toDouble()
                val next = cursor + segDur
                if (segDur > 0.0 && (tMs >= cursor && (tMs < next || (i == count - 1 && tMs <= next + 1e-6)))) {
                    val rawAmp = amplitudes[seg]
                    ampNorm = when {
                        rawAmp <= 0 -> 0f
                        else -> (rawAmp.coerceIn(1, 255) / 255f)
                    }
                    break
                }
                cursor = next
            }
            raw[i] = ampNorm
        }

        // Apply asymmetric LRA inertia filter (rapid rise ~3ms, clean brake decay ~6ms)
        val attackTauMs = 3.2
        val decayTauMs = 6.5
        var prev = 0.0
        for (i in 0 until count) {
            val target = raw[i].toDouble()
            val tau = if (target >= prev) attackTauMs else decayTauMs
            val alpha = 1.0 - exp(-stepMs / tau)
            val nextVal = prev + (target - prev) * alpha
            prev = nextVal
            out[i] = nextVal.toFloat().coerceIn(0f, 1f)
        }
        return out
    }
}
