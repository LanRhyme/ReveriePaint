// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.util.zip.ZipFile
import kotlin.math.abs

/** Keep Android's initial canvas and all non-default samples, including hidden layers and mask-only marks. */
internal class RevpTileBounds(private val project: RasterProject, private val limits: RasterLimits) {
    private val original = project.document
    private val planes = original.planeCount
    var left = 0
        private set
    var top = 0
        private set
    private var right = original.width
    private var bottom = original.height
    val width get() = right - left
    val height get() = bottom - top

    private fun checkSize() {
        if (!limits.fitsDocument(width, height, planes, project.selectionSources.size)) fail(ProjectIssue.LIMIT)
    }

    fun scan(zip: ZipFile, stream: RevpTileStream, paper: Boolean, checkActive: () -> Unit): Int {
        checkSize()
        val tiles = TileOrigins()
        var default = 0
        stream.read(zip, checkActive, onDefault = { value ->
            default = value
            // ReverieCoreDocument uses a projection color. Never discard unexpected background paint.
            if (paper) supported(value == 0)
        }) { x, y, samples ->
            supported(!paper)
            tiles.add(x, y)
            if (x < left || y < top || x + REVP_TILE > right || y + REVP_TILE > bottom) {
                extend(x, y, samples, default)
                checkSize()
            }
        }
        return default
    }

    /** The empty fringe of a shifted 64x64 tile must not expand a drawing past its memory or side limit. */
    private fun extend(x: Int, y: Int, samples: IntArray, default: Int) {
        for (row in 0 until REVP_TILE) {
            val offset = row * REVP_TILE
            var start = 0
            while (start < REVP_TILE && samples[offset + start] == default) start++
            if (start == REVP_TILE) continue
            var end = REVP_TILE
            while (samples[offset + end - 1] == default) end--
            left = minOf(left, x + start)
            right = maxOf(right, x + end)
            top = minOf(top, y + row)
            bottom = maxOf(bottom, y + row + 1)
        }
    }

    fun document(defaults: Map<String, Int>): RasterDocument {
        val layers = original.layers.mapIndexed { index, layer ->
            val node = layer.node
            val mask = project.sources[index].maskPath?.let { defaults.getValue(it) }
            if (mask != null) supported(mask == 0 || mask == 255)
            val moved = left != 0 || top != 0
            val panel = node.panelJson?.let { PanelMetadata.transformGroup(it, dx = -left, dy = -top) }
            val text = if (!moved) node.textItems else node.textItems.map {
                it.copy(posX = it.posX - left, posY = it.posY - top)
            }
            layer.copy(node = node.copy(maskDefaultBlack = mask == 0, textItems = text, panelJson = panel))
        }
        return original.copy(width = width, height = height, layers = layers).also(limits::validate)
    }

    /** Only default padding can fall outside the first pass bounds. All planes use the same world origin. */
    inline fun copyRows(
        x: Int, y: Int, copy: (from: Int, to: Int, count: Int) -> Unit,
    ) {
        val start = maxOf(x, left)
        val count = minOf(x + REVP_TILE, right) - start
        if (count <= 0) return
        for (line in maxOf(y, top) until minOf(y + REVP_TILE, bottom)) {
            copy((line - y) * REVP_TILE + start - x, (line - top) * width + start - left, count)
        }
    }
}

/** Devices may have arbitrary translations. Detect overlaps even across part or grid boundaries. */
private class TileOrigins {
    private val origins = mutableMapOf<Long, Pair<Int, Int>>()
    private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)

    fun add(x: Int, y: Int) {
        val column = x shr 6
        val row = y shr 6
        for (cy in row - 1..row + 1) for (cx in column - 1..column + 1) {
            val (px, py) = origins[key(cx, cy)] ?: continue
            valid(abs(px - x) >= REVP_TILE || abs(py - y) >= REVP_TILE)
        }
        origins[key(column, row)] = x to y
    }
}
