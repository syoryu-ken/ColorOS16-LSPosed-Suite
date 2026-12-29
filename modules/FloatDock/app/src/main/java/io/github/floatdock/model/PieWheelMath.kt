package io.github.floatdock.model

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure JVM polar geometry & hit-testing math for the 6-sector semicircular radial pie wheel.
 *
 * Coordinate convention (matches Android Canvas):
 * - +X points right, +Y points down.
 * - Sector indices run 0 .. (sectorCount - 1) strictly from TOP (12 o'clock) to BOTTOM (6 o'clock)
 *   for BOTH [WheelEdge.LEFT] and [WheelEdge.RIGHT], providing ergonomic symmetry regardless of hand.
 */
object PieWheelMath {

    const val SECTOR_NONE: Int = -1
    const val DEFAULT_SECTOR_COUNT: Int = DockAction.SLOT_COUNT
    const val DEAD_ZONE_RATIO: Float = 0.34f
    const val TOTAL_SWEEP_DEG: Float = 180f

    data class HitResult(
        val sectorIndex: Int,
        val distancePx: Float,
        val rawInwardAngleDeg: Float,
        val clampedInwardAngleDeg: Float,
        val inDeadZone: Boolean
    )

    data class SectorArc(
        val startAngleDeg: Float,
        val sweepAngleDeg: Float,
        val midAngleDeg: Float
    )

    /**
     * Computes which sector (0..[sectorCount]-1) is selected for a pointer at ([touchX], [touchY])
     * relative to wheel anchor ([anchorX], [anchorY]) on the given [edge].
     *
     * Returns [SECTOR_NONE] when the pointer lies inside the circular cancel dead-zone
     * (`distance < deadZoneRadius`).
     *
     * Out-of-range angles behind the screen edge (`rawAngle < -90°` or `rawAngle > +90°`) are
     * clamped smoothly to `-90°` (top sector 0) or `+90°` (bottom sector `sectorCount - 1`).
     */
    fun hitTest(
        edge: WheelEdge,
        anchorX: Float,
        anchorY: Float,
        touchX: Float,
        touchY: Float,
        deadZoneRadius: Float,
        sectorCount: Int = DEFAULT_SECTOR_COUNT
    ): HitResult {
        require(sectorCount > 0) { "sectorCount must be positive" }
        val safeDeadZone = max(0f, deadZoneRadius)
        val dx = touchX - anchorX
        val dy = touchY - anchorY
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()

        // Normalize horizontal delta so +inwardDx ALWAYS points inward into the screen.
        val inwardDx = if (edge == WheelEdge.LEFT) dx else -dx
        val rawAngleDeg = Math.toDegrees(atan2(dy.toDouble(), inwardDx.toDouble())).toFloat()
        val clampedAngleDeg = clampInwardAngle(rawAngleDeg)

        if (dist < safeDeadZone) {
            return HitResult(
                sectorIndex = SECTOR_NONE,
                distancePx = dist,
                rawInwardAngleDeg = rawAngleDeg,
                clampedInwardAngleDeg = clampedAngleDeg,
                inDeadZone = true
            )
        }

        val sector = angleToSector(clampedAngleDeg, sectorCount)
        return HitResult(
            sectorIndex = sector,
            distancePx = dist,
            rawInwardAngleDeg = rawAngleDeg,
            clampedInwardAngleDeg = clampedAngleDeg,
            inDeadZone = false
        )
    }

    /**
     * Clamps an inward-normalized polar angle (in degrees, `(-180, 180]`) into the semicircular
     * span `[-90°, +90°]`.
     */
    fun clampInwardAngle(rawInwardAngleDeg: Float): Float {
        return rawInwardAngleDeg.coerceIn(-90f, 90f)
    }

    /**
     * Maps a clamped inward angle in `[-90°, +90°]` to a sector index in `0 until sectorCount`.
     * `-90°` maps to sector `0` (top); `+90°` maps to `sectorCount - 1` (bottom).
     */
    fun angleToSector(clampedInwardAngleDeg: Float, sectorCount: Int = DEFAULT_SECTOR_COUNT): Int {
        require(sectorCount > 0) { "sectorCount must be positive" }
        val clamped = clampInwardAngle(clampedInwardAngleDeg)
        val normalized = (clamped + 90f) / TOTAL_SWEEP_DEG // [0f, 1f]
        val rawIdx = floor((normalized * sectorCount).toDouble()).toInt()
        return rawIdx.coerceIn(0, sectorCount - 1)
    }

    /**
     * Computes the Android Canvas arc parameters (`drawArc` angles in degrees, 0° = +X, clockwise+)
     * for [sectorIndex] (`0` = top, `sectorCount - 1` = bottom) on the given [edge].
     */
    fun sectorArc(
        edge: WheelEdge,
        sectorIndex: Int,
        sectorCount: Int = DEFAULT_SECTOR_COUNT
    ): SectorArc {
        require(sectorCount > 0) { "sectorCount must be positive" }
        val idx = sectorIndex.coerceIn(0, sectorCount - 1)
        val sweep = TOTAL_SWEEP_DEG / sectorCount.toFloat()
        return when (edge) {
            WheelEdge.LEFT -> {
                // Fans rightward: -90° (top) clockwise to +90° (bottom)
                val start = -90f + idx * sweep
                SectorArc(
                    startAngleDeg = start,
                    sweepAngleDeg = sweep,
                    midAngleDeg = start + sweep * 0.5f
                )
            }

            WheelEdge.RIGHT -> {
                // Fans leftward: 270° (top) counter-clockwise to 90° (bottom).
                // Expressed as positive clockwise drawArc sweep:
                // idx 0 -> [240°, 270°], idx 5 -> [90°, 120°]
                val end = 270f - idx * sweep
                val start = end - sweep
                SectorArc(
                    startAngleDeg = start,
                    sweepAngleDeg = sweep,
                    midAngleDeg = start + sweep * 0.5f
                )
            }
        }
    }

    /**
     * Returns the `(x, y)` coordinates along a given screen-space angle (`angleDeg`, Android Canvas
     * convention) at `radius` from `(anchorX, anchorY)`.
     */
    fun pointOnCircle(
        anchorX: Float,
        anchorY: Float,
        radius: Float,
        screenAngleDeg: Float
    ): Pair<Float, Float> {
        val rad = Math.toRadians(screenAngleDeg.toDouble())
        val x = anchorX + (cos(rad) * radius).toFloat()
        val y = anchorY + (sin(rad) * radius).toFloat()
        return x to y
    }

    /**
     * Computes inward drag distance in pixels (positive when dragging away from the screen edge).
     */
    fun inwardDragPx(edge: WheelEdge, startX: Float, currentX: Float): Float {
        return if (edge == WheelEdge.LEFT) currentX - startX else startX - currentX
    }

    /**
     * Clamps the wheel's vertical anchor position so the full semicircular wheel remains comfortably
     * visible inside a container of height [containerHeight].
     */
    fun clampAnchorY(
        rawY: Float,
        containerHeight: Float,
        outerRadius: Float,
        marginPx: Float
    ): Float {
        if (containerHeight <= 0f) return rawY
        val minY = outerRadius + marginPx
        val maxY = containerHeight - outerRadius - marginPx
        return if (minY >= maxY) {
            containerHeight * 0.5f
        } else {
            rawY.coerceIn(minY, maxY)
        }
    }

    /**
     * Computes the top Y coordinate (px) for the slim edge trigger handle window given display height,
     * handle height, and vertical position percentage (`20..85`, representing handle center along screen).
     */
    fun computeHandleTopY(
        screenHeightPx: Int,
        handleHeightPx: Int,
        verticalPosPercent: Int
    ): Int {
        if (screenHeightPx <= 0) return 0
        val safeHandleHeight = min(max(1, handleHeightPx), screenHeightPx)
        val clampedPercent = verticalPosPercent.coerceIn(
            FloatDockConfig.MIN_VERTICAL_POS_PERCENT,
            FloatDockConfig.MAX_VERTICAL_POS_PERCENT
        )
        val centerY = (screenHeightPx * (clampedPercent / 100f)).roundToInt()
        val topY = centerY - safeHandleHeight / 2
        return topY.coerceIn(0, max(0, screenHeightPx - safeHandleHeight))
    }
}
