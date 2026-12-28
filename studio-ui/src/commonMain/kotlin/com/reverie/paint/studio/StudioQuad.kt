// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import kotlin.math.abs

/** Destination in document pixels. Names identify the source corners, including after a flip. */
data class StudioQuad(
    val topLeft: Offset,
    val topRight: Offset,
    val bottomRight: Offset,
    val bottomLeft: Offset,
) {
    operator fun get(index: Int): Offset = when (index) {
        0 -> topLeft
        1 -> topRight
        2 -> bottomRight
        3 -> bottomLeft
        else -> throw IndexOutOfBoundsException()
    }

    fun toFloatArray(): FloatArray = floatArrayOf(
        topLeft.x, topLeft.y, topRight.x, topRight.y, bottomRight.x, bottomRight.y, bottomLeft.x, bottomLeft.y,
    )

    // A consistent winding keeps the projective horizon outside the source rectangle.
    val valid: Boolean
        get() {
            for (i in 0..3) {
                val p = this[i]
                if (!p.isSpecified || !(abs(p.x) <= 1048576f && abs(p.y) <= 1048576f)) return false
            }
            val clockwise = turn(0) > 0
            for (i in 0..3) {
                val cross = turn(i)
                if (abs(cross) <= 1e-6 || (cross > 0) != clockwise) return false
            }
            return true
        }

    private fun turn(i: Int): Double {
        val a = this[i]
        val b = this[(i + 1) % 4]
        val c = this[(i + 2) % 4]
        return (b.x.toDouble() - a.x) * (c.y.toDouble() - b.y) - (b.y.toDouble() - a.y) * (c.x.toDouble() - b.x)
    }

    /** Separating axes of the canvas and all four edges. Edge-only contact has zero area. */
    internal fun intersects(width: Int, height: Int): Boolean {
        if (maxOf(topLeft.x, topRight.x, bottomRight.x, bottomLeft.x) <= 0f ||
            maxOf(topLeft.y, topRight.y, bottomRight.y, bottomLeft.y) <= 0f ||
            minOf(topLeft.x, topRight.x, bottomRight.x, bottomLeft.x) >= width ||
            minOf(topLeft.y, topRight.y, bottomRight.y, bottomLeft.y) >= height
        ) return false
        val sign = if (turn(0) > 0) 1 else -1
        for (i in 0..3) {
            val a = this[i]
            val b = this[(i + 1) % 4]
            val nx = (a.y.toDouble() - b.y) * sign
            val ny = (b.x.toDouble() - a.x) * sign
            val farX = if (nx > 0) width.toDouble() else 0.0
            val farY = if (ny > 0) height.toDouble() else 0.0
            if ((farX - a.x) * nx + (farY - a.y) * ny <= 0.0) return false
        }
        return true
    }

    internal fun moveCorner(index: Int, delta: Offset): StudioQuad = when (index) {
        0 -> copy(topLeft = topLeft + delta)
        1 -> copy(topRight = topRight + delta)
        2 -> copy(bottomRight = bottomRight + delta)
        3 -> copy(bottomLeft = bottomLeft + delta)
        else -> this
    }

    internal inline fun map(transform: (Offset) -> Offset) =
        StudioQuad(transform(topLeft), transform(topRight), transform(bottomRight), transform(bottomLeft))

    internal fun translated(delta: Offset) = map { it + delta }

    companion object {
        internal fun from(source: CanvasArea): StudioQuad {
            val left = source.x.toFloat()
            val top = source.y.toFloat()
            val right = left + source.width
            val bottom = top + source.height
            return StudioQuad(Offset(left, top), Offset(right, top), Offset(right, bottom), Offset(left, bottom))
        }
    }
}
