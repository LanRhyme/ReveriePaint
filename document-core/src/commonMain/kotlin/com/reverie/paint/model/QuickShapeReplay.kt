/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.math.*

object QuickShapeReplay {
    const val STEP_PX = 4f
    const val MAX_SAMPLES = 8192
    // The edited path no longer has pointer timestamps. Advance by arc length on both platforms.
    const val PIXELS_PER_SECOND = 1500.0

    fun samples(
        original: FloatArray,
        edited: QuickShapeResult,
        perPointPressure: Boolean,
        recognized: QuickShapeResult,
    ): FloatArray {
        if (original.size < 12 || original.size % 6 != 0) return FloatArray(0)
        val samples = QuickShapePressure.stroke(original, recognized, edited, perPointPressure)
        if (samples.size / 6 <= MAX_SAMPLES) return samples
        return resamplePreservingCorners(samples, QuickShapeGeometry.outline(edited), MAX_SAMPLES)
    }

    private fun resamplePreservingCorners(samples: FloatArray, outline: List<Point2D>, maxCount: Int): FloatArray {
        val total = samples.size / 6
        val cornerSet = outline.map { Point2D(it.x, it.y) }.toSet()
        val stride = ceil(total.toDouble() / maxCount).toInt().coerceAtLeast(1)
        val result = mutableListOf<Int>()
        for (i in 0 until total) {
            val px = samples[i * 6]
            val py = samples[i * 6 + 1]
            val isCorner = cornerSet.any { abs(it.x - px) < 0.01f && abs(it.y - py) < 0.01f }
            if (isCorner || i % stride == 0 || i == total - 1) {
                result.add(i)
            }
        }
        val out = FloatArray(result.size * 6)
        result.forEachIndexed { idx, srcIdx ->
            samples.copyInto(out, idx * 6, srcIdx * 6, srcIdx * 6 + 6)
        }
        return out
    }
}
