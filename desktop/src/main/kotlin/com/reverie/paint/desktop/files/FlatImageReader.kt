// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.nio.ByteOrder
import javax.imageio.stream.FileImageInputStream
import kotlin.math.roundToInt

internal data class FlatImage(val width: Int, val height: Int, val dpi: Int?, val image: BufferedImage? = null)

/** A null edge requests metadata without allocating a raster. Documents never use brush downsampling. */
internal fun readFlatImage(file: File, edge: Int?): FlatImage = fileIO(FileError.DAMAGED) {
    FileImageInputStream(file).use { input ->
        input.byteOrder = ByteOrder.LITTLE_ENDIAN
        when (file.extension.lowercase()) {
            "bmp" -> input.readBitmap { w, h -> documentSample(w, h, edge) }.fit(edge)
            "gif" -> input.readStaticGif { w, h -> documentSample(w, h, edge) }.fit(edge)
            "webp" -> input.readWebp(edge)
            "tiff", "tif" -> input.readTiff(edge)
            else -> fail(FileError.EXTENSION)
        }
    }
}

private fun FlatImage.fit(edge: Int?): FlatImage =
    if (edge == null) this else copy(image = checkNotNull(image).thumbnail(edge))

private fun documentSample(width: Int, height: Int, edge: Int?): Int? {
    checkCanvas(width, height)
    return edge?.let { previewSample(width, height, it) }
}

// Sample to at most twice the preview edge, then use the normal high-quality resize.
private fun previewSample(width: Int, height: Int, edge: Int) = 1 + (maxOf(width, height) - 1) / edge / 2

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
    val step = previewSample(width, height, edge)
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
