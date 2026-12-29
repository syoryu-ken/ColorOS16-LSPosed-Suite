package io.github.volumepro

import io.github.volumepro.model.VolumeMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeMathTest {

    @Test
    fun sanitizeSteps_keepsSupportedPresetsAndSnapsOthers() {
        assertEquals(15, VolumeMath.sanitizeSteps(15))
        assertEquals(30, VolumeMath.sanitizeSteps(30))
        assertEquals(45, VolumeMath.sanitizeSteps(45))
        assertEquals(60, VolumeMath.sanitizeSteps(60))

        // Non-positive falls back to default (30)
        assertEquals(VolumeMath.DEFAULT_MEDIA_STEPS, VolumeMath.sanitizeSteps(0))
        assertEquals(VolumeMath.DEFAULT_MEDIA_STEPS, VolumeMath.sanitizeSteps(-15))

        // Nearest preset snapping
        assertEquals(15, VolumeMath.sanitizeSteps(10))
        assertEquals(15, VolumeMath.sanitizeSteps(22))
        assertEquals(30, VolumeMath.sanitizeSteps(25))
        assertEquals(30, VolumeMath.sanitizeSteps(37))
        assertEquals(45, VolumeMath.sanitizeSteps(38))
        assertEquals(45, VolumeMath.sanitizeSteps(50))
        assertEquals(60, VolumeMath.sanitizeSteps(55))
        assertEquals(60, VolumeMath.sanitizeSteps(120))
    }

    @Test
    fun percentToIndex_and_indexToPercent_acrossAllStepPresets() {
        for (steps in listOf(15, 30, 45, 60)) {
            assertEquals(0, VolumeMath.percentToIndex(0, steps))
            assertEquals(0, VolumeMath.percentToIndex(-20, steps))
            assertEquals(steps, VolumeMath.percentToIndex(100, steps))
            assertEquals(steps, VolumeMath.percentToIndex(150, steps))

            assertEquals(0, VolumeMath.indexToPercent(0, steps))
            assertEquals(0, VolumeMath.indexToPercent(-5, steps))
            assertEquals(100, VolumeMath.indexToPercent(steps, steps))
            assertEquals(100, VolumeMath.indexToPercent(steps + 10, steps))
        }

        // Exact representative checkpoints
        assertEquals(8, VolumeMath.percentToIndex(50, 15))
        assertEquals(15, VolumeMath.percentToIndex(50, 30))
        assertEquals(23, VolumeMath.percentToIndex(50, 45))
        assertEquals(30, VolumeMath.percentToIndex(50, 60))

        assertEquals(9, VolumeMath.percentToIndex(30, 30))
        assertEquals(18, VolumeMath.percentToIndex(30, 60))
        assertEquals(27, VolumeMath.percentToIndex(45, 60))

        assertEquals(30, VolumeMath.indexToPercent(9, 30))
        assertEquals(50, VolumeMath.indexToPercent(30, 60))
        assertEquals(47, VolumeMath.indexToPercent(14, 30))
    }

    @Test
    fun scaleIndex_scalesProportionallyBetweenPresets() {
        // 15 -> 30 / 45 / 60
        assertEquals(0, VolumeMath.scaleIndex(0, 15, 30))
        assertEquals(10, VolumeMath.scaleIndex(5, 15, 30))
        assertEquals(15, VolumeMath.scaleIndex(5, 15, 45))
        assertEquals(20, VolumeMath.scaleIndex(5, 15, 60))
        assertEquals(60, VolumeMath.scaleIndex(15, 15, 60))

        // 60 -> 30 / 15
        assertEquals(15, VolumeMath.scaleIndex(30, 60, 30))
        assertEquals(8, VolumeMath.scaleIndex(30, 60, 15))
        assertEquals(0, VolumeMath.scaleIndex(0, 60, 15))
        assertEquals(15, VolumeMath.scaleIndex(60, 60, 15))

        // Identity & clamping
        assertEquals(17, VolumeMath.scaleIndex(17, 30, 30))
        assertEquals(0, VolumeMath.scaleIndex(-4, 30, 60))
        assertEquals(60, VolumeMath.scaleIndex(99, 30, 60))
    }

    @Test
    fun scaleIndexX10_preservesBoundsAndMultiplesOfTen() {
        assertEquals(0, VolumeMath.scaleIndexX10(0, 150, 300))
        assertEquals(300, VolumeMath.scaleIndexX10(150, 150, 300))
        assertEquals(140, VolumeMath.scaleIndexX10(70, 150, 300))
        assertEquals(300, VolumeMath.scaleIndexX10(150, 300, 600))
        assertEquals(150, VolumeMath.scaleIndexX10(300, 600, 300))
        assertEquals(450, VolumeMath.scaleIndexX10(150, 150, 450))
        assertEquals(150, VolumeMath.scaleIndexX10(50, 150, 450))

        // Identity preserves value
        assertEquals(140, VolumeMath.scaleIndexX10(140, 300, 300))
    }

    @Test
    fun stepGranularityPercent_matchesPresetSteps() {
        assertEquals(100.0 / 15.0, VolumeMath.stepGranularityPercent(15), 1e-6)
        assertEquals(100.0 / 30.0, VolumeMath.stepGranularityPercent(30), 1e-6)
        assertEquals(100.0 / 45.0, VolumeMath.stepGranularityPercent(45), 1e-6)
        assertEquals(100.0 / 60.0, VolumeMath.stepGranularityPercent(60), 1e-6)
    }

    @Test
    fun computeSmoothRamp_isMonotonicCappedAndReachesTarget() {
        assertTrue(VolumeMath.computeSmoothRamp(10, 10).isEmpty())

        val up = VolumeMath.computeSmoothRamp(6, 24, maxSegments = 6)
        assertEquals(6, up.size)
        assertEquals(24, up.last())
        for (i in 1 until up.size) {
            assertTrue("Expected strictly increasing ramp: $up", up[i] > up[i - 1])
        }

        val down = VolumeMath.computeSmoothRamp(30, 6, maxSegments = 6)
        assertEquals(6, down.size)
        assertEquals(6, down.last())
        for (i in 1 until down.size) {
            assertTrue("Expected strictly decreasing ramp: $down", down[i] < down[i - 1])
        }

        val shortUp = VolumeMath.computeSmoothRamp(10, 12, maxSegments = 6)
        assertEquals(listOf(11, 12), shortUp)

        val singleStep = VolumeMath.computeSmoothRamp(10, 9, maxSegments = 6)
        assertEquals(listOf(9), singleStep)
    }

    @Test
    fun clampDialogTimeoutMs_clampsToAllowedRange() {
        assertEquals(VolumeMath.MIN_DIALOG_TIMEOUT_MS, VolumeMath.clampDialogTimeoutMs(-500))
        assertEquals(VolumeMath.MIN_DIALOG_TIMEOUT_MS, VolumeMath.clampDialogTimeoutMs(0))
        assertEquals(VolumeMath.MIN_DIALOG_TIMEOUT_MS, VolumeMath.clampDialogTimeoutMs(999))
        assertEquals(1000, VolumeMath.clampDialogTimeoutMs(1000))
        assertEquals(1200, VolumeMath.clampDialogTimeoutMs(1200))
        assertEquals(1800, VolumeMath.clampDialogTimeoutMs(1800))
        assertEquals(3000, VolumeMath.clampDialogTimeoutMs(3000))
        assertEquals(6000, VolumeMath.clampDialogTimeoutMs(6000))
        assertEquals(VolumeMath.MAX_DIALOG_TIMEOUT_MS, VolumeMath.clampDialogTimeoutMs(6001))
        assertEquals(VolumeMath.MAX_DIALOG_TIMEOUT_MS, VolumeMath.clampDialogTimeoutMs(60_000))
    }

    @Test
    fun acousticLevelLabel_coversAllTiers() {
        assertEquals("完全静音", VolumeMath.acousticLevelLabel(0))
        assertEquals("完全静音", VolumeMath.acousticLevelLabel(-10))
        assertEquals("深夜微音", VolumeMath.acousticLevelLabel(15))
        assertEquals("柔和聆听", VolumeMath.acousticLevelLabel(40))
        assertEquals("舒适均衡", VolumeMath.acousticLevelLabel(70))
        assertEquals("澎湃高音", VolumeMath.acousticLevelLabel(90))
        assertEquals("澎湃高音", VolumeMath.acousticLevelLabel(120))
    }
}
