package io.github.hapticcraft

import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticEvent
import io.github.hapticcraft.model.HapticProfile
import io.github.hapticcraft.model.TactileCurveMath
import io.github.hapticcraft.model.WaveformCatalog
import io.github.hapticcraft.model.WaveformEnvelope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformEnvelopeAndCatalogTest {

    @Test
    fun catalogHas8ValidDistinctPresetsAndAllEventsAndProfilesResolve() {
        assertEquals(8, WaveformCatalog.ALL.size)
        val ids = WaveformCatalog.ALL.map { it.id }.toSet()
        assertEquals(8, ids.size)

        for (preset in WaveformCatalog.ALL) {
            assertEquals("Mismatched array lengths for ${preset.id}", preset.timings.size, preset.amplitudes.size)
            assertTrue("Preset ${preset.id} must have positive duration", preset.totalDurationMs > 0L)
            assertTrue("Preset ${preset.id} must have peak in 1..255", preset.peakAmplitude in 1..255)
            for (t in preset.timings) {
                assertTrue("Negative timing in ${preset.id}", t >= 0L)
            }
            for (a in preset.amplitudes) {
                assertTrue("Out-of-range amplitude $a in ${preset.id}", a in 0..255)
            }
        }

        for (event in HapticEvent.entries) {
            val preset = WaveformCatalog.forEvent(event)
            assertEquals(event.presetId, preset.id)
        }

        for (profile in HapticProfile.entries) {
            val preset = WaveformCatalog.byId(profile.previewPresetId)
            assertEquals(profile.previewPresetId, preset.id)
            assertEquals(profile, HapticProfile.fromId(profile.id))
        }
        assertEquals(HapticProfile.CRISP_MECHANICAL, HapticProfile.fromId("unknown_profile"))
        assertEquals(HapticProfile.CRISP_MECHANICAL, HapticProfile.fromId(null))
    }

    @Test
    fun envelopeHandlesEmptyZeroDurationAndMinSampleCount() {
        val empty = WaveformEnvelope.sampleEnvelope(LongArray(0), IntArray(0), sampleCount = 64)
        assertEquals(64, empty.size)
        assertTrue(empty.all { it == 0f })

        val zeroDur = WaveformEnvelope.sampleEnvelope(longArrayOf(0L, 0L), intArrayOf(0, 200), sampleCount = 32)
        assertEquals(32, zeroDur.size)
        assertTrue(zeroDur.all { it == 0f })

        val coercedCount = WaveformEnvelope.sampleEnvelope(longArrayOf(20L), intArrayOf(200), sampleCount = 1)
        assertEquals(2, coercedCount.size)
    }

    @Test
    fun envelopeExhibitsLraAttackRiseAndBrakeDecay() {
        // 30ms full-amplitude pulse followed by 40ms silence
        val timings = longArrayOf(30L, 40L)
        val amplitudes = intArrayOf(255, 0)
        val env = WaveformEnvelope.sampleEnvelope(timings, amplitudes, sampleCount = 71) // 1ms per step

        assertEquals(71, env.size)
        assertTrue(env.all { it.isFinite() && it in 0f..1f })

        // During the 30ms active drive (indices 0..29), envelope should rise strongly toward 1.0
        assertTrue("Expected attack rise env[10] > env[1]", env[10] > env[1])
        assertTrue("Expected near-full amplitude at end of 30ms drive (${env[28]})", env[28] > 0.95f)

        // During the 40ms silence brake (indices 30..70), envelope should decay smoothly toward 0
        assertTrue("Expected brake decay env[40] < env[28]", env[40] < env[28])
        assertTrue("Expected near-zero tail at end (${env[70]})", env[70] < 0.05f)
    }

    @Test
    fun multiPulseShutterWaveformProducesDistinctPeaksAndValley() {
        val shutter = WaveformCatalog.byId("shutter_double") // [0, 14, 42, 18] @ [0, 210, 0, 245]
        val env = WaveformEnvelope.sampleEnvelope(shutter.timings, shutter.amplitudes, sampleCount = 128)

        assertEquals(128, env.size)
        assertTrue(env.all { it.isFinite() && it in 0f..1f })

        // First pulse region (~0..24), middle silence valley (~40..85), second pulse (~95..127)
        val firstPeak = env.slice(0..28).maxOrNull() ?: 0f
        val valleyMin = env.slice(55..90).minOrNull() ?: 1f
        val secondPeak = env.slice(95..127).maxOrNull() ?: 0f

        assertTrue("First shutter click peak ($firstPeak) should exceed 0.6", firstPeak > 0.6f)
        assertTrue("Inter-click valley ($valleyMin) should drop below 0.15", valleyMin < 0.15f)
        assertTrue("Second shutter click peak ($secondPeak) should exceed first ($firstPeak)", secondPeak > firstPeak)
    }

    @Test
    fun allCatalogPresetsGenerateValidEnvelopesAcrossAllProfiles() {
        for (profile in HapticProfile.entries) {
            val cfg = HapticConfig(masterEnabled = true, profile = profile)
            for (preset in WaveformCatalog.ALL) {
                val scaled = TactileCurveMath.scaleWaveform(
                    preset.timings,
                    preset.amplitudes,
                    cfg,
                    nowMinuteOfDay = 12 * 60
                )
                val env = WaveformEnvelope.sampleEnvelope(scaled.timings, scaled.amplitudes, sampleCount = 96)
                assertEquals(96, env.size)
                assertTrue(env.all { it.isFinite() && it in 0f..1f })
                assertTrue(
                    "Envelope for ${preset.id} under ${profile.id} must have non-zero energy",
                    (env.maxOrNull() ?: 0f) > 0.01f
                )
            }
        }
    }
}
