// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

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

/** A single lossless chunk. Reject VP8X (including animation and EXIF) instead of silently dropping its data. */
internal fun FileImageInputStream.readWebp(edge: Int?): FlatImage {
    val length = length()
    checkWebpSize(length)
    val header = ByteArray(25)
    readFully(header)
    val fields = webpHeader(header, length.toInt())
    supported(header.decodeToString(12, 16) == "VP8L")
    val size = fields.getInt(16)
    valid(size > 5 && 20L + size + (size and 1) == length)
    val (width, height) = losslessDimensions(fields.position(20))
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
    return result.copy(image = decodeWebp(bytes, width, height, w, h))
}

private fun checkWebpSize(length: Long) {
    // The encoded bytes and SkData coexist until decoding is done, including for tiny declared canvases.
    if (length > RASTER_BYTES || length > Runtime.getRuntime().maxMemory() / 4) fail(FileError.LIMIT)
}

private fun webpHeader(bytes: ByteArray, length: Int): ByteBuffer {
    val fields = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    valid(bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP")
    valid(fields.getInt(4) == length - 8)
    return fields
}

private fun losslessDimensions(data: ByteBuffer): Pair<Int, Int> {
    valid(data.get().toInt() == 0x2f)
    val bits = data.int
    valid(bits ushr 29 == 0)
    return (bits and 0x3fff) + 1 to ((bits ushr 14) and 0x3fff) + 1
}

private fun decodeWebp(bytes: ByteArray, width: Int, height: Int, w: Int, h: Int): BufferedImage {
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
                return image
            }
        }
    }
}

/** Brush imports normalize one still frame to PNG. Never silently flatten animation or extra frames. */
internal fun readBrushWebp(source: File): BufferedImage {
    val bytes = FileImageInputStream(source).use { input ->
        val length = input.length()
        checkWebpSize(length)
        valid(length >= 25)
        ByteArray(length.toInt()).also { input.readFully(it) }
    }
    val fields = webpHeader(bytes, bytes.size)
    var offset = 12
    fun chunk(tag: String): ByteBuffer {
        valid(bytes.size - offset >= 8)
        supported(bytes.decodeToString(offset, offset + 4) == tag)
        val size = fields.getInt(offset + 4)
        offset += 8
        valid(size in 1..(bytes.size - offset))
        val data = fields.slice(offset, size).order(ByteOrder.LITTLE_ENDIAN)
        offset += size
        if (size and 1 != 0) {
            valid(offset < bytes.size && bytes[offset].toInt() == 0)
            offset++
        }
        return data
    }
    fun metadata(tag: String): ByteBuffer = chunk(tag).also {
        if (it.remaining() > MAX_IMAGE_METADATA) fail(FileError.LIMIT)
    }

    val extended = bytes.decodeToString(12, 16) == "VP8X"
    val header = if (extended) chunk("VP8X") else null
    if (header != null) supported(header.limit() == 10)
    val flags = header?.getInt(0) ?: 0
    supported(flags and 0x3c == flags) // ICC, alpha, EXIF and XMP only
    if (flags and 0x20 != 0) metadata("ICCP")
    val separateAlpha = flags and 0x10 != 0 && offset <= bytes.size - 4 &&
        bytes.decodeToString(offset, offset + 4) == "ALPH"
    if (separateAlpha) chunk("ALPH")

    // Check the frame itself as well as the optional VP8X canvas before asking Skia to decode.
    valid(bytes.size - offset >= 8)
    val (width, height) = if (!separateAlpha && bytes.decodeToString(offset, offset + 4) == "VP8L") {
        val data = chunk("VP8L")
        valid(data.limit() > 5)
        losslessDimensions(data)
    } else {
        val data = chunk("VP8 ")
        valid(data.limit() > 10 && data.get(0).toInt() and 1 == 0)
        valid(data.getInt(2) ushr 8 == 0x2a019d)
        (data.getShort(6).toInt() and 0x3fff) to (data.getShort(8).toInt() and 0x3fff)
    }
    if (header != null) {
        valid(width == (header.getInt(4) and 0xffffff) + 1 && height == (header.getInt(6) ushr 8) + 1)
    }
    checkCanvas(width, height)
    val step = brushSampleSize(width, height)
    val orientation = if (flags and 8 == 0) 1 else {
        val exif = metadata("EXIF")
        // Some encoders retain the JPEG "Exif" prefix and its two NUL bytes before the TIFF data.
        if (exif.limit() >= 6 && exif.getInt(0) == 0x66697845 && exif.getShort(4).toInt() == 0) exif.position(6)
        if (exif.remaining() >= 8) orientationTag(exif.slice()) else 1
    }
    if (flags and 4 != 0) metadata("XMP ")
    valid(offset == bytes.size)
    val image = decodeWebp(bytes, width, height, (width + step - 1) / step, (height + step - 1) / step)
    return orientImage(image, orientation)
}
