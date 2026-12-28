/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Standard/free transform. All positions and hit distances are local screen pixels, including on mirrored canvases. */
class PaintingTransformFrame(
    val corners: List<Offset>,
    private val density: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    activeHandle: Int = -1,
    private val knobDistance: Float = 38f * density,
) {
    companion object {
        const val MOVE = 8
        private const val ROTATE = 9
        // Slots 0..3 sit outside their edge. Slots 4..7 face inward for frames filling the viewport.
        val rotationHandles = ROTATE..(ROTATE + 7)
        private val slotPreference = intArrayOf(0, 2, 1, 3, 4, 6, 5, 7)
    }

    val center = (corners[0] + corners[2]) * 0.5f
    private val width = (corners[1] - corners[0]).getDistance()
    private val height = (corners[3] - corners[0]).getDistance()
    private val shortSide = minOf(width, height)
    val cornerRadius = minOf(8f * density, shortSide * 0.22f)
    private val cornerHit = minOf(16f * density, shortSide * 0.3f)

    private fun midpoint(edge: Int) = (corners[edge] + corners[(edge + 1) % 4]) * 0.5f

    private fun knob(slot: Int): Offset {
        val anchor = midpoint(slot % 4)
        val outward = anchor - center
        val length = outward.getDistance()
        if (length <= 0f) return anchor
        val distance = if (slot < 4) knobDistance else -knobDistance
        return anchor + outward * (distance / length)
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

private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
    val abx = b.x - a.x
    val aby = b.y - a.y
    val lenSq = abx * abx + aby * aby
    if (lenSq <= 1e-6f) {
        return kotlin.math.hypot(p.x - a.x, p.y - a.y)
    }
    val t = (((p.x - a.x) * abx + (p.y - a.y) * aby) / lenSq).coerceIn(0f, 1f)
    val projX = a.x + t * abx
    val projY = a.y + t * aby
    return kotlin.math.hypot(p.x - projX, p.y - projY)
}

/** Ratio along each local axis. Corners follow the larger relative change in standard mode.
 * Edges stretch only their own axis, even when the frame is mirrored or rotated.
 * Coordinates are in document pixels relative to the translated pivot. */
fun transformScaleFactors(
    start: Offset,
    current: Offset,
    rotation: Float,
    handle: Int,
    lockCorners: Boolean,
): Offset {
    val radians = rotation.toDouble() * (PI / 180.0)
    val cosR = cos(radians).toFloat()
    val sinR = sin(radians).toFloat()
    val x = start.x * cosR + start.y * sinR
    val y = start.y * cosR - start.x * sinR
    val kx = if (abs(x) > 1f) (current.x * cosR + current.y * sinR) / x else 1f
    val ky = if (abs(y) > 1f) (current.y * cosR - current.x * sinR) / y else 1f
    return when (handle) {
        4, 6 -> Offset(1f, ky)
        5, 7 -> Offset(kx, 1f)
        in 0..3 -> if (lockCorners) {
            val k = if (abs(kx - 1f) > abs(ky - 1f)) kx else ky
            Offset(k, k)
        } else Offset(kx, ky)
        else -> Offset(1f, 1f)
    }
}

/** Screen-space controls keep the same size and hit position at every zoom level. */
fun DrawScope.drawPaintingTransformControls(
    frame: PaintingTransformFrame,
    active: Int,
    accent: Color,
) {
    val shadow = Color(0x55181B22)
    val light = Color(0xDCE8ECF2)
    val thin = 1.dp.toPx()
    val thick = 2.dp.toPx()
    val corners = frame.corners

    val pivot = minOf(4.5.dp.toPx(), frame.cornerRadius)
    for (i in 0..1) {
        val axis = if (i == 0) Offset(pivot, 0f) else Offset(0f, pivot)
        drawLine(shadow, frame.center - axis, frame.center + axis, thick)
        drawLine(accent, frame.center - axis, frame.center + axis, thin)
    }

    val radius = frame.cornerRadius
    for (i in 0..3) {
        val h = corners[i]
        drawCircle(if (active == i) accent else Color(0x55C8CFD8), radius, h)
        drawCircle(shadow, radius, h, style = Stroke(thick))
        drawCircle(light, radius, h, style = Stroke(thin))
        if (radius < 5.dp.toPx()) continue
        val diagonal = frame.center - h
        val arrow = diagonal * (radius * 0.68f / diagonal.getDistance())
        val cross = Offset(-arrow.y, arrow.x) * 0.4f
        drawLine(shadow, h - arrow, h + arrow, thick)
        drawLine(light, h - arrow, h + arrow, thin)
        for (sign in -1..1 step 2) {
            val tip = h + arrow * sign.toFloat()
            val base = h + arrow * (0.6f * sign)
            drawLine(light, tip, base + cross, thin)
            drawLine(light, tip, base - cross, thin)
        }
    }

    val knob = frame.rotationCenter
    val r = 11.dp.toPx()
    drawLine(shadow, frame.rotationAnchor, knob, thick)
    drawLine(light, frame.rotationAnchor, knob, thin)
    drawCircle(shadow, r + thin, knob)
    drawCircle(if (active == frame.rotationHandle) accent else light, r, knob)
    val ink = if (active == frame.rotationHandle) light else accent
    val arc = r * 0.52f
    drawArc(
        ink, 0f, 270f, false, knob - Offset(arc, arc), Size(arc * 2, arc * 2),
        style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round),
    )
    val tip = knob + Offset(0f, -arc)
    val wing = arc * 0.47f
    drawLine(ink, tip, tip + Offset(-wing, -wing), thick, StrokeCap.Round)
    drawLine(ink, tip, tip + Offset(-wing, wing), thick, StrokeCap.Round)
}

/** Perspective and distort modes both have round grips without edge controls, pivot or knob. */
internal fun DrawScope.drawTransformPointHandles(frame: TransformFrame, active: Int, accent: Color) {
    val mesh = frame.mesh
    val count = if (mesh == null) 4 else StudioMesh.COUNT
    val shadow = Stroke(1.6.dp.toPx())
    val rim = Stroke(1.1.dp.toPx())
    for (i in 0 until count) {
        val selected = i == active
        val corner = i == 0 || i == 3 || i == 12 || i == 15
        val radius = when {
            mesh == null -> 8.dp
            corner -> 7.5.dp
            else -> 5.5.dp
        }.toPx()
        val color = when {
            mesh == null && selected -> accent.copy(alpha = .95f)
            mesh == null || corner || selected -> accent.copy(alpha = .85f)
            else -> Color(0xAAAAB3C2)
        }
        val p = if (mesh == null) frame.corners[i] else frame.screen(mesh[i])
        drawCircle(if (selected) Color(0x80D8DEE8) else Color(0x55C8CFD8), radius, p)
        drawCircle(Color(0x44181B22), radius, p, style = shadow)
        drawCircle(color, radius, p, style = rim)
        drawCircle(Color(0xDCE8ECF2), if (mesh == null || corner) 2.5.dp.toPx() else 1.8.dp.toPx(), p)
    }
}
