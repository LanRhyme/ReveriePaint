// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document.ink

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** A brush ID is local to its drawing. Zero means a round stroke without a preset. */
data class InkPoint(
    val x: Float,
    val y: Float,
    val width: Float,
    val pressure: Float = 1f,
    val tiltX: Float = 0f,
    val tiltY: Float = 0f,
    val rotation: Float = 0f,
    val elapsedMs: Float = 0f,
    val brushId: Int = 0,
)

data class InkStroke(
    val color: Int,
    val points: List<InkPoint>,
    val patches: List<InkPatch> = emptyList(),
)

/** Keep Qt's preset and brush tables intact, including unused IDs, seeds and per-brush sizes. */
class InkDrawing internal constructor(
    val strokes: List<InkStroke>,
    private val palette: ByteArray,
    internal val brushCount: Int,
) {
    constructor(strokes: List<InkStroke> = emptyList()) : this(strokes, ByteArray(8), 0)

    fun withStrokes(newValue: List<InkStroke>) = InkDrawing(newValue, palette, brushCount)

    // The table ends in fixed-width [preset index, seed, size] entries. Brush IDs are one-based.
    private val table = ByteBuffer.wrap(palette).order(ByteOrder.BIG_ENDIAN)
    internal fun brushSize(brushId: Int): Float? {
        if (brushId !in 1..brushCount) return null
        val end = palette.size - (brushCount - brushId) * InkCodec.BRUSH_BYTES
        return table.getFloat(end - 4)
    }

    internal val paletteSize: Int get() = palette.size
    internal fun writePalette(out: ByteBuffer) {
        out.put(palette)
    }
}

/** Immutable compressed impression. Moving or retaining a tile never recompresses it. */
class InkPatch internal constructor(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    private val compressed: ByteArray,
) {
    fun withOrigin(x: Int, y: Int): InkPatch {
        InkCodec.checkRect(x, y, width, height)
        return if (x == this.x && y == this.y) this else InkPatch(x, y, width, height, compressed)
    }

    /** QImage::Format_ARGB32 stores straight BGRA bytes on Android. Never expose a mutable cached image. */
    fun argb(): IntArray {
        val size = width * height * 4
        val pixels = IntArray(width * height)
        InkInflater(size).use {
            val data = it.unpack(compressed, 0, compressed.size, size)
            ByteBuffer.wrap(data, 0, size).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels)
        }
        return pixels
    }

    internal val compressedSize: Int get() = compressed.size
    internal fun write(out: ByteBuffer) {
        out.putInt(x).putInt(y).putShort(width.toShort()).putShort(height.toShort())
        out.putInt(compressed.size).put(compressed)
    }

    override fun equals(other: Any?): Boolean = this === other || other is InkPatch &&
        x == other.x && y == other.y && width == other.width && height == other.height &&
        compressed.contentEquals(other.compressed)

    override fun hashCode(): Int = (((x * 31 + y) * 31 + width) * 31 + height) * 31 + compressed.contentHashCode()

    companion object {
        fun fromArgb(x: Int, y: Int, width: Int, height: Int, pixels: IntArray): InkPatch {
            InkCodec.checkRect(x, y, width, height)
            require(pixels.size == width * height)
            val data = ByteArray(pixels.size * 4)
            ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(pixels)
            // Android uses compress2(..., 1). Its zlib stream has no qCompress length prefix.
            val packed = ByteArray(data.size + 128)
            val z = Deflater(Deflater.BEST_SPEED)
            try {
                z.setInput(data)
                z.finish()
                var count = 0
                while (!z.finished()) {
                    val n = z.deflate(packed, count, packed.size - count)
                    require(n > 0 || z.finished())
                    count += n
                }
                return InkPatch(x, y, width, height, packed.copyOf(count))
            } finally {
                z.end()
            }
        }
    }
}

/** Reuse a single tile and zlib context across the entire archive validation pass. */
internal class InkInflater(capacity: Int) : Closeable {
    private val data = ByteArray(capacity + 1)
    private val inflater = Inflater()

    fun unpack(bytes: ByteArray, offset: Int, length: Int, expected: Int): ByteArray {
        inflater.reset()
        inflater.setInput(bytes, offset, length)
        var size = 0
        try {
            while (!inflater.finished()) {
                // A spare byte detects overlong output and lets zlib consume the final checksum.
                val n = inflater.inflate(data, size, expected + 1 - size)
                require(n > 0 || inflater.finished())
                size += n
                require(size <= expected)
            }
        } catch (e: DataFormatException) {
            throw IllegalArgumentException("Invalid ink tile", e)
        }
        require(size == expected && inflater.remaining == 0)
        return data
    }

    override fun close() = inflater.end()
}
