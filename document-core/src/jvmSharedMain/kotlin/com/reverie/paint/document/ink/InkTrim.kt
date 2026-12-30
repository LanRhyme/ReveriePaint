// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.abs
import kotlin.math.sqrt

/** Every intersection and every sweep refer to pen-down geometry, including lines already hit. */
internal fun InkWork.trim(path: List<InkPoint>, radius: Double): List<InkStroke>? {
    val initial = before.nearest(path.first(), radius, endsOnly = false)
    if (initial == null && path.size == 1) return null
    val blocks = buildList {
        for ((index, line) in before.strokes.withIndex()) {
            val last = line.points.lastIndex
            for (start in 0 until maxOf(1, last) step TRACE_BLOCK) {
                val end = minOf(start + TRACE_BLOCK, last)
                add(Block(index, start, end, line.points.bounds(start, end, includeWidth = true)))
            }
        }
    }
    val cuts = arrayOfNulls<Cut>(before.strokes.size)
    fun remove(index: Int, from: Double, to: Double) {
        val cut = cuts[index] ?: partition(index, blocks).also { cuts[index] = it }
        cut.remove(from, to, this)
    }
    if (initial != null) remove(initial.stroke, initial.offset, initial.offset)
    val window = InkWindow()
    for (j in 1 until path.size) {
        val start = path[j - 1]
        val end = path[j]
        spend(blocks.size)
        for (block in blocks) {
            if (!block.box.touches(start, end, radius)) continue
            val line = before.strokes[block.stroke]
            val points = line.points
            val last = points.lastIndex
            val limit = if (block.end == last) last + 1 else block.end
            spend(limit - block.first)
            for (i in block.first until limit) {
                val p = points[i]
                if (i < last && window.swept(p, points[i + 1], start, end, radius)) {
                    remove(block.stroke, i + window.lo, i + window.hi)
                }
                if (line.capHit(i, start, end, radius)) remove(block.stroke, i.toDouble(), i.toDouble())
            }
        }
    }
    return replace { index, line -> cuts[index]?.pieces(line, this) }
}

private class Block(val stroke: Int, val first: Int, val end: Int, val box: InkBox)

/** Clip travel against a tapered segment. A perpendicular pass touches just one axis position. */
private fun InkWindow.swept(a: InkPoint, b: InkPoint, start: InkPoint, end: InkPoint, radius: Double): Boolean {
    val dx = b.px - a.px
    val dy = b.py - a.py
    val length2 = dx * dx + dy * dy
    if (length2 <= EPS) return false
    val t0 = ((start.px - a.px) * dx + (start.py - a.py) * dy) / length2
    val t1 = ((end.px - a.px) * dx + (end.py - a.py) * dy) / length2
    reset()
    if (!clip(t0, t1) || !clip(1 - t0, 1 - t1)) return false
    val length = sqrt(length2)
    val d0 = ((start.py - a.py) * dx - (start.px - a.px) * dy) / length
    val d1 = ((end.py - a.py) * dx - (end.px - a.px) * dy) / length
    val r0 = radius + .5 * (a.width + t0 * (b.width - a.width))
    val r1 = radius + .5 * (a.width + t1 * (b.width - a.width))
    if (!clip(r0 - d0, r1 - d1) || !clip(r0 + d0, r1 + d1)) return false
    val first = (t0 + (t1 - t0) * lo).coerceIn(0.0, 1.0)
    val last = (t0 + (t1 - t0) * hi).coerceIn(0.0, 1.0)
    lo = minOf(first, last)
    hi = maxOf(first, last)
    return true
}

/** Test dots, round caps and outside corners without treating interior samples as extra caps. */
private fun InkStroke.capHit(i: Int, start: InkPoint, end: InkPoint, radius: Double): Boolean {
    val last = points.lastIndex
    if (i == last && closed) return false
    val p = points[i]
    val t = project(p.px, p.py, start, end)
    val dx = start.px + (end.px - start.px) * t - p.px
    val dy = start.py + (end.py - start.py) * t - p.py
    val reach = radius + .5 * p.width
    if (dx * dx + dy * dy > reach * reach) return false
    val prev = if (i == 0 && closed) last - 1 else i - 1
    if (prev >= 0 && dx * (p.px - points[prev].px) + dy * (p.py - points[prev].py) <= 0) return false
    return i == last || dx * (points[i + 1].px - p.px) + dy * (points[i + 1].py - p.py) < 0
}

private fun InkWork.partition(index: Int, blocks: List<Block>): Cut {
    val line = before.strokes[index]
    val last = line.points.lastIndex
    if (last == 0) return Cut(doubleArrayOf(0.0, 1.0), wrap = false)
    var wrap = line.closed
    val edges = mutableListOf(0.0)
    val box = line.points.bounds()
    spend(blocks.size)
    val nearby = blocks.filter { it.box.touches(box) }
    for (i in 0 until last) {
        val a = line.points[i]
        val b = line.points[i + 1]
        val dx = b.px - a.px
        val dy = b.py - a.py
        spend(nearby.size)
        for (block in nearby) {
            if (!block.box.touches(a, b)) continue
            val other = before.strokes[block.stroke].points
            spend(block.end - block.first)
            for (j in block.first until block.end) {
                if (index == block.stroke && (abs(i - j) <= 1 || line.closed && abs(i - j) == last - 1)) continue
                val c = other[j]
                val d = other[j + 1]
                val vx = d.px - c.px
                val vy = d.py - c.py
                val cross = dx * vy - dy * vx
                if (cross == 0.0) continue
                val x = c.px - a.px
                val y = c.py - a.py
                val t = (x * vy - y * vx) / cross
                val u = (x * dy - y * dx) / cross
                if (t !in 0.0..1.0 || u !in 0.0..1.0) continue
                val offset = i + t
                if (offset <= EPS || offset >= last - EPS) {
                    wrap = false
                } else {
                    reserveCut()
                    edges.add(offset)
                }
            }
        }
    }
    edges.sort()
    var size = 1
    for (i in 1 until edges.size) {
        if (edges[i] - edges[size - 1] > EPS) edges[size++] = edges[i]
    }
    val sorted = DoubleArray(size + 1) { if (it < size) edges[it] else maxOf(1, last).toDouble() }
    return Cut(sorted, wrap)
}

private class Cut(val edges: DoubleArray, val wrap: Boolean) {
    private val removed = BooleanArray(edges.lastIndex)

    fun remove(from: Double, to: Double, work: InkWork) {
        // At a junction choose the next interval only. A continuous sweep may reach several.
        val hit = edges.binarySearch(from + EPS)
        var i = (if (hit >= 0) hit else -hit - 2).coerceIn(removed.indices)
        do {
            work.spend(1)
            removed[i] = true
            if (wrap && (i == 0 || i == removed.lastIndex)) removed[removed.lastIndex - i] = true
            i++
        } while (i in removed.indices && edges[i] < to - EPS)
    }

    fun pieces(line: InkStroke, work: InkWork): List<InkStroke> {
        val result = ArrayList<InkStroke>()
        fun keep(start: Int, end: Int) {
            work.fragment(line, InkSpan(edges[start], edges[end]))?.let {
                require(result.size < InkCodec.MAX_STROKES)
                result.add(it)
            }
        }
        var i = 0
        var end = removed.size
        if (line.closed && !removed.first() && !removed.last()) {
            while (i < end && !removed[i]) i++
            while (end > i && !removed[end - 1]) end--
            keep(end, i)
        }
        while (i < end) {
            if (removed[i]) {
                i++
                continue
            }
            val start = i
            while (i < end && !removed[i]) i++
            keep(start, i)
        }
        return result
    }
}
