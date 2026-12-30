// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkStroke
import com.reverie.paint.document.ink.cropInkPatch
import com.reverie.paint.document.ink.inkOver
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

private const val SIDE = InkCodec.TILE_SIDE
private const val MARK = -1

/** Project an immutable vector layer or capture a plain stroke for an eraser / join edit. */
internal class DesktopInkRenderer(val width: Int, val height: Int) {
    init {
        require(width in 1..ReverieCoreBridge.MAX_SIDE && height in 1..ReverieCoreBridge.MAX_SIDE)
    }

    fun rasterize(stroke: InkStroke): List<InkPatch> = capture(stroke, Rectangle(width, height))

    /** Preserve off-canvas ink for cut / copy. Use the whole aligned extent and tile cap from VectorInkRegion. */
    fun rasterizeFull(stroke: InkStroke): List<InkPatch> {
        checkDrawing(listOf(stroke))
        if (stroke.patches.isNotEmpty()) return stroke.patches
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        for (p in stroke.points) {
            val pad = p.width * .5 + 1
            left = minOf(left, floor((p.x - pad) / SIDE).toInt())
            top = minOf(top, floor((p.y - pad) / SIDE).toInt())
            right = maxOf(right, ceil((p.x + pad) / SIDE).toInt())
            bottom = maxOf(bottom, ceil((p.y + pad) / SIDE).toInt())
        }
        val columns = right - left
        val rows = bottom - top
        require(columns.toLong() * rows <= InkCodec.MAX_PATCH_PIXELS / (SIDE * SIDE))
        return capture(stroke, Rectangle(left * SIDE, top * SIDE, columns * SIDE, rows * SIDE))
    }

    private fun capture(stroke: InkStroke, extent: Rectangle): List<InkPatch> = buildList {
        Projection(listOf(stroke), extent = extent).paint { tile, pixels -> tile.crop(pixels)?.let(::add) }
    }

    fun render(drawing: InkDrawing): IntArray {
        require(width.toLong() * height <= desktopRasterLimits.maxPixels)
        val plan = Projection(drawing.strokes)
        val argb = IntArray(width * height)
        plan.paint { tile, pixels -> tile.copyTo(argb, width, pixels) }
        return argb
    }

    /**
     * A transformed projection has no pixels for newly visible areas outside its old canvas.
     * Fill just those strips from the complete paths, preserving imported pixels in the overlap.
     * Coordinates are in the destination canvas and the right / bottom edges are exclusive.
     */
    fun renderExposed(drawing: InkDrawing, argb: IntArray, x: Int, y: Int, oldWidth: Int, oldHeight: Int) {
        require(argb.size == width * height)
        paintExposed(drawing, x, y, oldWidth, oldHeight) { tile, pixels -> tile.copyTo(argb, width, pixels) }
    }

    /** Only send occupied parts of the margins to native. Tiles are disjoint and never cover the old projection. */
    fun renderExposed(drawing: InkDrawing, x: Int, y: Int, oldWidth: Int, oldHeight: Int): Array<IntArray> {
        val packets = ArrayList<IntArray>()
        paintExposed(drawing, x, y, oldWidth, oldHeight) { tile, pixels ->
            tile.packet(pixels)?.let(packets::add)
        }
        return packets.toTypedArray()
    }

    private fun paintExposed(
        drawing: InkDrawing, x: Int, y: Int, oldWidth: Int, oldHeight: Int, emit: (Tile, IntArray) -> Unit,
    ) {
        require(oldWidth > 0 && oldHeight > 0)
        fun strip(left: Int, top: Int, right: Int, bottom: Int) {
            if (left >= right || top >= bottom) return
            val area = Rectangle(left, top, right - left, bottom - top)
            Projection(drawing.strokes, extent = area).paint(emit)
        }
        val left = x.coerceIn(0, width)
        val top = y.coerceIn(0, height)
        val right = (x + oldWidth).coerceIn(0, width)
        val bottom = (y + oldHeight).coerceIn(0, height)
        strip(0, 0, width, top)
        strip(0, bottom, width, height)
        strip(0, top, left, bottom)
        strip(right, top, width, bottom)
    }

    /** Recompose every contributor to the changed area. Retain the stored projection outside it. */
    fun update(before: InkDrawing, after: InkDrawing, argb: IntArray) {
        require(argb.size == width * height)
        Projection(after.strokes, before.strokes).paint { tile, pixels -> tile.copyTo(argb, width, pixels) }
    }

    /**
     * Index clipped segments once, in paint order. A diagonal through a large canvas should visit a narrow
     * strip of tiles. Bound both the index and the work of scan-converting dense overlapping geometry.
     */
    private inner class Projection(
        val lines: List<InkStroke>, before: List<InkStroke>? = null,
        val extent: Rectangle = Rectangle(width, height),
    ) {
        private val columns = (extent.width + SIDE - 1) / SIDE
        private val tiles = arrayOfNulls<Tile>(columns * ((extent.height + SIDE - 1) / SIDE))
        private val partial = before != null
        private var probes = 12_000_000
        private var references = 2_000_000
        private var contours = 200_000
        private var scanlines = 32_000_000

        init {
            checkDrawing(lines)
            if (before != null) {
                checkDrawing(before)
                changedLines(before, lines) { index(it, MARK) }
            }
            if (!partial || tiles.any { it != null }) {
                for ((i, line) in lines.withIndex()) index(line, i)
            }
        }

        fun paint(emit: (Tile, IntArray) -> Unit) {
            if (tiles.none { it != null }) return
            val painter = TilePainter()
            try {
                for (tile in tiles) if (tile != null) emit(tile, painter.paint(tile, lines))
            } finally {
                painter.dispose()
            }
        }

        private fun index(line: InkStroke, stroke: Int) {
            if (line.patches.isNotEmpty()) {
                for ((i, patch) in line.patches.withIndex()) {
                    val x0 = maxOf(0, patch.x - extent.x)
                    val y0 = maxOf(0, patch.y - extent.y)
                    val x1 = minOf(extent.width, patch.x + patch.width - extent.x)
                    val y1 = minOf(extent.height, patch.y + patch.height - extent.y)
                    if (x0 >= x1 || y0 >= y1) continue
                    for (row in y0 / SIDE..(y1 - 1) / SIDE) {
                        visit(stroke, i, row, x0, y0, x1, y1, false)
                    }
                }
                return
            }
            if (line.color ushr 24 == 0) return
            var prev = line.points.first()
            for ((i, p) in line.points.withIndex()) {
                if (i == 0 || prev.x != p.x || prev.y != p.y || prev.width != p.width) segment(prev, p, stroke, i)
                prev = p
            }
        }

        private fun segment(a: InkPoint, b: InkPoint, stroke: Int, index: Int) {
            val radius = maxOf(a.width, b.width) * .5 + 1
            val ax = a.x.toDouble() - extent.x
            val ay = a.y.toDouble() - extent.y
            val bx = b.x.toDouble() - extent.x
            val by = b.y.toDouble() - extent.y
            if (minOf(ax, bx) - radius >= extent.width || maxOf(ax, bx) + radius <= 0) return
            val y0 = maxOf(0, floor(minOf(ay, by) - radius).toInt())
            val y1 = minOf(extent.height, ceil(maxOf(ay, by) + radius).toInt())
            if (y0 >= y1) return
            val dx = bx - ax
            val dy = by - ay
            fun xAt(y: Double): Double = ax + dx * ((y - ay) / dy).coerceIn(0.0, 1.0)
            for (row in y0 / SIDE..(y1 - 1) / SIDE) {
                require(--probes >= 0)
                val start = if (dy == 0.0) ax else xAt(row * SIDE - radius)
                val end = if (dy == 0.0) bx else xAt((row + 1) * SIDE + radius)
                val x0 = maxOf(0, floor(minOf(start, end) - radius).toInt())
                val x1 = minOf(extent.width, ceil(maxOf(start, end) + radius).toInt())
                if (x0 < x1) visit(stroke, index, row, x0, y0, x1, y1, true)
            }
        }

        private fun visit(
            stroke: Int, index: Int, row: Int, x0: Int, y0: Int, x1: Int, y1: Int, geometry: Boolean,
        ) {
            val y = row * SIDE
            val top = maxOf(0, y0 - y)
            val bottom = minOf(SIDE, y1 - y)
            for (col in x0 / SIDE..(x1 - 1) / SIDE) {
                require(--probes >= 0)
                val x = col * SIDE
                val left = maxOf(0, x0 - x)
                val right = minOf(SIDE, x1 - x)
                val id = row * columns + col
                val tile = if (partial && stroke != MARK) {
                    val dirty = tiles[id] ?: continue
                    if (left >= dirty.right || right <= dirty.left) continue
                    if (top >= dirty.bottom || bottom <= dirty.top) continue
                    dirty
                } else {
                    val area = tiles[id] ?: Tile(x + extent.x, y + extent.y).also { tiles[id] = it }
                    area.include(left, top, right, bottom)
                    area
                }
                if (stroke == MARK) continue
                require(--references >= 0)
                val run = tile.append(stroke, index)
                if (!geometry) continue
                if (run == 1) require(--contours >= 0)
                require(run <= 32_768)
                // Dense, self-intersecting paths cost more per row as their active edge list grows.
                scanlines -= (bottom - top) * (1 + (run - 1) / SIDE)
                require(scanlines >= 0)
            }
        }
    }
}

private fun checkDrawing(lines: List<InkStroke>) {
    require(lines.size <= InkCodec.MAX_STROKES)
    var points = InkCodec.MAX_POINTS
    var patches = InkCodec.MAX_PATCHES
    var pixels = InkCodec.MAX_PATCH_PIXELS
    for (line in lines) {
        require(line.points.size in 1..points && line.patches.size <= patches)
        points -= line.points.size
        patches -= line.patches.size
        for (p in line.points) {
            require(p.x in -1_000_000f..1_000_000f && p.y in -1_000_000f..1_000_000f && p.width in .1f..2048f)
        }
        for (patch in line.patches) {
            pixels -= patch.width * patch.height
            require(pixels >= 0)
        }
    }
}

/** Retain a paint-order subsequence. InkEditor shares untouched stroke instances across splits and removals. */
private inline fun changedLines(before: List<InkStroke>, after: List<InkStroke>, mark: (InkStroke) -> Unit) {
    var start = 0
    var oldEnd = before.size
    var newEnd = after.size
    while (start < minOf(oldEnd, newEnd) && before[start] == after[start]) start++
    while (oldEnd > start && newEnd > start && before[oldEnd - 1] == after[newEnd - 1]) {
        oldEnd--
        newEnd--
    }
    val positions = IdentityHashMap<InkStroke, Int>()
    for (i in start until oldEnd) positions[before[i]] = i
    val kept = BooleanArray(oldEnd - start)
    var last = start - 1
    for (i in start until newEnd) {
        val line = after[i]
        val previous = positions.remove(line) ?: -1
        if (previous <= last) mark(line) else {
            kept[previous - start] = true
            last = previous
        }
    }
    for (i in start until oldEnd) if (!kept[i - start]) mark(before[i])
}

private class Tile(val x: Int, val y: Int) {
    var left = SIDE
    var top = SIDE
    var right = 0
    var bottom = 0
    private var lastStroke = -1
    private var runLength = 0
    // Negative values start a stroke, followed by its point or patch indices.
    var entries = IntArray(8)
    var size = 0

    fun include(l: Int, t: Int, r: Int, b: Int) {
        left = minOf(left, l)
        top = minOf(top, t)
        right = maxOf(right, r)
        bottom = maxOf(bottom, b)
    }

    fun append(stroke: Int, index: Int): Int {
        if (size + 2 > entries.size) entries = entries.copyOf(entries.size * 2)
        if (lastStroke != stroke) {
            entries[size++] = stroke.inv()
            lastStroke = stroke
            runLength = 0
        }
        entries[size++] = index
        return ++runLength
    }

    fun copyTo(argb: IntArray, stride: Int, pixels: IntArray, start: Int = (top + y) * stride + x + left) {
        var dest = start
        for (row in top until bottom) {
            pixels.copyInto(argb, dest, row * SIDE + left, row * SIDE + right)
            dest += stride
        }
    }

    /** DesktopJniInk expects x, y, width, height and straight ARGB. The painter reuses its pixel buffer. */
    fun packet(pixels: IntArray): IntArray? {
        if ((top until bottom).none { row -> (left until right).any { pixels[row * SIDE + it] != 0 } }) return null
        val width = right - left
        val height = bottom - top
        return IntArray(4 + width * height).also {
            it[0] = x + left
            it[1] = y + top
            it[2] = width
            it[3] = height
            copyTo(it, width, pixels, 4)
        }
    }

    fun crop(pixels: IntArray): InkPatch? = cropInkPatch(
        x + left, y + top, right - left, bottom - top, pixels, SIDE, top * SIDE + left,
    )
}

/** Java2D only computes AA coverage. Color and opacity use the same straight ARGB math as DesktopRaster::over. */
private class TilePainter {
    private val pixels = IntArray(SIDE * SIDE)
    private val coverage = BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_ARGB)
    private val mask = (coverage.raster.dataBuffer as DataBufferInt).data
    private val graphics = coverage.createGraphics().apply {
        composite = AlphaComposite.Src
        color = Color.WHITE
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    }
    private val path = Path2D.Double(Path2D.WIND_NON_ZERO)
    private val ellipse = Ellipse2D.Double()

    fun dispose() = graphics.dispose()

    fun paint(tile: Tile, lines: List<InkStroke>): IntArray {
        pixels.fill(0)
        var cursor = 0
        while (cursor < tile.size) {
            val stroke = lines[tile.entries[cursor++].inv()]
            if (stroke.patches.isNotEmpty()) {
                while (cursor < tile.size && tile.entries[cursor] >= 0) {
                    stamp(tile, stroke.patches[tile.entries[cursor++]])
                }
                continue
            }
            path.reset()
            while (cursor < tile.size && tile.entries[cursor] >= 0) {
                val i = tile.entries[cursor++]
                append(tile, stroke.points[i], if (i == 0) null else stroke.points[i - 1])
            }
            fill(tile, stroke.color)
        }
        return pixels
    }

    private fun stamp(tile: Tile, patch: InkPatch) {
        val x = patch.x - tile.x
        val y = patch.y - tile.y
        val left = maxOf(tile.left, x)
        val right = minOf(tile.right, x + patch.width)
        val top = maxOf(tile.top, y)
        val bottom = minOf(tile.bottom, y + patch.height)
        val argb = patch.argb()
        for (row in top until bottom) {
            var src = (row - y) * patch.width + left - x
            var dst = row * SIDE + left
            repeat(right - left) {
                pixels[dst] = inkOver(argb[src++], pixels[dst])
                dst++
            }
        }
    }

    /** Match VectorInk.cpp. The cap and tapered quad wind in the same direction for a single-opacity union. */
    private fun append(tile: Tile, p: InkPoint, previous: InkPoint?) {
        val x = p.x.toDouble() - tile.x
        val y = p.y.toDouble() - tile.y
        val d = p.width.toDouble()
        ellipse.setFrame(x - d * .5, y - d * .5, d, d)
        if (ellipse.intersects(0.0, 0.0, SIDE.toDouble(), SIDE.toDouble())) path.append(ellipse, false)
        if (previous == null) return
        val px = previous.x.toDouble() - tile.x
        val py = previous.y.toDouble() - tile.y
        val length = hypot(x - px, y - py)
        if (length <= 1e-6) return
        val nx = (py - y) * .5 / length
        val ny = (x - px) * .5 / length
        path.moveTo(px - nx * previous.width, py - ny * previous.width)
        path.lineTo(x - nx * d, y - ny * d)
        path.lineTo(x + nx * d, y + ny * d)
        path.lineTo(px + nx * previous.width, py + ny * previous.width)
        path.closePath()
    }

    private fun fill(tile: Tile, color: Int) {
        val bounds = path.bounds
        val left = maxOf(tile.left, bounds.x)
        val top = maxOf(tile.top, bounds.y)
        val right = minOf(tile.right, bounds.x + bounds.width)
        val bottom = minOf(tile.bottom, bounds.y + bounds.height)
        if (right <= left || bottom <= top) return
        for (y in top until bottom) mask.fill(0, y * SIDE + left, y * SIDE + right)
        graphics.setClip(left, top, right - left, bottom - top)
        graphics.fill(path)
        val alpha = color ushr 24
        for (y in top until bottom) for (i in y * SIDE + left until y * SIDE + right) {
            val amount = ((mask[i] ushr 24) * alpha + 127) / 255
            if (amount != 0) pixels[i] = inkOver((color and 0xffffff) or (amount shl 24), pixels[i])
        }
    }
}
