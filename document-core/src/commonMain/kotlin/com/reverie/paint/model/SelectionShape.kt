// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Selection geometry only. The engine owns coverage and pixels. Vertices are relative to selection bounds. */
sealed interface SelectionShape {
    data object Rectangle : SelectionShape
    data object Ellipse : SelectionShape
    data class Lasso(val xy: List<Int>) : SelectionShape

    /** Relative contours separated by (-1, -1). Even-odd winding preserves islands and holes. */
    data class Compound(val xy: List<Int>) : SelectionShape

    companion object {
        const val MAX_POINTS = 8192

        /** Android's freehand tool samples in document pixels, independent of zoom and display density. */
        fun shouldSample(x: Float, y: Float, lastX: Float, lastY: Float): Boolean {
            val dx = x - lastX
            val dy = y - lastY
            return dx * dx + dy * dy >= 9f
        }
    }
}
