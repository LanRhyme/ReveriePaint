// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import java.util.BitSet

data class InkSplit(val inside: InkDrawing, val outside: InkDrawing)

/** Split vector ink like VectorInkRegion.cpp, retaining both editable drawings in document coordinates. */
object InkRegion {
    /**
     * Coverage is tightly packed unsigned alpha in the given box and zero elsewhere. [rasterize] captures
     * a complete plain stroke, including any part outside the visible canvas. No affected pixels returns null.
     */
    fun split(
        source: InkDrawing, x: Int, y: Int, width: Int, height: Int, coverage: ByteArray,
        rasterize: (InkStroke) -> List<InkPatch>,
    ): InkSplit? {
        val mask = Mask(x, y, width, height, coverage)
        InkCodec.encodedSize(source)
        if (source.strokes.isEmpty() || coverage.all { it == 0.toByte() }) return null

        val work = InkWork(source, rasterize)
        val inside = ArrayList<InkStroke>()
        val outside = work.replace { _, line -> work.partition(line, mask, inside) } ?: return null
        fun checked(lines: List<InkStroke>) = source.withStrokes(lines).also { InkCodec.encodedSize(it) }
        return InkSplit(checked(inside), checked(outside))
    }

    /**
     * A new, palette-free gesture captured as cropped, already masked impressions. Only split its axis,
     * never apply feathering twice. Null coverage means a solid rectangle. When just the rim of a broad
     * stroke touches the selection, fit the editable axis to the remaining visible ink.
     */
    fun clipCaptured(
        stroke: InkStroke, x: Int, y: Int, width: Int, height: Int, coverage: ByteArray?,
    ): List<InkStroke> {
        val mask = Mask(x, y, width, height, coverage)
        if (stroke.patches.isEmpty()) return emptyList()
        val source = InkDrawing(listOf(stroke))
        InkCodec.encodedSize(source)
        val work = InkWork(source, null)
        // The ordinary split threshold is 128. Keep fainter islands too, but never bridge a
        // gap where the captured alpha rounded down to zero. A solid selection needs no bitset.
        val painted by lazy(LazyThreadSafetyMode.NONE) { mask.painted(work, stroke.patches) }
        val selected = ArrayList<InkSpan>()
        work.outsideSpans(stroke, mask.bounds, selected) { px, py ->
            val alpha = mask.alpha(px, py)
            if (alpha in 1..127 && painted[mask.index(px, py)]) 255 else alpha
        }
        val parts = if (selected.isEmpty()) emptyList() else work.survivors(stroke, selected)
        // A second island may touch only the rim, beyond the captured centerline. Keep a trim
        // on the first island from taking that detached ink with it.
        val separate = if (coverage != null && (parts.isEmpty() || parts.any { it.hasDistantInk() })) {
            work.separateRims(stroke, mask, painted)
        } else null
        val result = separate ?: parts.ifEmpty { listOf(work.fitRemainder(stroke)) }
        InkCodec.encodedSize(source.withStrokes(result))
        return result
    }

    private fun InkStroke.hasDistantInk(): Boolean {
        val box = points.bounds(includeWidth = true).expanded(1.0)
        return patches.any {
            it.x < box.left || it.y < box.top || it.x + it.width > box.right || it.y + it.height > box.bottom
        }
    }

    /** Separate only visibly disjoint bands, without labeling or allocating a bitmap per island. */
    private fun InkWork.separateRims(stroke: InkStroke, mask: Mask, painted: BitSet): List<InkStroke>? {
        val columns = BitSet()
        val rows = BitSet()
        var i = painted.nextSetBit(0)
        while (i >= 0) {
            columns.set(i % mask.width)
            rows.set(i / mask.width)
            i = painted.nextSetBit(i + 1)
        }
        var groups = listOf(stroke.patches)
        fun separate(used: BitSet, origin: Int, horizontal: Boolean) {
            var start = used.nextSetBit(0)
            if (start < 0 || used.nextClearBit(start) >= used.length()) return
            val split = ArrayList<List<InkPatch>>()
            while (start >= 0) {
                val end = used.nextClearBit(start)
                for (tiles in groups) {
                    spend(32 + tiles.size)
                    val pieces = tiles.mapNotNull { tile -> strip(tile, start + origin, end + origin, horizontal) }
                    if (pieces.isNotEmpty()) split.add(pieces)
                    require(split.size <= InkCodec.MAX_STROKES)
                }
                start = used.nextSetBit(end)
            }
            groups = split
        }
        separate(columns, mask.x, true)
        separate(rows, mask.y, false)
        if (groups.size <= 1) return null
        return groups.map { patches ->
            spend(stroke.points.size)
            val part = fitRemainder(stroke.copy(patches = patches))
            reservePoints(part.points.size)
            part
        }
    }

    private fun InkWork.strip(tile: InkPatch, from: Int, to: Int, horizontal: Boolean): InkPatch? {
        val x = if (horizontal) maxOf(tile.x, from) else tile.x
        val y = if (horizontal) tile.y else maxOf(tile.y, from)
        val w = if (horizontal) minOf(tile.x + tile.width, to) - x else tile.width
        val h = if (horizontal) tile.height else minOf(tile.y + tile.height, to) - y
        if (w <= 0 || h <= 0) return null
        if (w == tile.width && h == tile.height) return tile
        val offset = (y - tile.y) * tile.width + (x - tile.x)
        return cropInkPatch(x, y, w, h, unpack(tile), tile.width, offset)?.also { reservePatch(it) }
    }

    private class Mask(
        val x: Int, val y: Int, val width: Int, height: Int, private val coverage: ByteArray?,
    ) {
        init {
            require(width > 0 && height > 0 && width.toLong() * height <= InkCodec.MAX_PATCH_PIXELS)
            require(coverage == null || width * height == coverage.size)
            require(x <= Int.MAX_VALUE - width && y <= Int.MAX_VALUE - height)
        }

        private val right = x + width
        private val bottom = y + height
        val bounds = InkBox(x.toDouble(), y.toDouble(), right.toDouble(), bottom.toDouble())

        fun intersects(patch: InkPatch) = patch.x < right && patch.y < bottom &&
            patch.x + patch.width > x && patch.y + patch.height > y

        fun alpha(px: Int, py: Int): Int {
            if (px < x || py < y || px >= right || py >= bottom) return 0
            if (coverage == null) return 255
            return coverage[index(px, py)].toInt() and 255
        }

        fun index(px: Int, py: Int): Int = (py - y) * width + (px - x)

        fun painted(work: InkWork, patches: List<InkPatch>): BitSet {
            val pixels = BitSet(width * (bottom - y))
            for (patch in patches) {
                require(patch.x >= x && patch.y >= y && patch.x + patch.width <= right &&
                    patch.y + patch.height <= bottom)
                val argb = work.unpack(patch)
                for (i in argb.indices) {
                    if (argb[i] ushr 24 != 0) {
                        pixels.set(index(patch.x + i % patch.width, patch.y + i / patch.width))
                    }
                }
            }
            require(!pixels.isEmpty)
            return pixels
        }
    }

    private fun InkWork.partition(
        line: InkStroke, mask: Mask, inside: MutableList<InkStroke>,
    ): List<InkStroke>? {
        if (line.patches.isEmpty()) {
            if (!line.points.bounds(includeWidth = true).expanded(1.0).touches(mask.bounds)) return null
        } else if (line.patches.none(mask::intersects)) return null

        val picked = ArrayList<InkPatch>()
        val kept = ArrayList<InkPatch>()
        for (patch in impressions(line)) {
            // Whole captured tiles can survive without going through crop(), which budgets new tiles.
            if (line.patches.isEmpty()) reservePatch(patch)
            if (mask.intersects(patch)) partitionPatch(patch, mask, picked, kept) else kept.add(patch)
        }
        if (picked.isEmpty()) return null

        // The 128 threshold splits the editable axis. Feathered pixels on either side are independent of it.
        val selected = ArrayList<InkSpan>()
        val remaining = outsideSpans(line, mask.bounds, selected, mask::alpha)
        val chosen = parts(line, picked, selected)
        require(chosen.size in 1..(InkCodec.MAX_STROKES - inside.size))
        inside.addAll(chosen)
        return parts(line, kept, remaining)
    }

    private fun InkWork.parts(line: InkStroke, tiles: List<InkPatch>, spans: List<InkSpan>): List<InkStroke> {
        if (tiles.isEmpty()) return emptyList()
        val unchanged = tiles.size == line.patches.size && tiles.indices.all { tiles[it] === line.patches[it] }
        return survivors(if (unchanged) line else line.copy(patches = tiles), spans)
    }

    private fun InkWork.partitionPatch(
        patch: InkPatch, mask: Mask, picked: MutableList<InkPatch>, kept: MutableList<InkPatch>,
    ) {
        val pixels = unpack(patch)
        var selected: IntArray? = null
        var remainder = false
        for (i in pixels.indices) {
            val alpha = pixels[i] ushr 24
            if (alpha == 0) continue
            val coverage = mask.alpha(patch.x + i % patch.width, patch.y + i / patch.width)
            val amount = (alpha * coverage + 127) / 255
            if (amount < alpha) remainder = true
            if (amount == 0) continue
            val rgb = pixels[i] and 0xffffff
            if (selected == null) selected = IntArray(pixels.size)
            selected[i] = rgb or (amount shl 24)
            pixels[i] = if (amount == alpha) 0 else rgb or ((alpha - amount) shl 24)
        }
        when {
            selected == null -> kept.add(patch)
            !remainder -> picked.add(patch)
            else -> {
                crop(patch.x, patch.y, patch.width, patch.height, selected)?.let(picked::add)
                crop(patch.x, patch.y, patch.width, patch.height, pixels)?.let(kept::add)
            }
        }
    }
}
