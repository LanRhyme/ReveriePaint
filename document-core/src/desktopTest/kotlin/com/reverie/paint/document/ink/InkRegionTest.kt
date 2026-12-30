// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import java.nio.ByteBuffer
import java.util.Collections
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InkRegionTest {
    private val paint = 0xa0225577.toInt()
    private val captured: (InkStroke) -> List<InkPatch> = { error("Do not rerasterize stored impressions") }
    private fun point(x: Int, y: Int) = InkPoint(x.toFloat(), y.toFloat(), 20f)

    private fun split(source: InkDrawing, x: Int, y: Int, w: Int, h: Int, data: ByteArray = ByteArray(w * h) { -1 }) =
        assertNotNull(InkRegion.split(source, x, y, w, h, data, captured))

    // The textured stroke from checkRegionEdits in tests/native/vector_ink_test.cpp.
    private fun textured(): InkDrawing {
        val palette = ByteBuffer.allocate(27).apply {
            putInt(1).putInt(3).put("tip".encodeToByteArray())
            putInt(1).putInt(0).putInt(3).putFloat(20f)
        }.array()
        val points = listOf(
            point(10, 40).copy(pressure = .5f, brushId = 1),
            point(310, 40).copy(elapsedMs = 100f, brushId = 1),
        )
        val patches = List(3) { InkPatch.fromArgb(10 + it * 100, 30, 100, 20, IntArray(2000) { paint }) }
        return InkDrawing(listOf(InkStroke(0xff225577.toInt(), points, patches)), palette, 1).reopened()
    }

    private fun InkDrawing.reopened() = InkCodec.decode(InkCodec.encode(this))

    private fun InkDrawing.pixels(x: Int, y: Int, w: Int, h: Int): IntArray {
        val result = IntArray(w * h)
        for (line in strokes) for (tile in line.patches) {
            val data = tile.argb()
            for (i in data.indices) {
                val col = tile.x + i % tile.width - x
                val row = tile.y + i / tile.width - y
                if (col !in 0 until w || row !in 0 until h) continue
                val j = row * w + col
                result[j] = inkOver(data[i], result[j])
            }
        }
        return result
    }

    @Test
    fun rectangularCutInterpolatesSparseSamplesAndPreservesOriginalBrushTable() {
        val source = textured()
        val original = InkCodec.encode(source)
        val cut = split(source, 80, 20, 140, 40)
        val part = cut.inside.reopened().strokes.single()
        assertEquals(80f, part.points.first().x, .01f)
        assertEquals(220f, part.points.last().x, .01f)
        assertEquals(.5f + 70f / 600f, part.points.first().pressure, .001f)
        assertEquals(70f, part.points.last().elapsedMs, .01f)
        assertTrue(part.points.all { it.brushId == 1 })
        assertEquals(20f, cut.inside.brushSize(1))
        val remaining = cut.outside.reopened()
        assertEquals(2, remaining.strokes.size)
        assertEquals(80f, remaining.strokes.first().points.last().x, .01f)
        assertEquals(220f, remaining.strokes.last().points.first().x, .01f)
        for (drawing in listOf(cut.inside, remaining)) {
            assertContentEquals(original.copyOfRange(8, 35), InkCodec.encode(drawing).copyOfRange(8, 35))
        }
        val inside = cut.inside.pixels(10, 30, 300, 20)
        val outside = remaining.pixels(10, 30, 300, 20)
        for (i in inside.indices) {
            val picked = i % 300 in 70 until 210
            assertEquals(if (picked) paint else 0, inside[i])
            assertEquals(if (picked) 0 else paint, outside[i])
        }
        assertContentEquals(original, InkCodec.encode(source))
    }

    @Test
    fun untouchedOrderedStrokesAndUnmodifiedInkBlocksAreShared() {
        val source = textured()
        val line = source.strokes.single()
        val marker = InkStroke(-1, listOf(point(-55, -80)))
        val behind = line.copy(patches = listOf(line.patches.first()))
        val scene = source.withStrokes(listOf(marker, line, behind))
        val cut = split(scene, 110, 20, 100, 40)
        assertSame(line.patches[1], cut.inside.strokes.single().patches.single())
        assertSame(marker, cut.outside.strokes.first())
        assertSame(behind, cut.outside.strokes.last())
        val full = split(source, 0, 0, 400, 80)
        assertSame(line, full.inside.strokes.single())
        assertTrue(full.outside.strokes.isEmpty())
    }

    @Test
    fun cuttingOnlyTheCenterOrOuterRimDoesNotLoseTheRestOfAWideStroke() {
        val source = textured()
        val cut = split(source, 0, 37, 320, 6)
        val pixels = cut.outside.reopened().pixels(128, 30, 1, 20)
        assertEquals(paint, pixels[3])
        assertEquals(0, pixels[10])
        assertEquals(paint, pixels[17])
        val rim = split(source, 110, 30, 50, 2)
        val stroke = rim.inside.reopened().strokes.single()
        assertTrue(stroke.points.all { it.y in 30f..32f && it.brushId == 1 && it.width <= 2f })
        assertEquals(paint, rim.inside.pixels(135, 30, 1, 1).single())
        assertEquals(paint, rim.outside.pixels(135, 40, 1, 1).single())
    }

    @Test
    fun plainLoopCapturesOnlyOnceAndKeepsOneArcAcrossTheClosedSeam() {
        val line = InkStroke(paint, listOf(point(0, 0), point(8, 0), point(8, 8), point(0, 8), point(0, 0)))
        val shape = IntArray(81) { if (it / 9 in 1..7 && it % 9 in 1..7) 0 else paint }
        var calls = 0
        val cut = assertNotNull(InkRegion.split(InkDrawing(listOf(line)), 3, 0, 3, 1, ByteArray(3) { -1 }) {
            assertSame(line, it)
            calls++
            listOf(InkPatch.fromArgb(0, 0, 9, 9, shape))
        })
        assertEquals(1, calls)
        val outer = cut.outside.strokes.single()
        assertEquals(6f, outer.points.first().x, .01f)
        assertEquals(3f, outer.points.last().x, .01f)
        assertEquals(1, outer.points.count { it.x == 0f && it.y == 0f })
        assertEquals(3, cut.inside.pixels(0, 0, 9, 9).count { it == paint })
        assertTrue(line.patches.isEmpty())
    }

    @Test
    fun everySourceAlphaAndFeatherValueSplitExactlyOnce() {
        val tiles = List(4) { k ->
            val x = k % 2 * 128
            val y = k / 2 * 128
            InkPatch.fromArgb(x, y, 128, 128, IntArray(128 * 128) { ((y + it / 128) shl 24) or 0x225577 })
        }
        val source = InkDrawing(listOf(InkStroke(paint, listOf(point(128, 128)), tiles)))
        val cut = split(source, 0, 0, 256, 256, ByteArray(256 * 256) { it.toByte() })
        val picked = cut.inside.reopened().pixels(0, 0, 256, 256)
        val kept = cut.outside.reopened().pixels(0, 0, 256, 256)
        fun color(a: Int) = if (a == 0) 0 else (a shl 24) or 0x225577
        for (i in picked.indices) {
            val alpha = i / 256
            val part = (alpha * (i % 256) + 127) / 255
            assertEquals(color(part), picked[i])
            assertEquals(color(alpha - part), kept[i])
        }
    }

    @Test
    fun disjointRandomMaskIslandsPreserveEveryPixelOnBothSidesOfZero() {
        val random = Random(399)
        val line = InkStroke(paint, listOf(point(-18, -7), point(17, -7)),
            listOf(InkPatch.fromArgb(-18, -7, 36, 1, IntArray(36) { paint })))
        repeat(36) {
            val mask = random.nextBytes(24)
            val cut = split(InkDrawing(listOf(line)), -12, -7, 24, 1, mask)
            val inside = cut.inside.pixels(-18, -7, 36, 1)
            val outside = cut.outside.pixels(-18, -7, 36, 1)
            for (i in inside.indices) {
                val alpha = if (i in 6 until 30) mask[i - 6].toInt() and 255 else 0
                val selected = (160 * alpha + 127) / 255
                assertEquals(selected, inside[i] ushr 24)
                assertEquals(160 - selected, outside[i] ushr 24)
            }
        }
    }

    @Test
    fun invisibleOrRoundedAwayCoverageReturnsNullAndBadInputNeverChangesTheOriginal() {
        val plain = InkStroke(paint, listOf(point(0, 0)))
        val original = InkDrawing(listOf(plain))
        val encoded = InkCodec.encode(original)
        assertNull(InkRegion.split(original, 0, 0, 1, 1, byteArrayOf(0), captured))
        assertNull(InkRegion.split(original, -200, -80, 1, 1, byteArrayOf(-1), captured))
        val tiny = InkPatch.fromArgb(0, 0, 2, 1, intArrayOf(0x01020304, 0x00112233))
        assertNull(InkRegion.split(original, 0, 0, 2, 1, byteArrayOf(127, -1)) { listOf(tiny) })
        fun reject(x: Int, w: Int, h: Int, data: ByteArray) {
            assertFailsWith<IllegalArgumentException> { InkRegion.split(original, x, 0, w, h, data, captured) }
        }
        reject(0, 0, 1, byteArrayOf())
        reject(0, 1, 2, byteArrayOf(1))
        reject(Int.MAX_VALUE, 1, 1, byteArrayOf(-1))
        reject(0, Int.MAX_VALUE, Int.MAX_VALUE, byteArrayOf(1))
        assertFailsWith<IllegalArgumentException> {
            InkRegion.split(original, 0, 0, 1, 1, byteArrayOf(-1)) {
                Collections.nCopies(InkCodec.MAX_PATCHES + 1, tiny)
            }
        }
        val textured = textured()
        val full = Collections.nCopies(InkCodec.MAX_STROKES - 1, plain) + textured.strokes
        assertFailsWith<IllegalArgumentException> { split(textured.withStrokes(full), 80, 30, 5, 15) }
        assertContentEquals(encoded, InkCodec.encode(original))
    }
}
