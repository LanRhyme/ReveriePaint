// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Cases from tests/native/vector_ink_test.cpp, including sparse sweeps and intersection order. */
class InkEditorTest {
    private fun p(x: Int, y: Int, width: Float = 4f) = InkPoint(x.toFloat(), y.toFloat(), width)
    private fun line(vararg points: InkPoint) = InkStroke(0x80336699.toInt(), points.toList())
    private fun drawing(vararg strokes: InkStroke) = InkDrawing(strokes.toList())

    private val base = line(
        p(0, 20, 2f).copy(pressure = .5f, tiltX = -10f, tiltY = 20f, rotation = 80f),
        p(100, 20).copy(tiltX = 30f, tiltY = 40f, rotation = 100f, elapsedMs = 100f),
    )
    private val left = line(p(25, 0), p(25, 50))
    private val right = line(p(75, 0), p(75, 50))
    private val grid = drawing(base, left, right)

    private fun InkDrawing.edit(action: InkEdit, vararg points: InkPoint, radius: Float = 2f): List<InkStroke> {
        val original = InkCodec.encode(this)
        val after = assertNotNull(InkEditor.edit(this, action, points.toList(), radius))
        assertContentEquals(original, InkCodec.encode(this))
        val bytes = InkCodec.encode(after)
        assertContentEquals(bytes, InkCodec.encode(InkCodec.decode(bytes)))
        return after.strokes
    }

    @Test fun trimInterpolatesSampleAttributesAndKeepsUnrelatedStrokesByReference() {
        val result = grid.edit(InkEdit.Trim, p(50, 21))
        assertEquals(4, result.size)
        assertEquals(InkPoint(25f, 20f, 2.5f, .625f, 0f, 25f, 85f, 25f), result[0].points.last())
        assertEquals(InkPoint(75f, 20f, 3.5f, .875f, 20f, 35f, 95f, 75f), result[1].points.first())
        assertSame(left, result[2])
        assertSame(right, result[3])
        assertNull(InkEditor.edit(grid, InkEdit.Trim, listOf(p(50, 40)), 2f))
        assertTrue(drawing(base).edit(InkEdit.Trim, p(50, 20)).isEmpty())
    }

    @Test fun sparseSweepCutsAllCrossedTipsRelativeToTheOriginalDrawing() {
        val tips = grid.edit(InkEdit.Trim, p(0, 5), p(100, 5))
        assertSame(base, tips[0])
        assertEquals(p(25, 20), tips[1].points.first())
        assertEquals(p(75, 20), tips[2].points.first())
        assertEquals(tips, grid.edit(InkEdit.Trim, p(0, 5), p(50, 5), p(100, 5), p(0, 5)))
        val cuts = grid.edit(InkEdit.Trim, p(0, 5), p(100, 5), p(120, 40), p(0, 40), p(50, 40), p(50, 0))
        assertEquals(2, cuts.size)
        assertEquals(25f, cuts[0].points.last().x)
        assertEquals(75f, cuts[1].points.first().x)
        val along = grid.edit(InkEdit.Trim, p(-10, 20), p(110, 20))
        assertEquals(2, along.size)
        assertTrue(along.all { it.points.last().y == 20f })
    }

    @Test fun nearbyJunctionDoesNotTurnInternalSamplesIntoRoundCaps() {
        val dense = line(p(0, 20), p(24, 20), p(25, 20), p(26, 20), p(100, 20))
        val tee = line(p(25, 20), p(25, 50))
        for (stroke in listOf(base, dense)) {
            val edge = drawing(stroke, tee).edit(InkEdit.Trim, p(23, 0), p(23, 30))
            assertEquals(25f, edge.first().points.first().x)
            assertEquals(100f, edge.first().points.last().x)
        }
        val path = InkStroke(-1, List(97) { p(it, 20) })
        val dividers = drawing(path, line(p(32, 0), p(32, 40)), line(p(64, 0), p(64, 40)))
        val tips = dividers.edit(InkEdit.Trim, p(10, 0), p(10, 60), p(90, 60), p(90, 0))
        assertEquals(path.points.subList(32, 65), tips[0].points)
    }

    @Test fun nearestCenterlineWinsThenPaintOrderBreaksATie() {
        val top = line(p(0, 20), p(100, 20))
        val dot = line(p(30, 21))
        val result = drawing(base, top, dot).edit(InkEdit.Trim, p(30, 20))
        assertSame(base, result.first())
        assertSame(dot, result.last())
        assertEquals(2, result.size)
        assertTrue(drawing(dot).edit(InkEdit.Trim, p(0, 21), p(45, 21)).isEmpty())
        assertNull(InkEditor.edit(drawing(dot), InkEdit.Trim, listOf(p(0, 21), p(30, 0)), 2f))
    }

    @Test fun trimUnderstandsClosedSeamsAndSelfCrossings() {
        val open = drawing(line(p(0, 0), p(30, 0), p(30, 30), p(0, 30)))
        val loop = open.edit(InkEdit.Join, p(0, 0), p(0, 30)).single()
        assertTrue(loop.closed)
        val crossed = drawing(loop, line(p(15, -10), p(15, 40)))
        assertTrue(crossed.edit(InkEdit.Trim, p(0, 15))[0].points.all { it.x >= 15 })
        assertTrue(crossed.edit(InkEdit.Trim, p(30, 15))[0].points.all { it.x <= 15 })
        val bow = drawing(line(p(0, 0), p(40, 40), p(0, 40), p(40, 0)))
        val tails = bow.edit(InkEdit.Trim, p(20, 40))
        assertEquals(p(20, 20), tails[0].points.last())
        assertEquals(p(20, 20), tails[1].points.first())
        assertTrue(bow.edit(InkEdit.Trim, p(-10, 5), p(50, 5)).single().closed)
    }

    @Test fun joinsOnlyCompatibleOpenEndpointsAndKeepsTheStartingStrokeOrder() {
        val extra = line(p(200, 20), p(108, 20))
        val marker = line(p(58, 71))
        val gap = drawing(base, marker, extra)
        val joined = gap.edit(InkEdit.Join, p(108, 21), p(100, 20))
        assertSame(marker, joined[0])
        assertEquals(extra.points + base.points.reversed(), joined[1].points)
        val ends = listOf(p(100, 20), p(108, 20))
        assertNull(InkEditor.edit(gap, InkEdit.Join, listOf(p(108, 20), p(50, 20)), 2f))
        assertNull(InkEditor.edit(drawing(base, extra.copy(color = -1)), InkEdit.Join, ends, 2f))
        assertNull(InkEditor.edit(gap, InkEdit.Join, listOf(p(108, 20), p(108, 20)), 2f))
        assertNull(InkEditor.edit(drawing(base), InkEdit.Join, base.points, 2f))
    }

    @Test fun sparseWidthCorrectionOnlySplitsTheNeighborhoodAndRetracingDoesNotCompound() {
        val distant = drawing(line(p(0, 20), p(30000, 20)))
        val touch = distant.edit(InkEdit.Widen, p(17001, 20), radius = .5f).single()
        assertTrue(touch.points.size in 3..99)
        val wide = grid.edit(InkEdit.Widen, p(50, 0), p(50, 40), p(50, 0))
        assertSame(left, wide[1])
        assertSame(right, wide[2])
        val center = wide.first().points.single { it.x == 50f }
        assertEquals(3.75f, center.width)
        assertEquals(.75f, center.pressure)
        for (point in wide.first().points) {
            if (abs(point.x - 50f) > 2f) assertEquals(2f + .02f * point.x, point.width, .001f)
        }
        val narrow = InkDrawing(wide).edit(InkEdit.Narrow, p(50, 20))
        assertEquals(3f, narrow.first().points.single { it.x == 50f }.width, .001f)
        assertNull(InkEditor.edit(drawing(line(p(1, 1, .1f))), InkEdit.Narrow, listOf(p(1, 1)), 2f))
        assertNull(InkEditor.edit(drawing(line(p(1, 1, 2048f))), InkEdit.Widen, listOf(p(1, 1)), 2f))
    }

    @Test fun geometryOnlyEraserSplitsPlainLinesAndLeavesMissesAlone() {
        val result = grid.edit(InkEdit.Erase, p(50, 0), p(50, 40), radius = 5f)
        assertEquals(4, result.size)
        assertEquals(45f, result[0].points.last().x, .01f)
        assertEquals(55f, result[1].points.first().x, .01f)
        assertSame(left, result[2])
        assertSame(right, result[3])
        assertNull(InkEditor.edit(grid, InkEdit.Erase, listOf(p(70, 41)), 1f))
        assertTrue(drawing(line(p(22, 3))).edit(InkEdit.Erase, p(22, 3)).isEmpty())
    }

    @Test fun longDiagonalDoesNotRequestUntouchedRoundStrokesFromTheRenderer() {
        val dots = InkDrawing(List(5000) { line(p(0, 1024)) })
        val path = listOf(p(0, 0), p(1024, 1024))
        assertNull(InkEditor.edit(dots, InkEdit.Erase, path, 5f, rasterize = { error("unrelated stroke") }))
    }

    @Test fun splitCollectsBothSidesOfASparseSelectionAtTheSameBoundary() {
        val work = InkWork(grid, null)
        val selected = mutableListOf<InkSpan>()
        val kept = work.outsideSpans(base, InkBox(25.0, 0.0, 75.0, 40.0), selected) { _, _ -> 255 }
        val piece = work.survivors(base, selected).single()
        val tails = work.survivors(base, kept)
        assertEquals(25f, piece.points.first().x, .01f)
        assertEquals(75f, piece.points.last().x, .01f)
        assertEquals(piece.points.first(), tails.first().points.last())
        assertEquals(piece.points.last(), tails.last().points.first())
    }

    @Test fun invalidOrExcessiveGeometryCannotPartiallyEditTheOriginal() {
        val encoded = InkCodec.encode(grid)
        for (radius in listOf(Float.NaN, 0f, Float.POSITIVE_INFINITY, 10001f)) {
            assertFailsWith<IllegalArgumentException> { InkEditor.edit(grid, InkEdit.Trim, listOf(p(5, 20)), radius) }
        }
        val sample = p(50, 20)
        for (path in listOf(
            emptyList(), List(InkEditor.MAX_SAMPLES + 1) { sample },
            listOf(sample.copy(x = Float.NaN)), listOf(sample.copy(pressure = 1.1f)),
        )) assertFailsWith<IllegalArgumentException> { InkEditor.edit(grid, InkEdit.Trim, path, 2f) }
        val long = line(p(-1_000_000, 1), p(1_000_000, 1))
        assertFailsWith<IllegalArgumentException> { InkEditor.edit(drawing(long), InkEdit.Widen, long.points, .05f) }
        val full = InkDrawing(List(InkCodec.MAX_STROKES - 3) { line(p(0, 0)) } + grid.strokes)
        assertFailsWith<IllegalArgumentException> { InkEditor.edit(full, InkEdit.Trim, listOf(sample), 2f) }
        assertContentEquals(encoded, InkCodec.encode(grid))
    }
}
