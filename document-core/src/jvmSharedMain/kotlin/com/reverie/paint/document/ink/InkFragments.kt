// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One mutable projection per patch. Never allocate a point or segment list per pixel. */
internal class InkAxis(private val work: InkWork, private val points: List<InkPoint>, box: InkBox) {
    private val segments: IntArray
    private val blocks: Array<InkBox>
    private var nearestBlock = 0
    var count = 0
        private set
    var index = 0
        private set
    var t = 0.0
        private set
    var x = 0.0
        private set
    var y = 0.0
        private set

    init {
        // Distance from the center to a segment can change by at most half the patch diagonal.
        val cx = (box.left + box.right) * .5
        val cy = (box.top + box.bottom) * .5
        val size = maxOf(1, points.lastIndex)
        work.spend(size * 2)
        var best = Double.POSITIVE_INFINITY
        for (i in 0 until size) {
            best = minOf(best, distanceSquared(cx, cy, points[i], points[minOf(i + 1, points.lastIndex)]))
        }
        val limit = sqrt(best) + hypot(box.right - box.left, box.bottom - box.top)
        segments = IntArray(size)
        for (i in 0 until size) {
            val d = distanceSquared(cx, cy, points[i], points[minOf(i + 1, points.lastIndex)])
            if (d <= limit * limit) segments[count++] = i
        }
        blocks = Array((count + BLOCK - 1) / BLOCK) { i ->
            val first = segments[i * BLOCK]
            val last = segments[minOf(count, (i + 1) * BLOCK) - 1]
            points.bounds(first, minOf(points.lastIndex, last + 1))
        }
    }

    operator fun get(i: Int) = segments[i]

    fun nearest(px: Double, py: Double): Double {
        // Neighboring pixels usually project into the same block. Visit that one first, then
        // exclude distant blocks by their lower bound. Exact ties still prefer earlier segments.
        work.spend(blocks.size)
        val previous = nearestBlock
        var best = Double.POSITIVE_INFINITY
        for (k in blocks.indices) {
            val block = when (k) {
                0 -> previous
                previous -> 0
                else -> k
            }
            val bounds = blocks[block]
            val dx = px - px.coerceIn(bounds.left, bounds.right)
            val dy = py - py.coerceIn(bounds.top, bounds.bottom)
            if (dx * dx + dy * dy > best + EPS) continue
            val start = block * BLOCK
            val end = minOf(count, start + BLOCK)
            work.spend(end - start)
            for (i in start until end) {
                val j = segments[i]
                val a = points[j]
                val b = points[minOf(j + 1, points.lastIndex)]
                val fraction = project(px, py, a, b)
                val distance = distanceSquared(px, py, a, b, fraction)
                if (distance > best || distance == best && j >= index) continue
                best = distance
                nearestBlock = block
                t = fraction
                index = j
                x = a.px + (b.px - a.px) * t
                y = a.py + (b.py - a.py) * t
            }
        }
        return index + t
    }

    private companion object {
        const val BLOCK = 16
    }
}

internal val InkPatch.bounds get() = InkBox(x.toDouble(), y.toDouble(), x + width.toDouble(), y + height.toDouble())

internal fun InkWork.unpack(patch: InkPatch): IntArray {
    spend(1024 + patch.width * patch.height)
    return patch.argb()
}

internal fun InkWork.crop(x: Int, y: Int, w: Int, h: Int, pixels: IntArray): InkPatch? {
    spend(w * h)
    val patch = cropInkPatch(x, y, w, h, pixels) ?: return null
    spend(1024)
    reservePatch(patch)
    return patch
}

/**
 * Crop a straight-ARGB tile to nonzero alpha. [x] and [y] locate its first pixel in the document.
 * [stride] and [offset] count Int pixels, so the host can reuse its input buffer. Empty ink has no patch.
 */
fun cropInkPatch(
    x: Int, y: Int, width: Int, height: Int, pixels: IntArray, stride: Int = width, offset: Int = 0,
): InkPatch? {
    require(width in 1..InkCodec.TILE_SIDE && height in 1..InkCodec.TILE_SIDE)
    require(stride >= width && offset >= 0 && offset + (height - 1L) * stride + width <= pixels.size)
    var left = width
    var top = height
    var right = -1
    var bottom = -1
    for (row in 0 until height) for (col in 0 until width) {
        if (pixels[offset + row * stride + col] ushr 24 == 0) continue
        left = minOf(left, col)
        top = minOf(top, row)
        right = maxOf(right, col)
        bottom = row
    }
    if (right < left) return null
    val w = right - left + 1
    val h = bottom - top + 1
    val data = if (stride == w && pixels.size == w * h) pixels else IntArray(w * h).also { dst ->
        for (i in 0 until h) {
            val first = offset + (i + top) * stride + left
            pixels.copyInto(dst, i * w, first, first + w)
        }
    }
    return InkPatch.fromArgb(x + left, y + top, w, h, data)
}

/** Keep each dab's original texture and spacing by classifying its pixels along the original axis. */
private fun InkWork.clip(patch: InkPatch, points: List<InkPoint>, span: InkSpan): InkPatch? {
    val axis = InkAxis(this, points, patch.bounds)
    var all = true
    var any = false
    for (j in 0 until axis.count) {
        val start = axis[j].toDouble()
        val end = start + 1
        val boundary = span.start in start..end || span.end in start..end
        val keep = span.contains(start)
        all = all && !boundary && keep
        any = any || boundary || keep
    }
    if (all) return patch
    if (!any) return null
    val pixels = unpack(patch)
    var changed = false
    for (i in pixels.indices) {
        if (pixels[i] ushr 24 == 0) continue
        val offset = axis.nearest(patch.x + i % patch.width + .5, patch.y + i / patch.width + .5)
        if (!span.contains(offset)) {
            pixels[i] = 0
            changed = true
        }
    }
    return if (changed) crop(patch.x, patch.y, patch.width, patch.height, pixels) else patch
}

/** A null pixel span gives all surviving texture to the only remaining piece. */
internal fun InkWork.fragment(line: InkStroke, arc: InkSpan, pixels: InkSpan? = arc): InkStroke? {
    val points = arc.points(line)
    if (points.isEmpty()) return null
    if (line.patches.isEmpty() || pixels == null) return line.copy(points = points)
    spend(line.patches.size)
    val patches = line.patches.mapNotNull { clip(it, line.points, pixels) }
    return if (patches.isEmpty()) null else line.copy(points = points, patches = patches)
}

/** If a thin eraser removed the entire axis, retain any surviving rim instead of deleting its pixels. */
internal fun InkWork.fitRemainder(line: InkStroke): InkStroke {
    val box = InkBox(
        line.patches.minOf { it.x }.toDouble(), line.patches.minOf { it.y }.toDouble(),
        line.patches.maxOf { it.x + it.width }.toDouble(), line.patches.maxOf { it.y + it.height }.toDouble(),
    )
    if (line.points.all { box.contains(it.px, it.py) }) return line
    var first = Double.POSITIVE_INFINITY
    var last = -first
    var minX = first
    var minY = first
    var maxX = last
    var maxY = last
    for (patch in line.patches) {
        val axis = InkAxis(this, line.points, patch.bounds)
        val data = unpack(patch)
        for (i in data.indices) {
            if (data[i] ushr 24 == 0) continue
            val x = patch.x + i % patch.width + .5
            val y = patch.y + i / patch.width + .5
            val offset = axis.nearest(x, y)
            first = minOf(first, offset)
            last = maxOf(last, offset)
            minX = minOf(minX, x - axis.x)
            minY = minOf(minY, y - axis.y)
            maxX = maxOf(maxX, x - axis.x)
            maxY = maxOf(maxY, y - axis.y)
        }
    }
    if (last < first) return line
    val width = (maxOf(maxX - minX, maxY - minY) + 1).toFloat()
    val part = InkSpan(first, last).points(line)
    val samples = if (part.isEmpty()) {
        val p = line.points[first.roundToInt()]
        listOf(p.copy(
            x = ((box.left + box.right) * .5).toFloat(), y = ((box.top + box.bottom) * .5).toFloat(),
            width = minOf(width, p.width),
        ))
    } else part.map { p ->
        p.copy(
            x = (p.px + (minX + maxX) * .5).coerceIn(box.left, box.right).toFloat(),
            y = (p.py + (minY + maxY) * .5).coerceIn(box.top, box.bottom).toFloat(),
            width = minOf(width, p.width),
        )
    }
    return line.copy(points = samples)
}
