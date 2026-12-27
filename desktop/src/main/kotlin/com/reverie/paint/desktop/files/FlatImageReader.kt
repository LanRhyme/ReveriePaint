// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.stream.FileImageInputStream
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.ImageInfo

internal data class FlatImage(val width: Int, val height: Int, val dpi: Int?, val image: BufferedImage? = null)

/** Decode the two flat export profiles. A null edge reads only dimensions and physical resolution. */
internal fun readFlatExport(file: File, edge: Int?): FlatImage = fileIO(FileError.DAMAGED) {
    FileImageInputStream(file).use { input ->
        input.byteOrder = ByteOrder.LITTLE_ENDIAN
        when (file.extension.lowercase()) {
            "webp" -> input.readWebp(edge)
            "tiff", "tif" -> input.readTiff(edge)
            else -> fail(FileError.EXTENSION)
        }
    }
}

/** A single lossless chunk. Reject VP8X (including animation and EXIF) instead of silently dropping its data. */
private fun FileImageInputStream.readWebp(edge: Int?): FlatImage {
    val length = length()
    // The encoded bytes and SkData coexist until decoding is done, including for tiny declared canvases.
    if (length > RASTER_BYTES || length > Runtime.getRuntime().maxMemory() / 4) fail(FileError.LIMIT)
    val header = ByteArray(25)
    readFully(header)
    val fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    valid(header.decodeToString(0, 4) == "RIFF" && header.decodeToString(8, 12) == "WEBP")
    valid(fields.getInt(4) == length.toInt() - 8)
    supported(header.decodeToString(12, 16) == "VP8L")
    val size = fields.getInt(16)
    valid(size > 5 && 20L + size + (size and 1) == length)
    valid(header[20].toInt() == 0x2f)
    val bits = fields.getInt(21)
    valid(bits ushr 29 == 0)
    val width = (bits and 0x3fff) + 1
    val height = ((bits ushr 14) and 0x3fff) + 1
    checkCanvas(width, height)
    val result = FlatImage(width, height, null)
    if (edge == null) return result

    // Reuse the exact header we validated, even if a writer changes the file during the read.
    val bytes = header.copyOf(length.toInt())
    readFully(bytes, header.size, bytes.size - header.size)
    if (size and 1 != 0) valid(bytes.last().toInt() == 0)
    val scale = minOf(1.0, edge.toDouble() / maxOf(width, height))
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    // Avoid an SkImage round trip: premultiplication loses color at low alpha.
    val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    Data.makeFromBytes(bytes).use { encoded ->
        Codec.makeFromData(encoded).use { codec ->
            valid(codec.width == width && codec.height == height)
            Bitmap().use { bitmap ->
                if (!bitmap.allocPixels(info)) fail(FileError.LIMIT)
                codec.readPixels(bitmap)
                val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
                val argb = (image.raster.dataBuffer as DataBufferInt).data
                // Limit the temporary byte buffer to a strip, even for a full-size import.
                for (top in 0 until h step 64) {
                    val strip = info.withHeight(minOf(h - top, 64))
                    val raw = bitmap.readPixels(strip, w * 4, 0, top) ?: fail(FileError.DAMAGED)
                    val pixels = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
                    pixels.get(argb, top * w, w * strip.height)
                }
                return result.copy(image = image)
            }
        }
    }
}

/**
 * Classic little-endian TIFF as written by document-core writeTiff. Bound the directory, strip tables and
 * raster before decoding. Never follow arbitrary IFD pointers or delegate unchecked tag counts to ImageIO.
 */
private fun FileImageInputStream.readTiff(edge: Int?): FlatImage {
    valid(readUnsignedShort() == 0x4949 && readUnsignedShort() == 42)
    supported(readInt() == 8 && readUnsignedShort() == 14)
    fun field(id: Int, type: Int = 4, count: Int = 1): Int {
        supported(readUnsignedShort() == id && readUnsignedShort() == type)
        valid(readInt() == count)
        return readInt()
    }
    val width = field(256)
    val height = field(257)
    checkCanvas(width, height)
    val rowBytes = width * 4
    val bits = field(258, 3, 4)
    supported(field(259, 3) == 1 && field(262, 3) == 2) // Uncompressed RGB
    // StripOffsets precedes RowsPerStrip, so first bound its count by the validated canvas height.
    supported(readUnsignedShort() == 273 && readUnsignedShort() == 4)
    val strips = readInt()
    valid(strips in 1..height)
    val offsets = readInt()
    supported(field(277, 3) == 4)
    val rows = field(278)
    valid(rows in 1..height && strips == (height + rows - 1) / rows)
    val counts = field(279, count = strips)
    val xResolution = field(282, 5)
    val yResolution = field(283, 5)
    supported(field(284, 3) == 1 && field(296, 3) == 2 && field(338, 3) == 2) // Interleaved, inch, straight alpha
    supported(readInt() == 0) // One page
    valid(streamPosition == bits.toLong())
    repeat(4) { supported(readUnsignedShort() == 8) }
    valid(streamPosition == xResolution.toLong())
    val dpi = readInt()
    valid(dpi in MIN_CANVAS_DPI..MAX_CANVAS_DPI && readInt() == 1)
    valid(streamPosition == yResolution.toLong() && readInt() == dpi && readInt() == 1)
    val start = streamPosition + if (strips == 1) 0 else strips * 8
    valid(length() == start + rowBytes.toLong() * height)
    if (strips == 1) {
        valid(offsets.toLong() == start && counts == rowBytes * height)
    } else {
        valid(streamPosition == offsets.toLong())
        repeat(strips) { valid(readInt().toLong() == start + it * rows * rowBytes) }
        valid(streamPosition == counts.toLong())
        repeat(strips) { valid(readInt() == minOf(rows, height - it * rows) * rowBytes) }
    }

    val result = FlatImage(width, height, dpi)
    if (edge == null) return result
    val step = (maxOf(width, height) + edge * 2 - 1) / (edge * 2)
    val w = (width + step - 1) / step
    val h = (height + step - 1) / step
    val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    byteOrder = ByteOrder.BIG_ENDIAN // RGBA bytes read as 0xRRGGBBAA
    val row = IntArray(width)
    for (y in 0 until h) {
        if (step > 1) seek(start + y * step * rowBytes)
        readFully(row, 0, width)
        for (x in 0 until w) argb[y * w + x] = row[x * step].rotateRight(8)
    }
    return result.copy(image = image.thumbnail(edge))
}
