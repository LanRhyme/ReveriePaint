/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.hypot

/**
 * Native brush samples in drawing order, including pressure and tilt. QuickShapeReplay already
 * aligns the seam and winding to the captured stroke. Match the source to those same arc lengths
 * once, then interpolate into a reusable render-thread buffer without changing the dab count.
 */
internal class QuickShapeMorph(
    original: FloatArray,
    recognized: QuickShapeResult,
    previous: QuickShapeResult?,
    target: QuickShapeResult,
    perPointPressure: Boolean,
) {
    private val end = QuickShapeReplay.samples(original, target, perPointPressure, recognized)
    private val start = FloatArray(end.size)
    private val buffer = FloatArray(end.size)

    init {
        val source = if (previous == null) original
        else QuickShapeReplay.samples(original, previous, perPointPressure, recognized)
        if (source.size >= 12 && end.size >= 12) align(source) else end.copyInto(start)
    }

    private fun distances(points: FloatArray): DoubleArray {
        val d = DoubleArray(points.size / 6)
        for (i in 1 until d.size) {
            val j = i * 6
            d[i] = d[i - 1] + hypot(points[j] - points[j - 6], points[j + 1] - points[j - 5])
        }
        return d
    }

    private fun align(source: FloatArray) {
        val from = distances(source)
        val to = distances(end)
        if (to.last() <= 0.0 || from.last() <= 0.0) {
            end.copyInto(start)
            return
        }
        var index = 1
        for (i in to.indices) {
            val distance = to[i] / to.last() * from.last()
            while (index < from.lastIndex && from[index] < distance) index++
            val length = from[index] - from[index - 1]
            val t = if (length > 0.0) ((distance - from[index - 1]) / length).toFloat() else 0f
            for (channel in 0..5) {
                val j = index * 6 + channel
                start[i * 6 + channel] = source[j - 6] + (source[j] - source[j - 6]) * t
            }
        }
    }

    fun frame(progress: Float): FloatArray {
        if (progress >= 1f || !progress.isFinite()) return end
        if (progress <= 0f) return start
        for (i in buffer.indices) buffer[i] = start[i] + (end[i] - start[i]) * progress
        return buffer
    }
}
