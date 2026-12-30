// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.document.ink.InkCodec
import com.reverie.paint.document.ink.InkDrawing
import com.reverie.paint.document.ink.InkEdit
import com.reverie.paint.document.ink.InkEditor
import com.reverie.paint.document.ink.InkPatch
import com.reverie.paint.document.ink.InkPoint
import com.reverie.paint.document.ink.InkRegion
import com.reverie.paint.document.ink.InkStroke
import java.util.Collections
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopInkRendererTest {
    private val red = 0x80ff0000.toInt()
    private val blue = 0x800000ff.toInt()
    private fun dot(x: Float, y: Float, color: Int = red) = InkStroke(color, listOf(InkPoint(x, y, 8f)))
    private fun drawing(vararg lines: InkStroke) = InkDrawing(lines.toList())

    @Test
    fun capsJointsAndSelfCrossingsShareOneCoveragePerStroke() {
        val renderer = DesktopInkRenderer(100, 100)
        val line = InkStroke(red, listOf(
            InkPoint(10.5f, 10.5f, 6f), InkPoint(90.5f, 90.5f, 6f),
            InkPoint(90.5f, 10.5f, 6f), InkPoint(10.5f, 90.5f, 6f),
        ))
        val pixels = renderer.render(drawing(line))
        assertEquals(red, pixels[50 * 100 + 50])
        assertEquals(red, pixels[90 * 100 + 90])
        assertEquals(red, pixels[10 * 100 + 8])
        assertEquals(0, pixels[10 * 100 + 6])
        assertTrue(pixels.all { it ushr 24 <= 128 })
        assertTrue(pixels.any { it ushr 24 in 1..127 })
        val two = renderer.render(drawing(line, line.copy(color = blue)))
        assertEquals(0xc05500aa.toInt(), two[50 * 100 + 50])
    }

    @Test
    fun taperAndRepeatedPositionsRemainContinuousAcrossTileEdges() {
        val renderer = DesktopInkRenderer(263, 131)
        val line = InkStroke(0x55123456, listOf(
            InkPoint(10f, 64f, 2f), InkPoint(245f, 64f, 22f), InkPoint(245f, 64f, 24f),
        ))
        val pixels = renderer.render(drawing(line))
        for (x in 10..255) assertEquals(line.color, pixels[64 * 263 + x])
        assertEquals(0, pixels[68 * 263 + 20])
        assertEquals(line.color, pixels[68 * 263 + 200])
        assertTrue(pixels[75 * 263 + 245] ushr 24 > 0)
        assertEquals(0x123456, pixels[75 * 263 + 245] and 0xffffff)
        assertEquals(0, pixels[76 * 263 + 245])
        val stamps = renderer.rasterize(line)
        assertEquals(3, stamps.size)
        assertContentEquals(pixels, renderer.render(drawing(line.copy(patches = stamps))))
    }

    @Test
    fun impressionsOverrideCenterlineAndClipNegativeAndPartialTileOrigins() {
        val renderer = DesktopInkRenderer(129, 129)
        val partial = InkPatch.fromArgb(-1, -1, 2, 2, intArrayOf(-1, -1, -1, 0x01020304))
        val first = InkPatch.fromArgb(127, 127, 3, 3, IntArray(9) { red })
        val second = InkPatch.fromArgb(128, 127, 1, 2, intArrayOf(blue, 0x00112233))
        val line = dot(60f, 60f, 0).copy(patches = listOf(first, second, partial))
        val pixels = renderer.render(drawing(line))
        assertEquals(0x01020304, pixels[0])
        assertEquals(red, pixels[127 * 129 + 127])
        assertEquals(0xc05500aa.toInt(), pixels[127 * 129 + 128])
        assertEquals(red, pixels.last())
        assertEquals(5, pixels.count { it != 0 })
        assertContentEquals(pixels, renderer.render(drawing(line.copy(color = -1))))
        val captured = renderer.rasterize(line)
        assertTrue(captured.all { it.x >= 0 && it.y >= 0 && it.x + it.width <= 129 && it.y + it.height <= 129 })
        assertContentEquals(pixels, renderer.render(drawing(line.copy(patches = captured))))
    }

    @Test
    fun editorCapturesPlainInkForASelectedEraseAndTexturedJoin() {
        val renderer = DesktopInkRenderer(256, 24)
        fun point(x: Float) = InkPoint(x, 12f, 8f)
        fun line(a: Float, b: Float) = InkStroke(red, listOf(point(a), point(b)))
        val before = drawing(line(8f, 246f))
        val erased = requireNotNull(InkEditor.edit(
            before, InkEdit.Erase, listOf(point(128f)), 8f, renderer::rasterize,
        ) { x, _ -> if (x >= 128) 255 else 0 })
        val pixels = renderer.render(before)
        renderer.update(before, erased, pixels)
        assertEquals(red, pixels[12 * 256 + 127])
        assertEquals(0, pixels[12 * 256 + 128])
        assertEquals(red, pixels[12 * 256 + 140])
        assertContentEquals(pixels, renderer.render(InkCodec.decode(InkCodec.encode(erased))))

        val left = line(8f, 111f)
        val gap = drawing(left.copy(patches = renderer.rasterize(left)), line(142f, 246f))
        val joined = requireNotNull(InkEditor.edit(
            gap, InkEdit.Join, listOf(point(111f), point(142f)), 2f, renderer::rasterize,
        ))
        val connected = renderer.render(joined)
        for (x in 8..245) assertEquals(red, connected[12 * 256 + x])
    }

    @Test
    fun sparseDiagonalAndOutOfCanvasGeometryNeverRequireAWholeCaptureBuffer() {
        val renderer = DesktopInkRenderer(8192, 8192)
        assertEquals(emptyList(), renderer.rasterize(dot(-1_000_000f, 1_000_000f)))
        assertEquals(emptyList(), renderer.rasterize(dot(3f, 5f, 0)))
        val far = InkStroke(red, listOf(
            InkPoint(-1_000_000f, -1_000_000f, 5f), InkPoint(1_000_000f, 1_000_000f, 5f),
        ))
        val stamps = renderer.rasterize(far)
        assertTrue(stamps.size in 64..192)
        assertTrue(stamps.all { it.width in 1..128 && it.height in 1..128 })
        assertTrue(stamps.any { it.x == 0 && it.y == 0 })
        assertTrue(stamps.any { it.x + it.width == 8192 && it.y + it.height == 8192 })
        assertFailsWith<IllegalArgumentException> { renderer.rasterizeFull(far) }
    }

    @Test
    fun cuttingAPlainStrokeRetainsBothOffCanvasEnds() {
        val renderer = DesktopInkRenderer(128, 24)
        val line = InkStroke(red, listOf(InkPoint(-5200.5f, 10f, 6f), InkPoint(5010f, 10f, 6f)))
        val before = drawing(line)
        val cut = requireNotNull(InkRegion.split(
            before, 40, 0, 34, 24, ByteArray(34 * 24) { -1 }, renderer::rasterizeFull,
        ))
        val remainder = InkCodec.decode(InkCodec.encode(cut.outside))
        val stamps = remainder.strokes.flatMap { it.patches }
        assertTrue(stamps.any { it.x < -5200 })
        assertTrue(stamps.any { it.x + it.width > 5010 })
        val merged = before.withStrokes(remainder.strokes + cut.inside.strokes)
        assertContentEquals(renderer.render(before), renderer.render(merged))
        assertEquals(0, renderer.render(remainder)[10 * 128 + 40])
        val negative = dot(-20f, -50f)
        assertTrue(renderer.rasterize(negative).isEmpty())
        val patch = renderer.rasterizeFull(negative).single()
        assertEquals(-24, patch.x)
        assertEquals(-54, patch.y)
    }

    @Test
    fun completeCaptureUsesTheNativeAlignedTileBudget() {
        val renderer = DesktopInkRenderer(1, 1)
        fun extent(y: Float) = InkStroke(0, listOf(InkPoint(3f, 3f, 1f), InkPoint(16380f, y, 1f)))
        assertTrue(renderer.rasterizeFull(extent(8190f)).isEmpty())
        assertFailsWith<IllegalArgumentException> { renderer.rasterizeFull(extent(8192f)) }
    }

    @Test
    fun updatePreservesUnrelatedStoredPixelsAndRevealsUnderlyingInk() {
        val renderer = DesktopInkRenderer(300, 30)
        val bottom = dot(15f, 15f)
        val lifted = dot(15f, 15f, blue)
        val shared = dot(150f, 15f)
        val removed = dot(280f, 15f)
        val before = drawing(bottom, lifted, shared, removed)
        val after = drawing(bottom, shared, dot(296f, 15f, blue))
        val projection = renderer.render(before)
        val exact = renderer.render(after)
        for (i in listOf(0, 15 * 300 + 50, 15 * 300 + 150, 15 * 300 + 260)) {
            projection[i] = 0x01020304
            exact[i] = 0x01020304
        }
        renderer.update(before, after, projection)
        assertContentEquals(exact, projection)
        renderer.update(after, after, projection)
        assertContentEquals(exact, projection)
    }

    @Test
    fun reorderingSplittingAndRemovingStrokesMatchFullReprojection() {
        val renderer = DesktopInkRenderer(179, 135)
        val random = Random(92)
        val all = List(12) { i ->
            val line = InkStroke(if (i % 2 == 0) red else blue, List(4) {
                InkPoint(random.nextFloat() * 200, random.nextFloat() * 150, 1f + random.nextFloat() * 15f)
            })
            if (i % 3 == 0) line.copy(patches = renderer.rasterize(line)) else line
        }
        var drawing = InkDrawing(all)
        val projection = renderer.render(drawing)
        for (next in listOf(
            all.reversed(), all.take(7) + all[2] + all[7], all.take(3), listOf(all[0]), emptyList(),
        )) {
            val updated = drawing.withStrokes(next)
            renderer.update(drawing, updated, projection)
            assertContentEquals(renderer.render(updated), projection)
            drawing = updated
        }
    }

    @Test
    fun invalidGeometryAndExcessivePathWorkFailBeforeTouchingProjection() {
        assertFailsWith<IllegalArgumentException> { DesktopInkRenderer(0, 2) }
        assertFailsWith<IllegalArgumentException> { DesktopInkRenderer(2, Int.MAX_VALUE) }
        val renderer = DesktopInkRenderer(8, 8)
        val base = dot(2f, 2f)
        val projection = IntArray(64) { red }
        val zigzag = listOf(InkPoint(-1000f, 2f, 4f), InkPoint(1000f, 3f, 4f))
        val dense = object : AbstractList<InkPoint>() {
            override val size = InkCodec.MAX_POINTS
            override fun get(index: Int) = zigzag[index % 2]
        }
        for (bad in listOf(
            drawing(base.copy(points = emptyList())), drawing(dot(Float.NaN, 3f)),
            drawing(base.copy(points = listOf(InkPoint(0f, 1f, Float.POSITIVE_INFINITY)))),
            InkDrawing(Collections.nCopies(InkCodec.MAX_STROKES + 1, base)),
            drawing(base.copy(points = dense)),
        )) {
            assertFailsWith<IllegalArgumentException> { renderer.update(drawing(base), bad, projection) }
            assertTrue(projection.all { it == red })
        }
        assertFailsWith<IllegalArgumentException> { renderer.update(drawing(), drawing(), IntArray(63)) }
    }
}
