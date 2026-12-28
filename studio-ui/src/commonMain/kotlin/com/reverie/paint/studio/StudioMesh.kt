// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import kotlin.math.abs

/** Absolute document positions in source row order, including after a flip. */
@Immutable
class StudioMesh(points: List<Offset>) {
    private val positions = points.toList()
    val valid = positions.size == COUNT && positions.all {
        it.isSpecified && abs(it.x) <= 1048576f && abs(it.y) <= 1048576f
    } && hasArea()

    // Match the renderer. Local folds are valid, a completely collapsed surface is not.
    private fun hasArea(): Boolean {
        var ax = 0.0
        var ay = 0.0
        val origin = positions.first()
        for (i in 1 until COUNT) {
            val x = positions[i].x.toDouble() - origin.x
            val y = positions[i].y.toDouble() - origin.y
            if (abs(ax * y - ay * x) > 1e-6) return true
            if (x * x + y * y > ax * ax + ay * ay) {
                ax = x
                ay = y
            }
        }
        return false
    }

    operator fun get(index: Int): Offset = positions[index]

    fun toFloatArray() = FloatArray(positions.size * 2) { i ->
        val p = positions[i / 2]
        if (i % 2 == 0) p.x else p.y
    }

    override fun equals(other: Any?) = other is StudioMesh && positions == other.positions
    override fun hashCode() = positions.hashCode()

    internal fun map(transform: (Offset) -> Offset) = StudioMesh(positions.map(transform))

    internal fun movePoint(index: Int, delta: Offset) = StudioMesh(
        positions.mapIndexed { i, point -> if (i == index) point + delta else point },
    )

    // Reject wholly outside placements before preview. The renderer checks the warped pixels themselves.
    internal fun intersects(width: Int, height: Int) =
        positions.any { it.x > 0f } && positions.any { it.y > 0f } &&
            positions.any { it.x < width } && positions.any { it.y < height }

    /** Each third contains seven segments, so every original control is sampled exactly. */
    internal fun trace(
        source: CanvasArea,
        original: StudioMesh,
        weights: DoubleArray,
        visit: (border: Boolean, first: Boolean, point: Offset) -> Unit,
    ) {
        for (line in 0..7) {
            val fixed = line % 4
            val border = fixed == 0 || fixed == 3
            for (i in 0..21) {
                val u = if (line < 4) i / 21f else fixed / 3f
                val v = if (line < 4) fixed / 3f else i / 21f
                val point = MlsWarp.evaluate(
                    source.x + source.width * u, source.y + source.height * v,
                    original.positions, positions, weights = weights,
                )
                visit(border, i == 0, point)
            }
        }
    }

    companion object {
        internal const val COUNT = 16

        fun from(source: CanvasArea) = StudioMesh(
            List(COUNT) { i ->
                Offset(
                    source.x + source.width * ((i % 4) / 3f),
                    source.y + source.height * ((i / 4) / 3f),
                )
            },
        )
    }
}
