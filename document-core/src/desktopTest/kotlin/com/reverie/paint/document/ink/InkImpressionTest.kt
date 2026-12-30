// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InkImpressionTest {
    private val color = 0x80336699.toInt()
    private val paint = 0xa0225577.toInt()
    private fun p(x: Int, y: Int, width: Float = 10f) = InkPoint(x.toFloat(), y.toFloat(), width)
    private fun tile(x: Int, y: Int, w: Int, h: Int, pixels: IntArray = IntArray(w * h) { paint }) =
        InkPatch.fromArgb(x, y, w, h, pixels)

    private val texture = tile(0, 15, 100, 10, IntArray(1000) { ((100 + it % 100) shl 24) or 0x00123456 })
    private val line = InkStroke(color, listOf(p(0, 20), p(100, 20)), listOf(texture))
    private val wide = InkStroke(color, listOf(p(10, 40, 20f), p(310, 40, 20f)),
        listOf(tile(10, 30, 100, 20), tile(110, 30, 100, 20), tile(210, 30, 100, 20)),
    )
    private val xLine = InkStroke(color, listOf(p(25, 0), p(25, 50)))
    private val yLine = InkStroke(color, listOf(p(75, 0), p(75, 50)))

    private fun InkStroke.pixel(x: Int, y: Int): Int {
        val tile = patches.singleOrNull { x in it.x until it.x + it.width && y in it.y until it.y + it.height }
            ?: return 0
        return tile.argb()[(y - tile.y) * tile.width + x - tile.x]
    }

    private fun InkDrawing.saved() = InkCodec.decode(InkCodec.encode(this))

    private fun textured(): InkDrawing {
        val palette = ByteBuffer.allocate(28).apply {
            putInt(1).putInt(4).putInt(0x1234abcd) // One opaque preset.
            putInt(1).putInt(0).putInt(367).putFloat(10f) // Index, seed and brush size.
        }.array()
        val ink = line.copy(points = line.points.map { it.copy(pressure = .75f, brushId = 1) })
        return InkDrawing(listOf(ink, xLine, yLine), palette, 1).saved()
    }

    @Test fun trimPartitionsOriginalImpressionAndDoesNotRestartTheBrushAtACut() {
        val original = textured()
        val result = assertNotNull(InkEditor.edit(original, InkEdit.Trim, listOf(p(50, 20)), 2f))
        assertSame(original.strokes[1], result.strokes[2])
        val cut = result.saved()
        val a = cut.strokes[0]
        val b = cut.strokes[1]
        assertEquals(1, a.points.last().brushId)
        assertEquals(.75f, b.points.first().pressure)
        assertEquals(10f, cut.brushSize(1))
        assertEquals(25, a.patches.single().width)
        assertEquals(75, b.patches.single().x)
        for (x in 0 until 25) assertEquals(line.pixel(x, 20), a.pixel(x, 20))
        for (x in 75 until 100) assertEquals(line.pixel(x, 20), b.pixel(x, 20))
        assertEquals(0, a.pixel(25, 20))
        assertEquals(0, b.pixel(74, 20))
        val encoded = InkCodec.encode(cut)
        assertFailsWith<IllegalArgumentException> {
            InkEditor.edit(cut, InkEdit.Join, listOf(p(25, 20), p(75, 20)), 2f, { error("unknown brush") })
        }
        assertContentEquals(encoded, InkCodec.encode(cut))
    }

    @Test fun ordinaryJoinOnlyFillsTheGapAndPreservesTranslucentEndCaps() {
        val cut = assertNotNull(InkEditor.edit(InkDrawing(listOf(line, xLine, yLine)), InkEdit.Trim,
            listOf(p(50, 20)), 2f))
        var calls = 0
        val joined = assertNotNull(InkEditor.edit(cut, InkEdit.Join, listOf(p(25, 20), p(75, 20)), 2f, {
            assertEquals(listOf(p(25, 20), p(75, 20)), it.points)
            calls++
            listOf(tile(20, 15, 60, 10, IntArray(600) { -1 }))
        })).saved()
        assertEquals(1, calls)
        assertEquals(3, joined.strokes.size)
        val stroke = joined.strokes.first()
        assertEquals(line.pixel(24, 20), stroke.pixel(24, 20))
        assertEquals(-1, stroke.pixel(25, 20))
        assertEquals(-1, stroke.pixel(74, 20))
        assertEquals(line.pixel(75, 20), stroke.pixel(75, 20))
    }

    @Test fun widthUsesContinuousTextureAndRetainsPressureAndOriginalPixelsAwayFromTheGesture() {
        val source = textured()
        val original = InkCodec.encode(source)
        val path = listOf(p(50, 20))
        val wider = assertNotNull(InkEditor.edit(source, InkEdit.Widen, path, 20f)).saved().strokes[0]
        val thinner = assertNotNull(InkEditor.edit(source, InkEdit.Narrow, path, 20f)).saved().strokes[0]
        assertTrue(wider.points.all { it.pressure == .75f && it.brushId == 1 })
        assertTrue(wider.pixel(50, 14) ushr 24 > 130)
        assertTrue(thinner.pixel(50, 15) ushr 24 < 15)
        assertEquals(0, thinner.pixel(50, 14))
        assertEquals(line.pixel(50, 16), thinner.pixel(50, 16))
        for (x in 0 until 25) assertEquals(line.pixel(x, 15), wider.pixel(x, 15))
        assertContentEquals(original, InkCodec.encode(source))
    }

    @Test fun scalingAcrossATileBoundaryDoesNotIntroduceAnAlphaSeam() {
        val tiled = InkStroke(
            color, listOf(p(128, 0), p(128, 100)), listOf(tile(123, 0, 5, 100), tile(128, 0, 5, 100)),
        )
        val path = listOf(p(128, 50))
        for (edit in listOf(InkEdit.Widen, InkEdit.Narrow)) {
            val after = assertNotNull(InkEditor.edit(InkDrawing(listOf(tiled)), edit, path, 20f)).saved()
            for (x in 126..129) assertEquals(paint, after.strokes.single().pixel(x, 50))
        }
    }

    @Test fun eraserSplitsTheAxisAndPreservesEveryUnselectedPixel() {
        val source = InkDrawing(listOf(wide, line))
        val path = listOf(p(128, 0), p(128, 80))
        val cut = assertNotNull(InkEditor.edit(source, InkEdit.Erase, path, 3f, coverage = { _, y ->
            when {
                y < 40 -> 255
                y == 40 -> 128
                else -> 0
            }
        }))
        assertEquals(3, cut.strokes.size)
        assertSame(line, cut.strokes.last())
        assertSame(wide.patches[0], cut.strokes[0].patches[0])
        assertSame(wide.patches[2], cut.strokes[1].patches.last())
        val parts = cut.saved().strokes
        assertEquals(0, parts[0].pixel(127, 33))
        assertEquals(0, parts[1].pixel(128, 33))
        assertEquals(0x50225577, parts[1].pixel(128, 40))
        for (x in 110 until 210) {
            val outside = parts[0].pixel(x, 41) or parts[1].pixel(x, 41)
            assertEquals(paint, outside)
        }
        assertNull(InkEditor.edit(source, InkEdit.Erase, path, 3f, coverage = { _, _ -> 0 }))
        assertFailsWith<IllegalArgumentException> {
            InkEditor.edit(source, InkEdit.Erase, path, 3f, coverage = { _, _ -> 256 })
        }
    }

    @Test fun erasingOnlyTheCenterlineLeavesBothTexturedRimsIntact() {
        val source = InkDrawing(listOf(wide))
        val path = listOf(p(0, 40), p(320, 40))
        val remaining = assertNotNull(InkEditor.edit(source, InkEdit.Erase, path, 3f)).saved().strokes.single()
        assertEquals(0, remaining.pixel(128, 40))
        assertEquals(paint, remaining.pixel(128, 33))
        assertEquals(paint, remaining.pixel(128, 47))
    }

    @Test fun aPlainStrokeAcquiresAnImpressionOnlyWhenPixelsAreActuallyErased() {
        val plain = line.copy(patches = emptyList())
        val source = InkDrawing(listOf(plain))
        val path = listOf(p(50, 20))
        val capture = { stroke: InkStroke ->
            assertSame(plain, stroke)
            line.patches
        }
        assertNull(InkEditor.edit(source, InkEdit.Erase, path, 2f, capture) { _, _ -> 0 })
        assertNull(InkEditor.edit(source, InkEdit.Erase, path, 2f, { emptyList() }))
        val result = assertNotNull(InkEditor.edit(source, InkEdit.Erase, path, 2f, capture)).saved()
        assertEquals(2, result.strokes.size)
        assertEquals(0, result.strokes[1].pixel(50, 20))
        assertEquals(line.pixel(75, 20), result.strokes[1].pixel(75, 20))
        assertTrue(plain.patches.isEmpty())
        assertFailsWith<IllegalArgumentException> {
            InkEditor.edit(source, InkEdit.Erase, path, 2f, coverage = { _, _ -> 255 })
        }
    }

    @Test fun widthCanCorrectADenselySampledPathOnATileEdgeWithinTheWorkBudget() {
        val points = List(16384) { InkPoint(it / 16f, 128f, 12f) }
        val source = InkStroke(color, points, List(8) { tile(it * 128, 122, 128, 12) })
        val drawing = InkDrawing(listOf(source))
        val wider = assertNotNull(InkEditor.edit(drawing, InkEdit.Widen, listOf(p(512, 128)), 20f))
        val result = wider.saved().strokes.single()
        assertEquals(15f, result.points[8192].width)
        assertEquals(paint, result.pixel(512, 127))
        assertEquals(paint, result.pixel(512, 128))
        assertEquals(paint, result.pixel(512, 121))
        assertEquals(0, result.pixel(300, 121))
    }

    @Test fun sharedTileCropIgnoresPaddingAndRetainsTheDocumentOrigin() {
        val buffer = IntArray(36) { -1 }
        for (y in 1..4) for (x in 1..4) buffer[y * 6 + x] = 0x00010203
        assertNull(cropInkPatch(20, -10, 4, 4, buffer, stride = 6, offset = 7))
        buffer[2 * 6 + 2] = paint
        buffer[3 * 6 + 3] = color
        val crop = assertNotNull(cropInkPatch(20, -10, 4, 4, buffer, stride = 6, offset = 7))
        buffer.fill(0)
        assertEquals(21, crop.x)
        assertEquals(-9, crop.y)
        assertEquals(2, crop.width)
        assertEquals(2, crop.height)
        assertContentEquals(intArrayOf(paint, 0x00010203, 0x00010203, color), crop.argb())
        buffer[0] = paint
        assertEquals(tile(2, 3, 1, 1), cropInkPatch(2, 3, 1, 1, buffer))
        assertFailsWith<IllegalArgumentException> { cropInkPatch(0, 0, 3, 2, buffer, stride = Int.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { cropInkPatch(0, 0, 3, 2, buffer, stride = 2) }
        assertFailsWith<IllegalArgumentException> { cropInkPatch(0, 0, 3, 2, buffer, offset = 31) }
    }

    @Test fun capturedAndDisplayedInkShareStraightAlphaCompositing() {
        val red = 0x80ff0000.toInt()
        val blue = 0x800000ff.toInt()
        assertEquals(0xc0aa0055.toInt(), inkOver(red, blue))
        assertEquals(blue, inkOver(0x00001234, blue))
        assertEquals(red, inkOver(red, 0))
        assertEquals(-1, inkOver(-1, red))
    }

    @Test fun aNegativeOriginCanBeErasedWithoutAffectingTheOtherSideOfZero() {
        val tile = tile(-10, -10, 20, 20)
        val line = InkStroke(color, listOf(p(-10, -5), p(10, -5)), listOf(tile))
        val drawing = InkDrawing(listOf(line))
        val cut = assertNotNull(InkEditor.edit(drawing, InkEdit.Erase, listOf(p(-6, -5)), 3f))
        assertEquals(0, cut.strokes.sumOf { it.pixel(-6, -5) ushr 24 })
        assertEquals(paint, cut.strokes.last().pixel(0, -5))
    }
}
