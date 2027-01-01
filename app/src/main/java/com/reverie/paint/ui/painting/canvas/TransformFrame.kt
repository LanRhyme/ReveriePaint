/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.ui.painting.canvas

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.core.TransformHandle
import com.reverie.paint.core.distanceToSegment

/** Standard/free transform. All positions and hit distances are local screen pixels, including on mirrored canvases. */
internal class TransformFrame(
    val corners: List<Offset>,
    private val density: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    activeHandle: Int = -1,
    val reference: Offset? = null,
) {
    companion object {
        const val MOVE = TransformHandle.MOVE
        private const val ROTATE = TransformHandle.ROTATE
        // Slots 0..3 sit outside their edge. Slots 4..7 face inward for frames filling the viewport.
        val rotationHandles = TransformHandle.rotationHandles
        private val slotPreference = intArrayOf(0, 2, 1, 3, 4, 6, 5, 7)
    }

    val center = (corners[0] + corners[1] + corners[2] + corners[3]) * 0.25f
    private val width = (corners[1] - corners[0]).getDistance()
    private val height = (corners[3] - corners[0]).getDistance()
    private val shortSide = minOf(width, height)
    val cornerRadius = minOf(8f * density, shortSide * 0.22f)
    private val cornerHit = minOf(16f * density, shortSide * 0.3f)

    fun midpoint(edge: Int) = (corners[edge] + corners[(edge + 1) % 4]) * 0.5f

    fun contains(point: Offset): Boolean {
        var positive = false
        var negative = false
        for (i in 0..3) {
            val edge = corners[(i + 1) % 4] - corners[i]
            val r = point - corners[i]
            val cross = edge.x * r.y - edge.y * r.x
            if (cross > 0f) positive = true
            if (cross < 0f) negative = true
        }
        return !(positive && negative)
    }

    private fun knob(slot: Int): Offset {
        val anchor = midpoint(slot % 4)
        val outward = anchor - center
        val length = outward.getDistance()
        if (length <= 0f) return anchor
        val distance = if (slot < 4) 38f else -38f
        return anchor + outward * (distance * density / length)
    }

    // Prefer the top, but keep the knob reachable near a viewport boundary. Lock its edge until release.
    private val rotationSlot = if (activeHandle in rotationHandles) {
        activeHandle - ROTATE
    } else {
        val margin = 12f * density
        slotPreference.firstOrNull { slot ->
            if (slot >= 4 && (midpoint(slot % 4) - center).getDistance() < 64f * density) {
                return@firstOrNull false
            }
            val p = knob(slot)
            p.x in margin..(viewportWidth - margin) && p.y in margin..(viewportHeight - margin)
        } ?: 0
    }
    val rotationHandle = ROTATE + rotationSlot
    val rotationAnchor = midpoint(rotationSlot % 4)
    val rotationCenter = knob(rotationSlot)

    fun hit(point: Offset): Int {
        if (shortSide <= 0f || !shortSide.isFinite()) return MOVE
        if ((point - rotationCenter).getDistance() <= 18f * density) return rotationHandle
        for (i in 0..3) {
            if ((point - corners[i]).getDistance() <= cornerHit) return i
        }
        if (reference != null && shortSide >= 24f * density &&
            (point - reference).getDistance() <= minOf(11f * density, shortSide * 0.13f)
        ) return TransformHandle.PIVOT
        // Limit each edge by the distance to its opposite, leaving the middle of thin selections movable.
        var best = MOVE
        var nearest = Float.POSITIVE_INFINITY
        for (i in 0..3) {
            val across = if (i % 2 == 0) height else width
            val distance = distanceToSegment(point, corners[i], corners[(i + 1) % 4])
            if (distance < nearest && distance <= minOf(8f * density, across * 0.17f)) {
                best = 4 + i
                nearest = distance
            }
        }
        return best
    }
}
