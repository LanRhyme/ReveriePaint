// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.model.CanvasViewportTransform
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val ROW_HEIGHT = 600f
private const val GAP = 16f

/** Coordinates are centered on the whole sheet. Bounds and sizes stay in the original album order. */
class ReferenceImageLayout internal constructor(
    val size: Size,
    val bounds: List<Rect>,
    private val sources: List<IntSize>,
) {
    internal fun scale(viewport: Size, zoom: Float): Float {
        if (size.isEmpty() || viewport.isEmpty()) return 0f
        return minOf(viewport.width / size.width, viewport.height / size.height) * .92f * zoom
    }

    /** The display bitmap may have been downsampled. Always read pixels in the source image. */
    fun <T> sample(
        at: Offset, viewport: Size, view: CanvasViewportTransform, flipped: Boolean,
        read: (index: Int, x: Int, y: Int) -> T?,
    ): T? {
        val scale = scale(viewport, view.zoom)
        if (scale <= 0f || !scale.isFinite() || !at.isFinite) return null
        val dx = at.x - (viewport.width * .5f + view.panX)
        val dy = at.y - (viewport.height * .5f + view.panY)
        val radians = -view.rotation * (PI / 180.0)
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        val x = (dx * c - dy * s) / if (flipped) -scale else scale
        val y = (dx * s + dy * c) / scale
        for (i in bounds.indices) {
            val b = bounds[i]
            if (!b.contains(Offset(x, y))) continue
            val source = sources[i]
            val col = ((x - b.left) / b.width * source.width).toInt().coerceIn(0, source.width - 1)
            val row = ((y - b.top) / b.height * source.height).toInt().coerceIn(0, source.height - 1)
            return read(i, col, row)
        }
        return null
    }
}

/** Match ReferenceWindow's square-aspect search, including first-match tie breaking and a centered last row. */
fun referenceImageLayout(sizes: List<IntSize>): ReferenceImageLayout {
    if (sizes.isEmpty()) return ReferenceImageLayout(Size.Zero, emptyList(), emptyList())
    val sources = sizes.map { IntSize(it.width.coerceAtLeast(1), it.height.coerceAtLeast(1)) }
    if (sources.size == 1) {
        val w = sources[0].width.toFloat()
        val h = sources[0].height.toFloat()
        return ReferenceImageLayout(Size(w, h), listOf(Rect(-w / 2f, -h / 2f, w / 2f, h / 2f)), sources)
    }
    val n = sources.size
    val widths = FloatArray(n) { sources[it].width.toFloat() / sources[it].height * ROW_HEIGHT }
    var columns = n
    var best = Float.MAX_VALUE
    for (rows in 1..n) {
        val count = (n + rows - 1) / rows
        var widest = 0f
        var totalHeight = 0f
        for (start in 0 until n step count) {
            val end = minOf(start + count, n)
            var width = 0f
            for (i in start until end) width += widths[i]
            widest = maxOf(widest, width + (end - start - 1) * GAP)
            totalHeight += ROW_HEIGHT + if (start > 0) GAP else 0f
        }
        val difference = abs(widest / totalHeight - 1f)
        if (difference < best) {
            best = difference
            columns = count
        }
    }

    val rows = (n + columns - 1) / columns
    val height = rows * ROW_HEIGHT + (rows - 1) * GAP
    val bounds = ArrayList<Rect>(n)
    var width = 0f
    var top = -height / 2f
    for (start in 0 until n step columns) {
        val end = minOf(start + columns, n)
        var span = 0f
        for (i in start until end - 1) span += widths[i] + GAP
        val half = (span + widths[end - 1]) * .5f
        width = maxOf(width, span + (widths[end - 1] + GAP) - GAP)
        var x = 0f
        for (i in start until end) {
            bounds.add(Rect(x - half, top, x + widths[i] - half, top + ROW_HEIGHT))
            x += widths[i] + GAP
        }
        top += ROW_HEIGHT + GAP
    }
    return ReferenceImageLayout(Size(width, height), bounds, sources)
}

fun DrawScope.drawReferenceImages(
    layout: ReferenceImageLayout, view: CanvasViewportTransform, flipped: Boolean, filter: ColorFilter?,
    bitmapAt: (Int) -> ImageBitmap?,
) {
    val scale = layout.scale(size, view.zoom)
    if (scale <= 0f || !scale.isFinite()) return
    withTransform({
        translate(center.x + view.panX, center.y + view.panY)
        rotate(view.rotation, Offset.Zero)
        scale(if (flipped) -scale else scale, scale, Offset.Zero)
    }) {
        for (index in layout.bounds.indices) {
            val image = bitmapAt(index) ?: continue
            val b = layout.bounds[index]
            withTransform({
                translate(b.left, b.top)
                scale(b.width / image.width, b.height / image.height, Offset.Zero)
            }) { drawImage(image, colorFilter = filter) }
        }
    }
}
