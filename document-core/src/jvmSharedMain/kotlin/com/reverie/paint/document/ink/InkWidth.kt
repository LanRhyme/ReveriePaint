// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

/** Use the shortest distance to the entire gesture. Retracing a line must not compound its width. */
internal fun InkWork.adjustWidth(path: List<InkPoint>, radius: Double, widen: Boolean): List<InkStroke>? {
    val box = path.bounds().expanded(ceil(radius) + 2)
    val blocks = path.traceBounds(radius)
    fun distance(p: InkPoint): Double {
        spend(blocks.size)
        var best = radius * radius
        for (i in blocks.indices) {
            if (!blocks[i].contains(p.px, p.py)) continue
            val start = i * TRACE_BLOCK
            val end = minOf(path.lastIndex, start + TRACE_BLOCK)
            spend(end - start + 1)
            var a = path[start]
            for (j in start..end) {
                val b = path[j]
                best = minOf(best, distanceSquared(p.px, p.py, a, b))
                a = b
            }
        }
        return sqrt(best)
    }
    return replace { _, stroke ->
        if (!box.touches(stroke.points.bounds())) return@replace null
        val points = ArrayList<InkPoint>(stroke.points.size)
        val scales = if (stroke.patches.isEmpty()) null else ArrayList<Float>(stroke.points.size)
        var changed = false
        fun add(p: InkPoint) {
            val scale = if (box.contains(p.px, p.py)) 1f + .25f * (1 - distance(p) / radius).toFloat() else 1f
            val width = (if (widen) p.width * scale else p.width / scale).coerceIn(.1f, 2048f)
            changed = changed || width != p.width
            points.add(if (width == p.width) p else p.copy(width = width))
            scales?.add(width / p.width)
        }
        add(stroke.points.first())
        for (j in 1 until stroke.points.size) {
            val a = stroke.points[j - 1]
            val b = stroke.points[j]
            val dx = b.px - a.px
            val dy = b.py - a.py
            val len = hypot(dx, dy)
            if (len > radius / 3 && box.touches(a, b)) {
                // A long connector only needs extra samples near the correction, plus unchanged neighbors.
                val x = (box.left + box.right) * .5 - a.px
                val y = (box.top + box.bottom) * .5 - a.py
                val center = (x * dx + y * dy) / len
                val span = (abs(dx) * (box.right - box.left) + abs(dy) * (box.bottom - box.top)) / (2 * len)
                val steps = ceil(len * 3 / radius).toInt()
                val low = maxOf(1, floor((center - span) * steps / len).toInt())
                val high = minOf(steps - 1, ceil((center + span) * steps / len).toInt())
                if (high >= low) {
                    val count = high - low + 1
                    require(points.size + count < InkCodec.MAX_POINTS)
                    reservePoints(count)
                    for (i in low..high) add(a.mix(b, i.toDouble() / steps))
                }
            }
            add(b)
        }
        if (!changed) return@replace null
        val line = stroke.copy(points = points)
        listOf(if (scales == null) line else line.copy(patches = scaleInk(line, scales.toFloatArray())))
    }
}
