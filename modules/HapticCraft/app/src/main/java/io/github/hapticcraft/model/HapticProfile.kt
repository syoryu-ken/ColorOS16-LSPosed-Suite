package io.github.hapticcraft.model

/**
 * Curated tactile feel profiles calibrated for an X-axis linear resonant actuator (LRA),
 * such as the OnePlus Ace 5 Pro motor on ColorOS 16 / Android 16.
 *
 * @property id Stable persistence identifier stored in RemotePreferences.
 * @property titleZh Chinese display title shown in UI.
 * @property titleEn Concise English subtitle.
 * @property summaryZh User-facing description of the tactile signature.
 * @property amplitudeMultiplier Base gain factor before user global slider.
 * @property durationMultiplier Pulse duration multiplier (<1.0 = snappier/crisper, >1.0 = fuller).
 * @property curveGamma Non-linear response exponent (<1.0 lifts light taps; >1.0 softens low-mid).
 * @property transientFloor Minimum non-zero amplitude floor (when outside quiet hours) to prevent dead micro-ticks.
 * @property previewPresetId Default waveform preset auditioned when selecting this profile.
 */
enum class HapticProfile(
    val id: String,
    val titleZh: String,
    val titleEn: String,
    val summaryZh: String,
    val amplitudeMultiplier: Float,
    val durationMultiplier: Float,
    val curveGamma: Float,
    val transientFloor: Int,
    val previewPresetId: String
) {
    CRISP_MECHANICAL(
        id = "crisp_mechanical",
        titleZh = "清脆机械",
        titleEn = "Crisp Mechanical",
        summaryZh = "高瞬态、短收尾，类似机械轴体利落段落感",
        amplitudeMultiplier = 1.12f,
        durationMultiplier = 0.78f,
        curveGamma = 0.88f,
        transientFloor = 28,
        previewPresetId = "mech_switch"
    ),
    SILK_GENTLE(
        id = "silk_gentle",
        titleZh = "柔和丝滑",
        titleEn = "Silk Gentle",
        summaryZh = "温和圆润、低杂音，适合高频打字与舒适长用",
        amplitudeMultiplier = 0.76f,
        durationMultiplier = 1.14f,
        curveGamma = 1.18f,
        transientFloor = 16,
        previewPresetId = "detent_scroll"
    ),
    FIRM_TACTICAL(
        id = "firm_tactical",
        titleZh = "强力确认",
        titleEn = "Firm Tactical",
        summaryZh = "扎实饱满、回弹有力，户外握持也能清晰感知",
        amplitudeMultiplier = 1.32f,
        durationMultiplier = 1.08f,
        curveGamma = 0.80f,
        transientFloor = 42,
        previewPresetId = "tactical_thump"
    ),
    FEATHER_LIGHT(
        id = "feather_light",
        titleZh = "极简轻点",
        titleEn = "Feather Light",
        summaryZh = "极短微触、轻盈克制，仅保留细腻指尖反馈",
        amplitudeMultiplier = 0.54f,
        durationMultiplier = 0.68f,
        curveGamma = 1.28f,
        transientFloor = 12,
        previewPresetId = "micro_tick"
    );

    companion object {
        fun fromId(id: String?): HapticProfile {
            return entries.firstOrNull { it.id == id } ?: CRISP_MECHANICAL
        }
    }
}
