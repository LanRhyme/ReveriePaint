// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Unrotated cursor contours. Empty means the caller should draw the fallback ring. */
object BrushTipOutline {
    // Keep these in sync with app/src/main/cpp/PreviewBudget.h.
    private const val MAX_SIDE = 2048
    private const val MAX_PIXELS = 512 * 512
    private const val MAX_POLYGONS = 512
    private const val MAX_VERTICES = 16384

    /** Each closed polygon stores alternating x,y values without a repeated closing vertex. */
    fun trace(width: Int, height: Int, mask: ByteArray): List<FloatArray> {
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE ||
            mask.size != width * height || mask.size > MAX_PIXELS
        ) return emptyList()

        // Each grid vertex holds its outgoing edges in clockwise order: east, south, west, north.
        // Keep the covered pixel on the right, so holes and outer contours wind in opposite directions.
        val stride = width + 1
        val edges = ByteArray(stride * (height + 1))
        fun add(vertex: Int, direction: Int) {
            edges[vertex] = (edges[vertex].toInt() or (1 shl direction)).toByte()
        }
        var left = width
        var top = height
        var right = 0
        var bottom = 0
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            // KisOutlineGenerator treats only zero coverage as empty, even on soft tips.
            if (mask[i].toInt() == 0) continue
            val v = y * stride + x
            if (y == 0 || mask[i - width].toInt() == 0) add(v, 0)
            if (x == width - 1 || mask[i + 1].toInt() == 0) add(v + 1, 1)
            if (y == height - 1 || mask[i + width].toInt() == 0) add(v + stride + 1, 2)
            if (x == 0 || mask[i - 1].toInt() == 0) add(v + stride, 3)
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
        }
        val diameter = maxOf(right - left, bottom - top)
        if (diameter <= 0) return emptyList()

        val step = intArrayOf(1, stride, -1, -stride)
        val corners = IntArray(minOf(MAX_VERTICES, mask.size * 4))
        val polygons = mutableListOf<FloatArray>()
        var total = 0
        for (start in edges.indices) {
            if (edges[start].toInt() == 0) continue
            if (polygons.size == MAX_POLYGONS) return emptyList()
            // The first untraced vertex in row order is a corner. Only record changes of direction.
            var vertex = start
            var direction = edges[start].toInt().countTrailingZeroBits()
            var count = 0
            while (true) {
                if (total == MAX_VERTICES) return emptyList()
                corners[count++] = vertex
                total++
                val bit = 1 shl direction
                do {
                    edges[vertex] = (edges[vertex].toInt() xor bit).toByte()
                    vertex += step[direction]
                } while (edges[vertex].toInt() and bit != 0)
                if (vertex == start) break
                val outgoing = edges[vertex].toInt()
                if (outgoing == 0) return emptyList()
                // Two diagonal pixels share a vertex. Turning right keeps their islands separate.
                val turn = (direction + 1) and 3
                direction = if (outgoing and (1 shl turn) != 0) turn else outgoing.countTrailingZeroBits()
            }
            if (count < 3) return emptyList()
            val points = FloatArray(count * 2)
            for (i in 0 until count) {
                val v = corners[i]
                points[2 * i] = (2 * (v % stride) - left - right).toFloat() / diameter
                points[2 * i + 1] = (2 * (v / stride) - top - bottom).toFloat() / diameter
            }
            polygons.add(points)
        }
        return polygons
    }
}
