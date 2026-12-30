// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

enum class InkEdit { Erase, Trim, Join, Widen, Narrow }

/** One pen-down gesture, always relative to the immutable pre-gesture drawing. */
object InkEditor {
    const val MAX_SAMPLES = 16_384

    /**
     * [rasterize] captures a plain round stroke for an accurate local eraser or a textured join.
     * Without it, the eraser can only split plain centerlines. [coverage] is the selection's alpha
     * in document pixel coordinates, including zero outside its bounds. Only Erase accepts a selection.
     *
     * No hit returns null. Invalid, unsupported or over-budget edits throw before returning a drawing.
     */
    fun edit(
        before: InkDrawing, action: InkEdit, path: List<InkPoint>, radius: Float,
        rasterize: ((InkStroke) -> List<InkPatch>)? = null,
        coverage: ((x: Int, y: Int) -> Int)? = null,
    ): InkDrawing? {
        require(path.size in 1..MAX_SAMPLES)
        val maxRadius = if (action == InkEdit.Erase) 1024f else 10000f
        require(radius in .05f..maxRadius)
        require(coverage == null || action == InkEdit.Erase)
        val samples = ArrayList<InkPoint>(path.size)
        for (p in path) {
            InkCodec.checkPoint(p, before.brushCount)
            if (samples.lastOrNull()?.samePosition(p) != true) samples.add(p)
        }
        InkCodec.encodedSize(before)
        val work = InkWork(before, rasterize)
        val changed = when (action) {
            InkEdit.Erase -> work.erase(samples, radius.toDouble(), coverage)
            InkEdit.Trim -> work.trim(samples, radius.toDouble())
            InkEdit.Join -> work.join(samples.first(), samples.last(), radius.toDouble())
            InkEdit.Widen, InkEdit.Narrow -> work.adjustWidth(samples, radius.toDouble(), action == InkEdit.Widen)
        } ?: return null
        return before.withStrokes(changed).also { InkCodec.encodedSize(it) }
    }
}

/** Bound pairwise work as well as final file size. Sparse long lines must never allocate a whole canvas. */
internal class InkWork(val before: InkDrawing, val rasterize: ((InkStroke) -> List<InkPatch>)?) {
    // Enough for several full 4096 × 4096 passes, without permitting unbounded segment products.
    private var remaining = 96_000_000L
    private var cuts = InkCodec.MAX_POINTS
    private var generated = InkCodec.MAX_POINTS
    private var patches = InkCodec.MAX_PATCHES
    private var compressed = InkCodec.MAX_BYTES

    fun spend(count: Int) {
        require(count >= 0)
        remaining -= count
        require(remaining >= 0) { "Ink edit exceeds the work budget" }
    }

    fun reserveCut() {
        require(--cuts >= 0)
    }

    fun reservePoints(count: Int) {
        require(count in 0..generated)
        generated -= count
    }

    fun reservePatch(patch: InkPatch) {
        compressed -= patch.compressedSize
        require(--patches >= 0 && compressed >= 0)
    }

    fun impressions(line: InkStroke): List<InkPatch> {
        if (line.patches.isNotEmpty()) return line.patches
        val capture = requireNotNull(rasterize) { "A plain stroke must be captured before editing its pixels" }
        // The host needs an ARGB tile and coverage buffer even for a single dot.
        spend(2 * InkCodec.TILE_SIDE * InkCodec.TILE_SIDE)
        val patches = capture(line)
        InkCodec.encodedSize(before.withStrokes(listOf(line.copy(patches = patches))))
        for (patch in patches) spend(patch.width * patch.height)
        return patches
    }

    /** Null leaves a stroke untouched. An empty replacement removes it. Preserve paint order. */
    inline fun replace(change: (Int, InkStroke) -> List<InkStroke>?): List<InkStroke>? {
        val result = ArrayList<InkStroke>(before.strokes.size)
        var changed = false
        for ((index, stroke) in before.strokes.withIndex()) {
            val replacement = change(index, stroke)
            if (replacement == null) result.add(stroke) else {
                changed = true
                result.addAll(replacement)
            }
            require(result.size <= InkCodec.MAX_STROKES)
        }
        return result.takeIf { changed }
    }
}

private fun InkWork.join(start: InkPoint, end: InkPoint, radius: Double): List<InkStroke>? {
    val a = before.nearest(start, radius, endsOnly = true) ?: return null
    val b = before.nearest(end, radius, endsOnly = true) ?: return null
    val first = before.strokes[a.stroke]
    val second = before.strokes[b.stroke]
    if (first.color != second.color) return null
    val closing = a.stroke == b.stroke
    if (closing && (a.offset == b.offset || first.points.size < 3)) return null

    val left = if (a.offset == 0.0) first.points.asReversed() else first.points
    val right = if (b.offset == 0.0) second.points else second.points.asReversed()
    val tail = left.last()
    val head = right.first()
    val coincident = tail.samePosition(head)
    val points = ArrayList(left)
    if (closing) points.add(head) else points.addAll(if (coincident) right.subList(1, right.size) else right)
    val patches = if (first.patches.isEmpty() && second.patches.isEmpty()) emptyList() else {
        // A genuine Krita preset must never be replaced with an unrelated round connector.
        require(coincident || tail.brushId == 0) { "Cannot reconstruct the source brush for this connector" }
        val bridge = if (coincident) null else InkStroke(first.color, listOf(tail, head))
        joinInk(first, second.takeUnless { closing }, bridge)
    }
    val result = before.strokes.toMutableList()
    result[a.stroke] = InkStroke(first.color, points, patches)
    if (!closing) result.removeAt(b.stroke)
    return result
}
