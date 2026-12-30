// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.Collections
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class InkCodecTest {
    // tests/native/vector_ink_test.cpp
    private val old = "0000000100000001000000ff000000013f8000003f8000003f800000".hexToByteArray()
    // Android QImage::Format_ARGB32 memory includes RGB under zero alpha. Compressed independently at level 9.
    private val packed = "78da1350706830561264e8303eb3ea3f10000029290784".hexToByteArray()
    private val pixels = intArrayOf(0x80402010.toInt(), 0x00112233, 0xaacc3388.toInt(), -1)
    private val point = InkPoint(-5.5f, 0f, 1.25f, .75f, -90f, 90f, 360f, 12.5f, 2)
    private val plain = InkStroke(-1, listOf(InkPoint(1f, 2f, 3f)))

    /** Handwritten QDataStream, including a deliberately unused brush with an opaque preset and unsigned seed. */
    private fun archive(data: ByteArray = packed, side: Int = 2, copies: Int = 1): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(2)
            out.writeInt(1)
            out.writeInt(2)
            out.writeInt(4)
            out.writeInt(0x123400ff)
            out.writeInt(4)
            out.writeInt(-1234)
            out.writeInt(2)
            out.writeInt(0)
            out.writeInt(Int.MIN_VALUE)
            out.writeFloat(.1f)
            out.writeInt(1)
            out.writeInt(-1)
            out.writeFloat(2048f)
            out.writeInt(0x11223344)
            out.writeInt(1)
            for (value in listOf(-5.5f, 0f, 1.25f, .75f, -90f, 90f, 360f, 12.5f)) out.writeFloat(value)
            out.writeInt(2)
            out.writeInt(copies)
            repeat(copies) {
                out.writeInt(-3)
                out.writeInt(1)
                out.writeShort(side)
                out.writeShort(side)
                out.writeInt(data.size)
                out.write(data)
            }
        }
        return bytes.toByteArray()
    }

    @Test
    fun legacyNativeFixtureAndEmptyDrawing() {
        assertEquals(0, InkCodec.validate(old, 0))
        val drawing = InkCodec.decode(old)
        assertEquals(listOf(InkStroke(255, listOf(InkPoint(1f, 1f, 1f)))), drawing.strokes)
        val upgraded = InkCodec.encode(drawing)
        assertEquals(2, ByteBuffer.wrap(upgraded).int)
        assertEquals(drawing.strokes, InkCodec.decode(upgraded).strokes)
        val empty = "00000002000000000000000000000000".hexToByteArray()
        assertContentEquals(empty, InkCodec.encode(InkDrawing()))
        assertContentEquals(empty, InkCodec.encode(drawing.withStrokes(emptyList())))
        assertEquals(emptyList(), InkCodec.decode(empty).strokes)
    }

    @Test
    fun appendBlocksKeepLegacyAndModernBaseStrokesAndUseOnePalette() {
        val base = archive()
        assertEquals(InkCounts(1, 1, 1, 4), InkCodec.inspect(base, 4))
        assertFailsWith<IllegalArgumentException> { InkCodec.inspect(base, 3) }
        assertContentEquals(InkCodec.encode(InkDrawing()), InkCodec.concatenateValidated(emptyArray()))
        val tile = InkPatch.fromArgb(-3, 1, 2, 2, pixels)
        val stroke = plain.copy(points = listOf(point.copy(brushId = 0), plain.points.single()), patches = listOf(tile))
        val addition = InkCodec.encode(InkDrawing(listOf(stroke)))
        val last = InkCodec.encode(InkDrawing(listOf(plain)))
        for (start in listOf(old, base)) {
            assertSame(start, InkCodec.concatenateValidated(arrayOf(start)))
            val result = InkCodec.concatenateValidated(arrayOf(start, addition, last))
            val drawing = InkCodec.decode(start)
            val two = InkCodec.encode(InkDrawing(listOf(stroke, plain)))
            assertContentEquals(result, InkCodec.concatenateValidated(arrayOf(start, two)))
            assertContentEquals(InkCodec.encode(drawing.withStrokes(drawing.strokes + stroke + plain)), result)
            val patches = if (start === old) 1 else 2
            assertEquals(InkCounts(3, 4, patches, 4 * patches), InkCodec.inspect(result))
        }
    }

    @Test
    fun rejectInvalidAppendedHeadersAndCombinedLimits() {
        val single = InkCodec.encode(InkDrawing(listOf(plain)))
        val two = InkCodec.encode(InkDrawing(listOf(plain, plain)))
        for (extra in listOf(
            old, archive(), InkCodec.encode(InkDrawing()), single.copyOf(12), two.copyOf(two.size - 1),
        )) {
            assertFailsWith<IllegalArgumentException> { InkCodec.concatenateValidated(arrayOf(single, extra)) }
        }
        assertFailsWith<IllegalArgumentException> {
            InkCodec.concatenateValidated(Array(InkCodec.MAX_STROKES / 2 + 1) { if (it == 0) single else two })
        }
        val tile = InkPatch.fromArgb(0, 0, 128, 128, IntArray(128 * 128))
        val textured = InkCodec.encode(InkDrawing(listOf(plain.copy(patches = listOf(tile)))))
        assertFailsWith<IllegalArgumentException> {
            InkCodec.concatenateValidated(Array(InkCodec.MAX_PATCH_PIXELS / (128 * 128) + 1) { textured })
        }
    }

    @Test
    fun editKeepsPresetTableBrushIdsAndOriginalCompressedBytes() {
        val original = archive()
        assertEquals(4, InkCodec.validate(original, 4))
        val drawing = InkCodec.decode(original)
        original.fill(0)
        val stroke = drawing.strokes.single()
        assertEquals(0x11223344, stroke.color)
        assertEquals(point, stroke.points.single())
        assertEquals(original.size, InkCodec.encodedSize(drawing))
        assertNull(drawing.brushSize(0))
        assertEquals(.1f, drawing.brushSize(1))
        assertEquals(2048f, drawing.brushSize(2))
        assertNull(drawing.brushSize(3))
        val tile = stroke.patches.single()
        assertSame(tile, tile.withOrigin(-3, 1))
        assertContentEquals(pixels, tile.argb())
        assertContentEquals(archive(), InkCodec.encode(drawing))
        val moved = stroke.copy(
            points = listOf(point.copy(x = 25f), point.copy(x = 30f, width = 10f)),
            patches = listOf(tile.withOrigin(10, -12)),
        )
        val edited = InkCodec.encode(drawing.withStrokes(listOf(plain, moved)))
        assertContentEquals(archive().copyOfRange(8, 56), edited.copyOfRange(8, 56))
        assertContentEquals(packed, edited.copyOfRange(edited.size - packed.size, edited.size))
        assertEquals(listOf(plain, moved), InkCodec.decode(edited).strokes)
        assertFailsWith<IllegalArgumentException> { InkCodec.encode(InkDrawing(listOf(moved))) }
    }

    @Test
    fun generatedTilesUseLittleEndianArgbAndRetainNoMutablePixelBuffers() {
        val source = pixels.copyOf()
        val tile = InkPatch.fromArgb(-1_000_000, 1_000_000, 2, 2, source)
        source.fill(0)
        tile.argb().fill(0)
        assertContentEquals(pixels, tile.argb())
        val encoded = InkCodec.encode(InkDrawing(listOf(plain.copy(patches = listOf(tile)))))
        val raw = InflaterInputStream(encoded.inputStream(80, encoded.size - 80)).use { it.readBytes() }
        assertContentEquals("10204080332211008833ccaaffffffff".hexToByteArray(), raw)
        val stroke = InkCodec.decode(encoded).strokes.single()
        assertEquals(tile, stroke.patches.single())
        assertFailsWith<IllegalArgumentException> { tile.withOrigin(-1_000_001, 0) }
        assertFailsWith<IllegalArgumentException> { InkPatch.fromArgb(0, 0, 2, 3, source) }
        assertFailsWith<IllegalArgumentException> { InkPatch.fromArgb(0, 0, 129, 1, IntArray(129)) }
        assertFailsWith<IllegalArgumentException> { InkPatch.fromArgb(0, 0, 0, 0, IntArray(0)) }
    }

    private fun reject(bytes: ByteArray) {
        assertFailsWith<IllegalArgumentException> { InkCodec.validate(bytes) }
        assertFailsWith<IllegalArgumentException> { InkCodec.decode(bytes) }
    }

    @Test
    fun rejectTruncationInvalidLengthsCountsAndReferences() {
        val valid = archive()
        for (size in valid.indices) reject(valid.copyOf(size))
        reject(valid + 0.toByte())
        fun invalid(offset: Int, value: Int) {
            reject(valid.copyOf().also { ByteBuffer.wrap(it).putInt(offset, value) })
        }
        invalid(0, 3)
        invalid(4, InkCodec.MAX_STROKES + 1)
        invalid(8, -1)
        invalid(12, 16 * 1024 * 1024 + 1)
        invalid(28, Int.MAX_VALUE)
        invalid(32, 2)
        invalid(40, Float.NaN.toBits())
        invalid(52, 2049f.toBits())
        invalid(60, 0)
        invalid(60, InkCodec.MAX_POINTS + 1)
        for (offset in 64..92 step 4) invalid(offset, Float.NaN.toBits())
        invalid(92, Float.POSITIVE_INFINITY.toBits())
        invalid(96, 3)
        invalid(100, InkCodec.MAX_PATCHES + 1)
        invalid(104, 1_000_001)
        invalid(108, Int.MIN_VALUE)
        invalid(112, 2)
        invalid(112, (2 shl 16) + 129)
        invalid(116, -1)
    }

    @Test
    fun rejectInvalidGeometryAndUnsupportedPointFieldsOnWrite() {
        val p = plain.points.single()
        for (bad in listOf(
            p.copy(x = 1_000_001f), p.copy(y = Float.NaN), p.copy(width = .09f), p.copy(width = 2049f),
            p.copy(pressure = -.01f), p.copy(pressure = 1.01f), p.copy(tiltX = 91f), p.copy(tiltY = -91f),
            p.copy(rotation = -361f), p.copy(elapsedMs = -1f), p.copy(elapsedMs = Float.POSITIVE_INFINITY),
            p.copy(brushId = -1),
        )) {
            assertFailsWith<IllegalArgumentException> { InkCodec.encode(InkDrawing(listOf(InkStroke(1, listOf(bad))))) }
        }
        assertFailsWith<IllegalArgumentException> { InkCodec.encode(InkDrawing(listOf(InkStroke(1, emptyList())))) }
    }

    @Test
    fun rejectCorruptIncompleteConcatenatedOrWrongSizedZlibStreams() {
        reject(archive(ByteArray(0)))
        reject(archive(packed.copyOf(packed.size - 1)))
        reject(archive(packed + packed))
        reject(archive(packed.copyOf().also { it[it.lastIndex] = 0 }))
        reject(archive(side = 3))
        reject(archive(side = 1))
        reject(archive(compressedTile(), side = 1))
    }

    private fun compressedTile(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DeflaterOutputStream(bytes).use { it.write(ByteArray(128 * 128 * 4)) }
        return bytes.toByteArray()
    }

    @Test
    fun wholeLayerAndCallerExpansionBudgetsIncludeRepeatedTiles() {
        val repeated = archive(copies = 2)
        assertEquals(8, InkCodec.validate(repeated, 8))
        assertFailsWith<IllegalArgumentException> { InkCodec.validate(repeated, 7) }
        assertFailsWith<IllegalArgumentException> { InkCodec.validate(repeated, -1) }
        val count = InkCodec.MAX_PATCH_PIXELS / (128 * 128) + 1
        val full = compressedTile()
        val large = archive(full, side = 128, copies = count)
        assertFailsWith<IllegalArgumentException> { InkCodec.validate(large, Int.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { InkCodec.decode(large) }
        val tile = InkCodec.decode(archive(full, side = 128)).strokes.single().patches.single()
        val stroke = plain.copy(patches = Collections.nCopies(count, tile))
        assertFailsWith<IllegalArgumentException> { InkCodec.encode(InkDrawing(listOf(stroke))) }
    }

    @Test
    fun wholeDrawingCountsAndOutputBytesCheckedBeforeAllocation() {
        fun tooLarge(strokes: List<InkStroke>) {
            assertFailsWith<IllegalArgumentException> { InkCodec.encode(InkDrawing(strokes)) }
        }
        tooLarge(Collections.nCopies(InkCodec.MAX_STROKES + 1, plain))
        tooLarge(listOf(plain, plain.copy(points = Collections.nCopies(InkCodec.MAX_POINTS, plain.points.single()))))
        val tiny = InkPatch.fromArgb(0, 0, 1, 1, intArrayOf(0))
        val many = plain.copy(patches = Collections.nCopies(InkCodec.MAX_PATCHES / 2 + 1, tiny))
        tooLarge(listOf(many, many))
        val random = Random(42)
        val pixels = IntArray(128 * 128) { random.nextInt() }
        val tile = InkPatch.fromArgb(0, 0, 128, 128, pixels)
        assertContentEquals(pixels, tile.argb())
        tooLarge(listOf(plain.copy(patches = Collections.nCopies(2100, tile))))
        val block = InkCodec.encode(InkDrawing(listOf(plain.copy(patches = listOf(tile)))))
        assertFailsWith<IllegalArgumentException> { InkCodec.concatenateValidated(Array(2100) { block }) }
    }
}
