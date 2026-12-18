/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model


/** Render-thread scratch space. Translation always starts at the base samples to avoid drift. */
internal class QuickShapeDrag {
    private var base: QuickShapeResult? = null
    private var samples = FloatArray(0)
    private var translated = FloatArray(0)

    fun frame(
        original: FloatArray, recognized: QuickShapeResult, edited: QuickShapeResult,
        perPointPressure: Boolean, translationBase: QuickShapeResult?,
    ): FloatArray {
        if (translationBase == null || base !== translationBase) {
            base = translationBase
            val full = QuickShapeReplay.samples(original, translationBase ?: edited, perPointPressure, recognized)
            samples = compact(full)
            if (translationBase == null) return samples
            translated = samples.copyOf()
        }
        val dx = edited.center.x - translationBase.center.x
        val dy = edited.center.y - translationBase.center.y
        for (i in samples.indices step 6) {
            translated[i] = samples[i] + dx
            translated[i + 1] = samples[i + 1] + dy
        }
        return translated
    }

    // Krita interpolates between inputs. Bound the chord error and never skip a pressure change.
    // The input belongs to this preview only. Limit lookahead so even dense captures stay linear.
    private fun compact(points: FloatArray): FloatArray {
        if (points.size <= 12) return points
        val last = points.size - 6
        var start = 0
        var write = 6
        while (start < last) {
            var end = start + 6
            while (end < last && end - start < 6 * 16 && fits(points, start, end + 6)) end += 6
            points.copyInto(points, write, end, end + 6)
            write += 6
            start = end
        }
        return if (write == points.size) points else points.copyOf(write)
    }

    private fun fits(p: FloatArray, a: Int, b: Int): Boolean {
        val dx = p[b] - p[a]
        val dy = p[b + 1] - p[a + 1]
        val length2 = dx * dx + dy * dy
        if (length2 <= 0f || length2 > 32f * 32f || p[b + 2] != p[a + 2]) return false
        var previous = 0f
        for (i in a + 6 until b step 6) {
            if (p[i + 2] != p[a + 2]) return false
            val x = p[i] - p[a]
            val y = p[i + 1] - p[a + 1]
            val dot = x * dx + y * dy
            if (dot < previous || dot > length2) return false
            previous = dot
            val cross = x * dy - y * dx
            if (cross * cross > 0.125f * 0.125f * length2) return false
        }
        return true
    }
}
