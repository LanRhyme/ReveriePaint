// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val SIDE = InkCodec.TILE_SIDE
private const val AREA = SIDE * SIDE
private data class Origin(val x: Int, val y: Int)

private fun InkWork.origins(patches: List<InkPatch>, pad: Int): Set<Origin> {
    val tiles = linkedSetOf<Origin>()
    for (patch in patches) {
        val left = (patch.x - pad).floorDiv(SIDE) * SIDE
        val top = (patch.y - pad).floorDiv(SIDE) * SIDE
        for (y in top until patch.y + patch.height + pad step SIDE) {
            for (x in left until patch.x + patch.width + pad step SIDE) {
                spend(32)
                tiles.add(Origin(x, y))
                require(tiles.size <= InkCodec.MAX_PATCH_PIXELS / AREA)
            }
        }
    }
    return tiles
}

/** Straight ARGB source-over for both the desktop projection and captured brush impressions. */
fun inkOver(src: Int, dst: Int): Int {
    val a = src ushr 24
    val b = dst ushr 24
    if (a == 0) return dst
    if (a == 255 || b == 0) return src
    val first = a * 255
    val second = b * (255 - a)
    val total = first + second
    fun channel(shift: Int) =
        ((src ushr shift and 255) * first + (dst ushr shift and 255) * second + total / 2) / total
    return ((total + 127) / 255 shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

private class Footprint(var left: Int = SIDE, var top: Int = SIDE, var right: Int = 0, var bottom: Int = 0)

/** Only a small window is decoded at a time, including the neighbors required for interpolation. */
private fun InkWork.composite(
    patches: List<InkPatch>, origin: Origin, pad: Int, result: IntArray, footprint: Footprint? = null,
) {
    spend(patches.size)
    spend(result.size)
    result.fill(0)
    val x = origin.x - pad
    val y = origin.y - pad
    val size = SIDE + 2 * pad
    for (patch in patches) {
        val left = maxOf(x, patch.x)
        val top = maxOf(y, patch.y)
        val right = minOf(x + size, patch.x + patch.width)
        val bottom = minOf(y + size, patch.y + patch.height)
        if (right <= left || bottom <= top) continue
        if (footprint != null) {
            // A width correction can move pixels at most pad - 1 in either direction.
            footprint.left = minOf(footprint.left, maxOf(0, left - origin.x - pad))
            footprint.top = minOf(footprint.top, maxOf(0, top - origin.y - pad))
            footprint.right = maxOf(footprint.right, minOf(SIDE, right - origin.x + pad))
            footprint.bottom = maxOf(footprint.bottom, minOf(SIDE, bottom - origin.y + pad))
        }
        val src = unpack(patch)
        for (row in top until bottom) {
            var i = (row - patch.y) * patch.width + left - patch.x
            var j = (row - y) * size + left - x
            repeat(right - left) {
                result[j] = inkOver(src[i++], result[j])
                j++
            }
        }
    }
}

internal fun InkWork.joinInk(a: InkStroke, b: InkStroke?, bridge: InkStroke?): List<InkPatch> {
    val source = impressions(a).also { require(it.isNotEmpty()) }
    val strokes = if (b == null) source else source + impressions(b).also { require(it.isNotEmpty()) }
    val connector = if (bridge == null) emptyList() else impressions(bridge).also { require(it.isNotEmpty()) }
    val pixels = IntArray(AREA)
    val gap = IntArray(AREA)
    val result = ArrayList<InkPatch>()
    for (origin in origins(strokes + connector, 0)) {
        composite(strokes, origin, 0, pixels)
        if (bridge != null) {
            composite(connector, origin, 0, gap)
            val start = bridge.points.first()
            val dx = bridge.points.last().px - start.px
            val dy = bridge.points.last().py - start.py
            val length2 = dx * dx + dy * dy
            for (i in gap.indices) {
                // Do not darken existing ink or extend a round cap past a cut.
                if (gap[i] ushr 24 <= pixels[i] ushr 24) continue
                val x = origin.x + i % SIDE + .5 - start.px
                val y = origin.y + i / SIDE + .5 - start.py
                if (x * dx + y * dy in 0.0..length2) pixels[i] = gap[i]
            }
        }
        crop(origin.x, origin.y, SIDE, SIDE, pixels)?.let(result::add)
    }
    require(result.isNotEmpty())
    return result
}

/** Interpolate in premultiplied space to avoid a colored fringe beside transparent pixels. */
private fun sample(src: IntArray, stride: Int, x: Double, y: Double): Int {
    val left = floor(x).toInt()
    val top = floor(y).toInt()
    val tx = x - left
    val ty = y - top
    val i = top * stride + left
    val a = src[i]
    val b = src[i + 1]
    val c = src[i + stride]
    val d = src[i + stride + 1]
    val wa = (1 - tx) * (1 - ty) * (a ushr 24)
    val wb = tx * (1 - ty) * (b ushr 24)
    val wc = (1 - tx) * ty * (c ushr 24)
    val wd = tx * ty * (d ushr 24)
    val alpha = wa + wb + wc + wd
    if (alpha < .5) return 0
    fun channel(shift: Int): Int {
        val sum = (a ushr shift and 255) * wa + (b ushr shift and 255) * wb +
            (c ushr shift and 255) * wc + (d ushr shift and 255) * wd
        return (sum / alpha).roundToInt()
    }
    return (alpha.roundToInt() shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

/** Pull captured texture perpendicular to the corrected stroke. Pressure and flow stay untouched. */
internal fun InkWork.scaleInk(line: InkStroke, scales: FloatArray): List<InkPatch> {
    val stretch = maxOf(1f - scales.min(), scales.max() - 1f)
    val diameter = line.points.maxOf { maxOf(it.width, before.brushSize(it.brushId) ?: 0f) }
    val pad = ceil(stretch * diameter).toInt() + 2
    val stride = SIDE + 2 * pad
    val source = IntArray(stride * stride)
    val pixels = IntArray(AREA)
    val result = ArrayList<InkPatch>()
    val last = scales.lastIndex
    for (origin in origins(line.patches, pad)) {
        val x = origin.x.toDouble()
        val y = origin.y.toDouble()
        val axis = InkAxis(this, line.points, InkBox(x, y, x + SIDE, y + SIDE))
        val changed = (0 until axis.count).any {
            val j = axis[it]
            scales[j] != 1f || scales[minOf(last, j + 1)] != 1f
        }
        if (!changed) {
            composite(line.patches, origin, 0, pixels)
        } else {
            val box = Footprint()
            composite(line.patches, origin, pad, source, box)
            pixels.fill(0)
            for (v in box.top until box.bottom) for (u in box.left until box.right) {
                val col = u + pad
                val row = v + pad
                val px = x + u + .5
                val py = y + v + .5
                axis.nearest(px, py)
                val a = scales[axis.index]
                val b = scales[minOf(last, axis.index + 1)]
                val factor = 1.0 / (a + (b - a) * axis.t) - 1.0
                val dx = (px - axis.x) * factor
                val dy = (py - axis.y) * factor
                pixels[v * SIDE + u] = if (factor == 0.0 || abs(dx) >= pad - 1 || abs(dy) >= pad - 1) {
                    source[row * stride + col]
                } else sample(source, stride, col + dx, row + dy)
            }
        }
        crop(origin.x, origin.y, SIDE, SIDE, pixels)?.let(result::add)
    }
    return result.ifEmpty { line.patches }
}
