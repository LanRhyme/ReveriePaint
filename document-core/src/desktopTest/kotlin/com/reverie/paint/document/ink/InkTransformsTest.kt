// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InkTransformsTest {
    // A non-square crop with RGB even under zero alpha and two distinct brushes on one line.
    private val pixels = intArrayOf(0x00112233, -1, 0x80112233.toInt(), 0x22ffffaa, 0x000000ff, 0xff00ff00.toInt())
    private val patch = InkPatch.fromArgb(1, 3, 3, 2, pixels)
    private val start = InkPoint(2.5f, 4.25f, 1.5f, .75f, -35f, 12f, 270f, 5f, 1)
    private val end = InkPoint(3f, 4f, 2.5f, .5f, 37f, -14f, 35f, 100f, 2)
    private val line = InkStroke(0x70605040, listOf(start, end), listOf(patch))
    private val palette = ByteBuffer.allocate(48).apply {
        putInt(2).putInt(4).putInt(0x11223344).putInt(4).putInt(0x55667700)
        putInt(2).putInt(0).putInt(Int.MIN_VALUE).putFloat(7.5f)
        putInt(1).putInt(-1).putFloat(14f)
    }.array()
    private val source = InkDrawing(listOf(line), palette, 2)

    private fun verify(
        mapped: InkDrawing, first: InkPoint, last: InkPoint, x: Int, y: Int, width: Int, vararg order: Int,
    ) {
        val saved = InkCodec.encode(mapped)
        assertContentEquals(palette, saved.copyOfRange(8, 8 + palette.size))
        val result = InkCodec.decode(saved).strokes.single()
        assertEquals(line.color, result.color)
        assertEquals(listOf(first, last), result.points)
        val tile = result.patches.single()
        assertEquals(listOf(x, y, width, pixels.size / width), listOf(tile.x, tile.y, tile.width, tile.height))
        assertContentEquals(IntArray(order.size) { pixels[order[it]] }, tile.argb())
    }

    @Test fun wholeCanvasMirrorsReflectPenOrientationAndUseTheFarPixelEdge() {
        verify(
            InkTransforms.flip(source, 9, 13, horizontal = true),
            start.copy(x = 6.5f, tiltX = 35f, rotation = 90f), end.copy(x = 6f, tiltX = -37f, rotation = -35f),
            5, 3, 3, 2, 1, 0, 5, 4, 3,
        )
        verify(
            InkTransforms.flip(source, 9, 13, horizontal = false),
            start.copy(y = 8.75f, tiltY = -12f, rotation = -90f), end.copy(y = 9f, tiltY = 14f, rotation = 145f),
            1, 8, 3, 3, 4, 5, 0, 1, 2,
        )
    }

    @Test fun layerBoundsDefineTheAxisWithoutClippingOutsidePixels() {
        verify(
            InkTransforms.flipInBounds(source, -6, 4, 7, 8, horizontal = true),
            start.copy(x = -7.5f, tiltX = 35f, rotation = 90f), end.copy(x = -8f, tiltX = -37f, rotation = -35f),
            -9, 3, 3, 2, 1, 0, 5, 4, 3,
        )
        verify(
            InkTransforms.flipInBounds(source, -6, 4, 7, 8, horizontal = false),
            start.copy(y = 11.75f, tiltY = -12f, rotation = -90f), end.copy(y = 12f, tiltY = 14f, rotation = 145f),
            1, 11, 3, 3, 4, 5, 0, 1, 2,
        )
    }

    @Test fun quarterTurnsTransposeCroppedPixelsWhileKeepingOriginalSensorSamples() {
        verify(
            InkTransforms.rotate(source, 9, 13, clockwise = true),
            start.copy(x = 8.75f, y = 2.5f), end.copy(x = 9f, y = 3f),
            8, 1, 2, 3, 0, 4, 1, 5, 2,
        )
        verify(
            InkTransforms.rotate(source, 9, 13, clockwise = false),
            start.copy(x = 4.25f, y = 6.5f), end.copy(x = 4f, y = 6f),
            3, 5, 2, 2, 5, 1, 4, 0, 3,
        )
    }

    @Test fun translationPreservesTheOriginalZlibStreamAndRetainsInkBeyondTheCanvas() {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { z ->
            val bytes = ByteBuffer.allocate(pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asIntBuffer().put(pixels)
            z.write(bytes.array())
        }
        val tile = InkPatch(1, 3, 3, 2, out.toByteArray())
        val original = source.withStrokes(listOf(line.copy(patches = listOf(tile))))
        assertSame(original, InkTransforms.translate(original, 0, 0))
        val moved = InkTransforms.translate(original, -27, 1000)
        verify(
            moved, start.copy(x = -24.5f, y = 1004.25f), end.copy(x = -24f, y = 1004f),
            -26, 1003, 3, 0, 1, 2, 3, 4, 5,
        )
        assertEquals(tile.withOrigin(-26, 1003), moved.strokes.single().patches.single())
        assertContentEquals(InkCodec.encode(original), InkCodec.encode(InkTransforms.translate(moved, 27, -1000)))
    }

    @Test fun inverseOperationsRecoverPlainStrokesAndMixedSizeTilesInPaintOrder() {
        val tiles = listOf(1 to 1, 1 to 128, 128 to 1, 128 to 128, 25 to 74).mapIndexed { i, (w, h) ->
            val random = Random(i)
            InkPatch.fromArgb(i * 128 - 60, -30, w, h, IntArray(w * h) { random.nextInt() })
        }
        val plain = InkStroke(0, listOf(InkPoint(-1.5f, 2.5f, 1f)))
        val textured = line.copy(points = listOf(start.copy(rotation = 60f), end), patches = tiles)
        val original = source.withStrokes(listOf(plain, textured))
        val bytes = InkCodec.encode(original)
        for (direction in listOf(true, false)) {
            val flipped = InkTransforms.flip(original, 635, 122, direction)
            assertContentEquals(bytes, InkCodec.encode(InkTransforms.flip(flipped, 635, 122, direction)))
            var rotated = original
            repeat(2) {
                rotated = InkTransforms.rotate(rotated, 635, 122, direction)
                rotated = InkTransforms.rotate(rotated, 122, 635, direction)
            }
            assertContentEquals(bytes, InkCodec.encode(rotated))
        }
        assertContentEquals(bytes, InkCodec.encode(original))
    }

    @Test fun invalidDimensionsPointsAndTileOriginsCannotPublishPartialChanges() {
        val empty = InkDrawing()
        assertSame(empty, InkTransforms.rotate(empty, 1, 1, true))
        assertFailsWith<IllegalArgumentException> { InkTransforms.flip(empty, 0, 1, true) }
        assertFailsWith<IllegalArgumentException> { InkTransforms.rotate(source, 1, -1, false) }
        assertFailsWith<IllegalArgumentException> { InkTransforms.flipInBounds(source, Int.MIN_VALUE, 0, 3, 1, true) }
        assertFailsWith<IllegalArgumentException> { InkTransforms.translate(source, 1_000_000, 0) }
        val outside = line.copy(patches = listOf(patch.withOrigin(1_000_000, -1_000_000)))
        val mixed = source.withStrokes(listOf(line, outside))
        assertFailsWith<IllegalArgumentException> { InkTransforms.translate(mixed, 1, 0) }
        assertFailsWith<IllegalArgumentException> { InkTransforms.rotate(mixed, 9, 13, true) }
        assertSame(line, mixed.strokes.first())
        assertContentEquals(pixels, patch.argb())
    }

    @Test fun aValidLayerCannotGrowPastTheCompressedLimitWhenMirrored() {
        // Reuse one immutable zlib stream so the test never materializes a 128 MiB buffer.
        val side = InkCodec.TILE_SIDE
        val random = Random(42)
        val strip = InkPatch.fromArgb(0, 0, 1, side, IntArray(side) { random.nextInt() })
        fun drawing(patches: List<InkPatch>) = source.withStrokes(listOf(line.copy(patches = patches)))
        val header = InkCodec.encodedSize(drawing(emptyList()))
        val cost = InkCodec.encodedSize(drawing(listOf(strip))) - header
        fun bands(reverse: Boolean) = InkPatch.fromArgb(0, 0, side, side, IntArray(side * side) { i ->
            val x = if (reverse) side - 1 - i % side else i % side
            Int.MIN_VALUE or (x * 5 + i / side)
        })
        val (small, large) = listOf(bands(false), bands(true)).sortedBy { it.compressedSize }
        val count = (InkCodec.MAX_BYTES - InkCodec.encodedSize(drawing(listOf(small)))) / cost
        val original = drawing(Collections.nCopies(count, strip) + small)
        val initial = InkCodec.encodedSize(original)
        assertTrue(initial + (large.compressedSize - small.compressedSize) > InkCodec.MAX_BYTES)
        assertFailsWith<IllegalArgumentException> { InkTransforms.flip(original, 1, side, true) }
        assertEquals(initial, InkCodec.encodedSize(original))
    }

    @Test fun codecBudgetsAreCheckedBeforeInflatingOrCopyingTiles() {
        fun reject(tile: InkPatch, copies: Int) {
            val oversized = line.copy(patches = Collections.nCopies(copies, tile))
            val drawing = source.withStrokes(listOf(oversized))
            assertFailsWith<IllegalArgumentException> { InkTransforms.flip(drawing, 9, 13, true) }
            assertFailsWith<IllegalArgumentException> { InkTransforms.translate(drawing, 1, 1) }
        }
        val size = InkCodec.TILE_SIDE
        val pixels = IntArray(size * size)
        reject(InkPatch.fromArgb(0, 0, size, size, pixels), InkCodec.MAX_PATCH_PIXELS / pixels.size + 1)
        val random = Random(28)
        for (i in pixels.indices) pixels[i] = random.nextInt()
        val noise = InkPatch.fromArgb(0, 0, size, size, pixels)
        reject(noise, InkCodec.MAX_BYTES / noise.compressedSize + 1)
        reject(patch, InkCodec.MAX_PATCHES + 1)
    }
}
