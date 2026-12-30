// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val SIDE = InkCodec.TILE_SIDE

/** Sparse, antialiased round-capped sweep. Only tiles queried by existing ink are materialized. */
private class Eraser(
    private val work: InkWork, private val path: List<InkPoint>, private val radius: Double,
    private val coverage: ((Int, Int) -> Int)?,
) {
    val bounds = path.bounds().expanded(radius + 1)
    private val blocks = path.traceBounds(radius + 1)
    private val window = InkWindow()
    private val cells = HashMap<Int, ByteArray>()
    private var key = Int.MIN_VALUE
    private var tile = ByteArray(0)

    /** Avoid rasterizing every stroke inside the bounding box of a long diagonal. */
    fun near(box: InkBox): Boolean {
        if (!bounds.touches(box)) return false
        if (path.size == 1) return true
        work.spend(blocks.size)
        val target = box.expanded(radius + 1)
        for (i in blocks.indices) {
            if (!blocks[i].touches(box)) continue
            val start = i * TRACE_BLOCK
            val end = minOf(path.lastIndex, start + TRACE_BLOCK)
            work.spend(end - start)
            for (j in start until end) {
                if (window.intersects(path[j], path[j + 1], target)) return true
            }
        }
        return false
    }

    fun alpha(x: Int, y: Int): Int {
        if (!bounds.contains(x + .5, y + .5)) return 0
        val col = x.floorDiv(SIDE)
        val row = y.floorDiv(SIDE)
        val cell = (col shl 16) or (row and 0xffff)
        if (key != cell) {
            tile = cells.getOrPut(cell) { sweep(col * SIDE, row * SIDE) }
            key = cell
        }
        val mask = tile[(y - row * SIDE) * SIDE + x - col * SIDE].toInt() and 255
        if (mask == 0 || coverage == null) return mask
        val selected = coverage(x, y)
        require(selected in 0..255)
        return (mask * selected + 127) / 255
    }

    private fun sweep(x: Int, y: Int): ByteArray {
        work.spend(SIDE * SIDE + path.size)
        val result = ByteArray(SIDE * SIDE)
        val reach = radius + .5
        val box = InkBox(x.toDouble(), y.toDouble(), x + SIDE.toDouble(), y + SIDE.toDouble())
        var a = path.first()
        for (b in path) {
            if (box.touches(a, b, reach)) {
                val left = maxOf(x, floor(minOf(a.px, b.px) - reach).toInt())
                val top = maxOf(y, floor(minOf(a.py, b.py) - reach).toInt())
                val right = minOf(x + SIDE, ceil(maxOf(a.px, b.px) + reach).toInt())
                val bottom = minOf(y + SIDE, ceil(maxOf(a.py, b.py) + reach).toInt())
                work.spend((bottom - top) * (right - left))
                val peak = minOf(1.0, if (a === b) PI * radius * radius else 2 * radius)
                for (py in top until bottom) for (px in left until right) {
                    val d = distanceSquared(px + .5, py + .5, a, b)
                    if (d >= reach * reach) continue
                    val alpha = (minOf(peak, reach - sqrt(d)) * 255).roundToInt()
                    val i = (py - y) * SIDE + px - x
                    if (alpha > (result[i].toInt() and 255)) result[i] = alpha.toByte()
                }
            }
            a = b
        }
        return result
    }

    fun outside(line: InkStroke) = work.outsideSpans(line, bounds) { x, y -> alpha(x, y) }
}

internal fun InkWork.erase(
    path: List<InkPoint>, radius: Double, coverage: ((Int, Int) -> Int)?,
): List<InkStroke>? {
    val eraser = Eraser(this, path, radius, coverage)
    return replace { _, line ->
        if (line.patches.isEmpty()) {
            if (!eraser.near(line.points.bounds(includeWidth = true))) return@replace null
            if (rasterize == null) {
                require(coverage == null) { "Selected erasing requires the captured impression" }
                val spans = eraser.outside(line)
                if (spans.coversAxis(line)) return@replace null
                return@replace survivors(line, spans)
            }
        }
        val patches = impressions(line)
        var touched = false
        val outside = patches.mapNotNull { patch ->
            if (!eraser.near(patch.bounds)) return@mapNotNull patch
            val pixels = unpack(patch)
            var changed = false
            for (i in pixels.indices) {
                val alpha = pixels[i] ushr 24
                if (alpha == 0) continue
                val mask = eraser.alpha(patch.x + i % patch.width, patch.y + i / patch.width)
                val removed = (alpha * mask + 127) / 255
                if (removed == 0) continue
                pixels[i] = if (removed == alpha) 0 else (pixels[i] and 0xffffff) or ((alpha - removed) shl 24)
                changed = true
            }
            if (changed) {
                touched = true
                crop(patch.x, patch.y, patch.width, patch.height, pixels)
            } else patch
        }
        if (!touched) return@replace null
        if (outside.isEmpty()) return@replace emptyList()
        survivors(line.copy(patches = outside), eraser.outside(line))
    }
}
