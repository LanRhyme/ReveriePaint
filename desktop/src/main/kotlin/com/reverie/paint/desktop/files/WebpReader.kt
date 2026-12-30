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

/** Document, preview and brush imports accept the same bounded, single-frame WebP container. */
internal fun FileImageInputStream.readWebp(edge: Int?): FlatImage {
    val frame = readWebpFrame(metadataOnly = edge == null)
    val (width, height) = frame.orientedSize
    val image = edge?.let {
        val scale = minOf(1.0, it.toDouble() / maxOf(width, height))
        frame.decode((frame.width * scale).roundToInt(), (frame.height * scale).roundToInt())
    }
    return FlatImage(width, height, null, image)
}

internal fun readBrushWebp(source: File): BufferedImage = FileImageInputStream(source).use { input ->
    val frame = input.readWebpFrame(metadataOnly = false)
    val step = brushSampleSize(frame.width, frame.height)
    frame.decode((frame.width + step - 1) / step, (frame.height + step - 1) / step)
}

private class WebpFrame(val width: Int, val height: Int, val orientation: Int, val bytes: ByteArray?) {
    val orientedSize get() = if (orientation >= 5) height to width else width to height

    fun decode(w: Int, h: Int): BufferedImage {
        val image = decodeWebp(checkNotNull(bytes), width, height, w.coerceAtLeast(1), h.coerceAtLeast(1))
        return orientImage(image, orientation)
    }
}

internal fun checkWebpSize(length: Long) {
    // The encoded bytes and SkData coexist until decoding is done, including for tiny declared canvases.
    if (length > RASTER_BYTES || length > Runtime.getRuntime().maxMemory() / 4) fail(FileError.LIMIT)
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

private fun FileImageInputStream.readWebpFrame(metadataOnly: Boolean): WebpFrame {
    val length = length()
    checkWebpSize(length)
    valid(length >= 25)
    val end = length.toInt()
    // Metadata scans seek over the compressed pixels. For actual decoding, parse and decode
    // the same immutable bytes even if another process replaces the file.
    val bytes = if (metadataOnly) null else ByteArray(end).also { readFully(it) }
    fun fields(offset: Int, size: Int): ByteBuffer {
        valid(size in 0..(end - offset))
        val data = if (bytes != null) ByteBuffer.wrap(bytes, offset, size).slice() else {
            seek(offset.toLong())
            ByteBuffer.wrap(ByteArray(size).also { readFully(it) })
        }
        return data.order(ByteOrder.LITTLE_ENDIAN)
    }
    fun tag(offset: Int) = String(ByteArray(4).also { fields(offset, 4).get(it) }, Charsets.US_ASCII)
    valid(tag(0) == "RIFF" && tag(8) == "WEBP" && fields(4, 4).int == end - 8)
    var offset = 12
    fun chunk(expected: String, prefix: Int = 0, metadata: Boolean = false): ByteBuffer {
        supported(tag(offset) == expected)
        val size = fields(offset + 4, 4).int
        offset += 8
        valid(size in 1..(end - offset))
        if (metadata && size > MAX_IMAGE_METADATA) fail(FileError.LIMIT)
        val data = fields(offset, minOf(prefix, size))
        offset += size
        if (size and 1 != 0) {
            valid(fields(offset, 1).get().toInt() == 0)
            offset++
        }
        return data
    }

    val header = if (tag(offset) == "VP8X") {
        supported(fields(offset + 4, 4).int == 10)
        chunk("VP8X", 10)
    } else null
    val flags = header?.getInt(0) ?: 0
    supported(flags and 0x3c == flags) // ICC, alpha, EXIF and XMP only. No animation.
    if (flags and 0x20 != 0) chunk("ICCP", metadata = true)
    val separateAlpha = flags and 0x10 != 0 && tag(offset) == "ALPH"
    if (separateAlpha) chunk("ALPH")

    // Check both the frame and its optional VP8X canvas before asking Skia to decode.
    val (width, height) = if (!separateAlpha && tag(offset) == "VP8L") {
        val data = chunk("VP8L", 6)
        valid(data.limit() > 5)
        losslessDimensions(data)
    } else {
        val data = chunk("VP8 ", 11)
        valid(data.limit() > 10 && data.get(0).toInt() and 1 == 0)
        valid(data.getInt(2) ushr 8 == 0x2a019d)
        (data.getShort(6).toInt() and 0x3fff) to (data.getShort(8).toInt() and 0x3fff)
    }
    if (header != null) {
        valid(width == (header.getInt(4) and 0xffffff) + 1 && height == (header.getInt(6) ushr 8) + 1)
    }
    checkCanvas(width, height)
    val orientation = if (flags and 8 == 0) 1 else {
        val exif = chunk("EXIF", MAX_IMAGE_METADATA, metadata = true)
        // Some encoders retain the JPEG "Exif" prefix and its two NUL bytes before the TIFF data.
        if (exif.limit() >= 6 && exif.getInt(0) == 0x66697845 && exif.getShort(4).toInt() == 0) exif.position(6)
        if (exif.remaining() >= 8) orientationTag(exif.slice()) else 1
    }
    if (flags and 4 != 0) chunk("XMP ", metadata = true)
    valid(offset == end)
    return WebpFrame(width, height, orientation, bytes)
}
