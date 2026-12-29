package io.github.floatdock.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for [PieWheelMath]: polar-angle sector hit-testing for Left & Right edges,
 * dead-zone cancel geometry, out-of-range angle clamping, and layout helper clamping.
 */
class PieWheelMathTest {

    @Test
    fun leftEdge_hitTestMatchesAllSixSectorsTopToBottom() {
        val anchorX = 0f
        val anchorY = 500f
        val radius = 160f
        val deadZone = radius * PieWheelMath.DEAD_ZONE_RATIO

        // Sector mid angles for LEFT edge: -75°, -45°, -15°, +15°, +45°, +75°
        val expectedMidAngles = floatArrayOf(-75f, -45f, -15f, 15f, 45f, 75f)
        for (expectedIdx in 0 until PieWheelMath.DEFAULT_SECTOR_COUNT) {
            val (tx, ty) = PieWheelMath.pointOnCircle(anchorX, anchorY, radius * 0.75f, expectedMidAngles[expectedIdx])
            val hit = PieWheelMath.hitTest(
                edge = WheelEdge.LEFT,
                anchorX = anchorX,
                anchorY = anchorY,
                touchX = tx,
                touchY = ty,
                deadZoneRadius = deadZone
            )
            assertFalse("Sector $expectedIdx should be outside dead-zone", hit.inDeadZone)
            assertEquals("Left edge sector index mismatch at angle ${expectedMidAngles[expectedIdx]}", expectedIdx, hit.sectorIndex)
            assertEquals(expectedMidAngles[expectedIdx], hit.clampedInwardAngleDeg, 0.25f)
        }
    }

    @Test
    fun rightEdge_hitTestMatchesAllSixSectorsTopToBottomSymmetry() {
        val anchorX = 1080f
        val anchorY = 500f
        val radius = 160f
        val deadZone = radius * PieWheelMath.DEAD_ZONE_RATIO

        // Sector mid angles on Android Canvas for RIGHT edge (top->bottom): 255°, 225°, 195°, 165°, 135°, 105°
        val screenMidAngles = floatArrayOf(255f, 225f, 195f, 165f, 135f, 105f)
        val expectedInwardAngles = floatArrayOf(-75f, -45f, -15f, 15f, 45f, 75f)

        for (expectedIdx in 0 until PieWheelMath.DEFAULT_SECTOR_COUNT) {
            val (tx, ty) = PieWheelMath.pointOnCircle(anchorX, anchorY, radius * 0.8f, screenMidAngles[expectedIdx])
            val hit = PieWheelMath.hitTest(
                edge = WheelEdge.RIGHT,
                anchorX = anchorX,
                anchorY = anchorY,
                touchX = tx,
                touchY = ty,
                deadZoneRadius = deadZone
            )
            assertFalse("Sector $expectedIdx should be outside dead-zone", hit.inDeadZone)
            assertEquals("Right edge sector index mismatch at screen angle ${screenMidAngles[expectedIdx]}", expectedIdx, hit.sectorIndex)
            assertEquals(expectedInwardAngles[expectedIdx], hit.clampedInwardAngleDeg, 0.25f)
        }
    }

    @Test
    fun sectorArcAndHitTest_roundTripConsistentForBothEdges() {
        val radius = 180f
        val deadZone = 50f
        for (edge in WheelEdge.entries) {
            val anchorX = if (edge == WheelEdge.LEFT) 0f else 1080f
            val anchorY = 900f
            var totalSweep = 0f

            for (sector in 0 until PieWheelMath.DEFAULT_SECTOR_COUNT) {
                val arc = PieWheelMath.sectorArc(edge, sector)
                totalSweep += arc.sweepAngleDeg
                val (px, py) = PieWheelMath.pointOnCircle(anchorX, anchorY, radius * 0.65f, arc.midAngleDeg)
                val hit = PieWheelMath.hitTest(edge, anchorX, anchorY, px, py, deadZone)
                assertFalse(hit.inDeadZone)
                assertEquals("Round-trip mismatch for $edge sector $sector", sector, hit.sectorIndex)
            }
            assertEquals(PieWheelMath.TOTAL_SWEEP_DEG, totalSweep, 0.001f)
        }
    }

    @Test
    fun deadZone_cancelsWhenInsideAndSelectsAtOrBeyondBoundary() {
        val anchorX = 1080f
        val anchorY = 600f
        val deadZone = 54f

        // Exact center -> dead zone
        val centerHit = PieWheelMath.hitTest(WheelEdge.RIGHT, anchorX, anchorY, anchorX, anchorY, deadZone)
        assertTrue(centerHit.inDeadZone)
        assertEquals(PieWheelMath.SECTOR_NONE, centerHit.sectorIndex)
        assertEquals(0f, centerHit.distancePx, 0.001f)

        // Just inside dead zone along horizontal inward axis
        val insideHit = PieWheelMath.hitTest(WheelEdge.RIGHT, anchorX, anchorY, anchorX - 53.5f, anchorY, deadZone)
        assertTrue(insideHit.inDeadZone)
        assertEquals(PieWheelMath.SECTOR_NONE, insideHit.sectorIndex)

        // Exactly on dead zone radius -> active sector
        val boundaryHit = PieWheelMath.hitTest(WheelEdge.RIGHT, anchorX, anchorY, anchorX - deadZone, anchorY - 10f, deadZone)
        assertFalse(boundaryHit.inDeadZone)
        assertEquals(2, boundaryHit.sectorIndex)

        // Negative deadZoneRadius safely treated as 0
        val negativeDzHit = PieWheelMath.hitTest(WheelEdge.LEFT, 0f, 500f, 1f, 499f, -20f)
        assertFalse(negativeDzHit.inDeadZone)
        assertEquals(1, negativeDzHit.sectorIndex)
    }

    @Test
    fun angleClamping_clampsOutOfSemispherePointersSmoothlyToTopOrBottomSector() {
        assertEquals(-90f, PieWheelMath.clampInwardAngle(-179f), 0.001f)
        assertEquals(-90f, PieWheelMath.clampInwardAngle(-90.1f), 0.001f)
        assertEquals(-90f, PieWheelMath.clampInwardAngle(-90f), 0.001f)
        assertEquals(0f, PieWheelMath.clampInwardAngle(0f), 0.001f)
        assertEquals(90f, PieWheelMath.clampInwardAngle(90f), 0.001f)
        assertEquals(90f, PieWheelMath.clampInwardAngle(145f), 0.001f)

        val deadZone = 40f

        // Behind LEFT edge going up (dx < 0, dy < 0) -> rawAngle in (-180, -90) -> clamped to -90 -> sector 0
        val leftUpBehind = PieWheelMath.hitTest(WheelEdge.LEFT, 0f, 500f, -60f, 420f, deadZone)
        assertTrue(leftUpBehind.rawInwardAngleDeg < -90f)
        assertEquals(-90f, leftUpBehind.clampedInwardAngleDeg, 0.001f)
        assertEquals(0, leftUpBehind.sectorIndex)

        // Behind LEFT edge going down (dx < 0, dy > 0) -> rawAngle in (90, 180) -> clamped to +90 -> sector 5
        val leftDownBehind = PieWheelMath.hitTest(WheelEdge.LEFT, 0f, 500f, -60f, 580f, deadZone)
        assertTrue(leftDownBehind.rawInwardAngleDeg > 90f)
        assertEquals(90f, leftDownBehind.clampedInwardAngleDeg, 0.001f)
        assertEquals(5, leftDownBehind.sectorIndex)

        // Behind RIGHT edge going up (dx > 0, dy < 0) -> inwardDx < 0, dy < 0 -> clamped to -90 -> sector 0
        val rightUpBehind = PieWheelMath.hitTest(WheelEdge.RIGHT, 1080f, 500f, 1140f, 410f, deadZone)
        assertTrue(rightUpBehind.rawInwardAngleDeg < -90f)
        assertEquals(-90f, rightUpBehind.clampedInwardAngleDeg, 0.001f)
        assertEquals(0, rightUpBehind.sectorIndex)

        // Behind RIGHT edge going down (dx > 0, dy > 0) -> inwardDx < 0, dy > 0 -> clamped to +90 -> sector 5
        val rightDownBehind = PieWheelMath.hitTest(WheelEdge.RIGHT, 1080f, 500f, 1140f, 590f, deadZone)
        assertTrue(rightDownBehind.rawInwardAngleDeg > 90f)
        assertEquals(90f, rightDownBehind.clampedInwardAngleDeg, 0.001f)
        assertEquals(5, rightDownBehind.sectorIndex)
    }

    @Test
    fun angleToSector_handlesExactBoundariesWithoutOverflow() {
        assertEquals(0, PieWheelMath.angleToSector(-90f))
        assertEquals(0, PieWheelMath.angleToSector(-60.01f))
        assertEquals(1, PieWheelMath.angleToSector(-60f))
        assertEquals(2, PieWheelMath.angleToSector(-30f))
        assertEquals(3, PieWheelMath.angleToSector(0f))
        assertEquals(4, PieWheelMath.angleToSector(30f))
        assertEquals(5, PieWheelMath.angleToSector(60f))
        assertEquals(5, PieWheelMath.angleToSector(90f))
    }

    @Test
    fun inwardDragAndLayoutClamping_workSymmetrically() {
        assertEquals(42f, PieWheelMath.inwardDragPx(WheelEdge.LEFT, 10f, 52f), 0.001f)
        assertEquals(-10f, PieWheelMath.inwardDragPx(WheelEdge.LEFT, 10f, 0f), 0.001f)
        assertEquals(42f, PieWheelMath.inwardDragPx(WheelEdge.RIGHT, 1070f, 1028f), 0.001f)
        assertEquals(-10f, PieWheelMath.inwardDragPx(WheelEdge.RIGHT, 1070f, 1080f), 0.001f)

        // Anchor Y clamping inside tall container
        assertEquals(220f, PieWheelMath.clampAnchorY(50f, 2400f, 200f, 20f), 0.001f)
        assertEquals(2180f, PieWheelMath.clampAnchorY(2390f, 2400f, 200f, 20f), 0.001f)
        assertEquals(1200f, PieWheelMath.clampAnchorY(1200f, 2400f, 200f, 20f), 0.001f)

        // Tight container where 2*(outerRadius+margin) >= height -> centers vertically
        assertEquals(160f, PieWheelMath.clampAnchorY(20f, 320f, 180f, 20f), 0.001f)

        // Handle top Y computation and percentage clamping
        assertEquals(1000, PieWheelMath.computeHandleTopY(2400, 400, 50))
        val minTop = PieWheelMath.computeHandleTopY(2400, 400, 5) // clamped to 20% -> center 480 -> top 280
        assertEquals(280, minTop)
        val maxTop = PieWheelMath.computeHandleTopY(2400, 400, 99) // clamped to 85% -> center 2040 -> top 1840
        assertEquals(1840, maxTop)
    }
}
