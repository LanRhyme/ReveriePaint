// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Shared screen-space geometry and Android's persisted drawing/hover modes. */
object BrushCursorGeometry {
    const val MIN_RADIUS_PX = 2f

    fun visible(mode: Int, touching: Boolean, hovering: Boolean): Boolean = when (mode) {
        1 -> touching
        2 -> hovering
        3 -> touching || hovering
        else -> false
    }

    fun outlineRadius(
        brushSizePx: Float,
        viewScale: Float,
        sizeFraction: Float,
        reflectsActualSize: Boolean,
    ): Float {
        if (!brushSizePx.isFinite() || brushSizePx <= 0f) return MIN_RADIUS_PX
        val scale = if (viewScale.isFinite() && viewScale > 0f) viewScale else 0.001f
        val fraction = when {
            !reflectsActualSize -> 1f
            !sizeFraction.isFinite() -> 1f
            else -> sizeFraction.coerceIn(0f, 1f)
        }
        return (brushSizePx * scale * 0.5f * fraction).coerceAtLeast(MIN_RADIUS_PX)
    }
}
