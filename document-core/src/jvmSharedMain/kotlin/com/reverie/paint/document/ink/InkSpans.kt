// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.nextDown

/** Keep both sides of an optional selection in one pass, even across sparse connectors. */
internal inline fun InkWork.outsideSpans(
    line: InkStroke, bounds: InkBox, picked: MutableList<InkSpan>? = null, alpha: (Int, Int) -> Int,
): List<InkSpan> {
    val points = line.points
    val inside = bounds.selected(points.first().px, points.first().py, alpha)
    if (points.size == 1) {
        val dot = InkSpan(0.0, 0.0)
        if (inside) picked?.add(dot)
        return if (inside) emptyList() else listOf(dot)
    }
    val spans = InkSpans(this, picked, inside)
    val window = InkWindow()
    var budget = 16_000_000
    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        if (!window.intersects(a, b, bounds)) continue
        val dx = b.px - a.px
        val dy = b.py - a.py
        val length = maxOf(abs(dx), abs(dy))
        val steps = maxOf(1, ceil(length * (window.hi - window.lo) * 2).toInt())
        budget -= steps
        require(budget >= 0)
        spend(steps + 1)
        var previous = window.lo
        for (j in 0..steps) {
            val t = window.lo + (window.hi - window.lo) * j / steps
            if (bounds.selected(a.px + dx * t, a.py + dy * t, alpha) != spans.inside) {
                var left = previous
                var right = t
                repeat(8) {
                    val mid = (left + right) * .5
                    val hit = bounds.selected(a.px + dx * mid, a.py + dy * mid, alpha)
                    if (hit == spans.inside) left = mid else right = mid
                }
                spans.transition(i + (left + right) * .5)
            }
            previous = t
        }
        if (window.hi < 1 && spans.inside) spans.transition(i + window.hi)
    }
    spans.transition(points.lastIndex.toDouble())
    return spans.kept
}

private inline fun InkBox.selected(x: Double, y: Double, alpha: (Int, Int) -> Int): Boolean {
    if (x < left || y < top || x >= right || y >= bottom) return false
    val value = alpha(floor(x).toInt(), floor(y).toInt())
    require(value in 0..255)
    return value >= 128
}

internal class InkSpans(
    private val work: InkWork, private val picked: MutableList<InkSpan>?, var inside: Boolean,
) {
    val kept = ArrayList<InkSpan>()
    private var start = 0.0

    fun transition(offset: Double) {
        work.reserveCut()
        if (offset > start + EPS) (if (inside) picked else kept)?.add(InkSpan(start, offset))
        start = offset
        inside = !inside
    }
}

internal fun List<InkSpan>.coversAxis(line: InkStroke) =
    size == 1 && first().start == 0.0 && first().end == line.points.lastIndex.toDouble()

/** Assign partially erased pixels to the nearest surviving piece without growing a new round cap. */
internal fun InkWork.survivors(line: InkStroke, spans: List<InkSpan>): List<InkStroke> {
    if (spans.isEmpty()) return if (line.patches.isEmpty()) emptyList() else listOf(fitRemainder(line))
    if (spans.coversAxis(line)) return listOf(line)
    val end = line.points.lastIndex.toDouble()
    val wrap = line.closed && spans.size > 1 && spans.first().start == 0.0 && spans.last().end == end
    val count = if (wrap) spans.lastIndex else spans.size
    require(count <= InkCodec.MAX_STROKES)
    fun boundary(i: Int) = (spans[i - 1].end + spans[i].start) * .5
    return buildList {
        for (i in 0 until count) {
            val prior = if (i == 0 && wrap) count else i
            val arc = InkSpan(spans[prior].start, spans[i].end)
            val pixels = if (count == 1) null else InkSpan(
                if (prior == 0) 0.0 else boundary(prior),
                if (i == spans.lastIndex) end else boundary(i + 1).nextDown(),
            )
            fragment(line, arc, pixels)?.let(::add)
        }
    }
}
