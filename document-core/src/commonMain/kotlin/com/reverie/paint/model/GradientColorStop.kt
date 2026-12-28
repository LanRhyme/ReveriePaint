// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/**
 * 单个色标定义 (position: 0f..1f, colorArgb: 32位 ARGB)
 */
data class GradientColorStop(
    val position: Float,
    val colorArgb: Int,
)

/** Canvas stop handles follow the displayed order, including when the ramp is reversed. */
object GradientHandleId {
    const val NONE = -1
    const val START = 0
    const val END = 1
    const val MID_BODY = 2
    const val STOP_BASE = 100

    fun stopIndex(handle: Int, count: Int, reverse: Boolean): Int {
        val index = handle - STOP_BASE
        if (index !in 1 until count - 1) return -1
        return if (reverse) count - 1 - index else index
    }
}

/** A ramp editable by the shared color-stop control and accepted by the desktop raster backend. */
object EditableGradient {
    const val MAX_STOPS = 64
    const val MIN_GAP = .0002f

    fun validStops(stops: List<GradientColorStop>): Boolean =
        stops.size in 2..MAX_STOPS && stops.indices.all {
            val position = stops[it].position
            position in 0f..1f && (it == 0 || stops[it - 1].position + MIN_GAP <= position)
        }
}
