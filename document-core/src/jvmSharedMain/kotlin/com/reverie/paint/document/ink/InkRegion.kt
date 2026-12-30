// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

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
        require(width > 0 && height > 0 && width.toLong() * height == coverage.size.toLong())
        require(coverage.size <= InkCodec.MAX_PATCH_PIXELS)
        require(x <= Int.MAX_VALUE - width && y <= Int.MAX_VALUE - height)
        InkCodec.encodedSize(source)
        if (source.strokes.isEmpty() || coverage.all { it == 0.toByte() }) return null

        val mask = Mask(x, y, width, height, coverage)
        val work = InkWork(source, rasterize)
        val inside = ArrayList<InkStroke>()
        val outside = work.replace { _, line -> work.partition(line, mask, inside) } ?: return null
        fun checked(lines: List<InkStroke>) = source.withStrokes(lines).also { InkCodec.encodedSize(it) }
        return InkSplit(checked(inside), checked(outside))
    }

    private class Mask(
        val x: Int, val y: Int, val width: Int, height: Int, val coverage: ByteArray,
    ) {
        private val right = x + width
        private val bottom = y + height
        val bounds = InkBox(x.toDouble(), y.toDouble(), right.toDouble(), bottom.toDouble())

        fun intersects(patch: InkPatch) = patch.x < right && patch.y < bottom &&
            patch.x + patch.width > x && patch.y + patch.height > y

        fun alpha(px: Int, py: Int): Int {
            if (px < x || py < y || px >= right || py >= bottom) return 0
            return coverage[(py - y) * width + (px - x)].toInt() and 255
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
