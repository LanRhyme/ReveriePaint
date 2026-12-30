// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import javax.imageio.stream.FileImageInputStream
import javax.imageio.stream.MemoryCacheImageInputStream

internal fun readBrushGif(source: File): BufferedImage = FileImageInputStream(source).use {
    checkNotNull(it.readStaticGif(::brushSampleSize).image)
}

/** Validate the complete logical screen before decoding. Never drop later frames of an animation. */
internal fun FileImageInputStream.readStaticGif(sample: (Int, Int) -> Int?): FlatImage {
    val size = length()
    if (size > RASTER_BYTES || size > Runtime.getRuntime().maxMemory() / 4) fail(FileError.LIMIT)
    valid(size >= 13)
    val bytes = ByteArray(size.toInt()).also { readFully(it) }
    return scanGif(bytes, sample, null)
}

/** Multi-frame imports use the same bounds, palette and exact LZW checks as brushes and flat images. */
internal fun scanTimelineGif(bytes: ByteArray, frame: (Int) -> Unit): FlatImage =
    scanGif(bytes, { w, h -> checkCanvas(w, h); null }, frame)

private fun scanGif(bytes: ByteArray, sample: (Int, Int) -> Int?, exposure: ((Int) -> Unit)?): FlatImage {
    valid(bytes.size >= 13)
    valid(bytes.decodeToString(0, 6) in listOf("GIF87a", "GIF89a"))
    val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).position(6)
    val width = input.word()
    val height = input.word()
    valid(width > 0 && height > 0)
    val step = sample(width, height)
    val flags = input.byte()
    val background = input.byte()
    input.byte() // Pixel aspect ratio does not change the raster dimensions.
    val global = input.palette(flags)
    valid(global == null || background < global.size)

    var frame: GifFrame? = null
    var transparent: Int? = null
    var delay = 0
    var metadata = 0
    while (true) {
        when (input.byte()) {
            0x21 -> {
                val start = input.position()
                when (val label = input.byte()) {
                    0xf9 -> {
                        valid(transparent == null && input.byte() == 4)
                        val control = input.byte()
                        valid(control and 0xe0 == 0 && control and 0x1c <= 12)
                        delay = input.word() * 10 // Centiseconds to milliseconds
                        val index = input.byte()
                        transparent = if (control and 1 != 0) index else -1
                        valid(input.byte() == 0)
                    }
                    0xfe, 0xff -> {
                        // Skip comment/application sub-blocks without allocating strings or loading metadata.
                        if (label == 0xff) {
                            valid(input.byte() == 11)
                            input.position(input.position() + 11)
                        }
                        while (true) {
                            val size = input.byte()
                            if (size == 0) break
                            if (metadata + input.position() - start + size > MAX_IMAGE_METADATA) fail(FileError.LIMIT)
                            input.position(input.position() + size)
                        }
                    }
                    else -> fail(FileError.FEATURES) // Plain text is a separate graphic.
                }
                metadata += input.position() - start + 1
                if (metadata > MAX_IMAGE_METADATA) fail(FileError.LIMIT)
            }
            0x2c -> {
                supported(frame == null || exposure != null)
                val left = input.word()
                val top = input.word()
                val w = input.word()
                val h = input.word()
                valid(w > 0 && h > 0 && left + w <= width && top + h <= height)
                val descriptorOffset = input.position()
                val descriptor = input.byte()
                valid(descriptor and 0x18 == 0)
                val colors = input.palette(descriptor) ?: global ?: fail(FileError.DAMAGED)
                val clear = transparent ?: -1
                valid(clear < colors.size)
                val firstBlock = input.position() + 1 // Skip the minimum code size.
                input.validatePixelCount(w * h, colors.size)
                // The JDK 17 reader advances only one interlace pass at a time, skipping rows in
                // images below five lines. Decode such a frame in file order, then undo the swap.
                val shortPass = h < 5 && descriptor and 0x40 != 0
                if (shortPass && exposure == null) bytes[descriptorOffset] = (descriptor and 0x40.inv()).toByte()
                val fill = if (clear < 0 && global != null) global[background] else 0
                frame = GifFrame(left, top, w, h, fill, shortPass, firstBlock)
                exposure?.invoke(delay)
                transparent = null
                delay = 0
            }
            0x3b -> {
                valid(transparent == null && !input.hasRemaining())
                val single = frame ?: fail(FileError.DAMAGED)
                return FlatImage(width, height, null, step?.let { single.decode(bytes, width, height, it) })
            }
            else -> fail(FileError.DAMAGED)
        }
    }
}

private fun ByteBuffer.byte() = get().toInt() and 255
private fun ByteBuffer.word() = short.toInt() and 65535

private fun ByteBuffer.palette(flags: Int): IntArray? {
    if (flags and 0x80 == 0) return null
    return IntArray(2 shl (flags and 7)) {
        (255 shl 24) or (byte() shl 16) or (byte() shl 8) or byte()
    }
}

private class GifFrame(
    val left: Int, val top: Int, val width: Int, val height: Int, val fill: Int, val shortPass: Boolean,
    val firstBlock: Int,
) {
    // JDK 17 initializes its four-byte lookahead from just the first data block. Join tiny
    // leading blocks in the validated private copy so their length bytes cannot affect decoding.
    private fun coalesce(bytes: ByteArray): Int {
        var size = bytes[firstBlock].toInt() and 255
        var offset = firstBlock + 1 + size
        while (size < 4) {
            val next = bytes[offset].toInt() and 255
            if (next == 0) break
            val take = minOf(next, 4 - size)
            bytes.copyInto(bytes, firstBlock + 1 + size, offset + 1, offset + 1 + take)
            size += take
            offset += take
            if (take == next) offset++ else bytes[offset] = (next - take).toByte()
        }
        bytes[firstBlock] = size.toByte()
        val to = firstBlock + 1 + size
        if (to < offset) bytes.copyInto(bytes, to, offset)
        return bytes.size - (offset - to)
    }

    fun decode(bytes: ByteArray, screenWidth: Int, screenHeight: Int, step: Int): BufferedImage {
        val w = (screenWidth + step - 1) / step
        val h = (screenHeight + step - 1) / step
        val result = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val pixels = (result.raster.dataBuffer as DataBufferInt).data
        if (fill != 0 && (width != screenWidth || height != screenHeight)) pixels.fill(fill)
        // Align the sampling grid to the logical screen, including non-zero frame offsets.
        val dx = Math.floorMod(-left, step)
        val dy = Math.floorMod(-top, step)
        if (dx >= width || dy >= height) return result
        MemoryCacheImageInputStream(bytes.inputStream(0, coalesce(bytes))).use { input ->
            val reader = ImageIO.getImageReadersByFormatName("gif").asSequence().firstOrNull() ?: fail(FileError.FEATURES)
            try {
                reader.addIIOReadWarningListener { _, _ -> fail(FileError.DAMAGED) }
                reader.setInput(input, true, true)
                valid(reader.getWidth(0) == width && reader.getHeight(0) == height)
                val params = reader.defaultReadParam.apply {
                    setSourceSubsampling(step, if (shortPass) 1 else step, dx, if (shortPass) 0 else dy)
                }
                val frame = reader.read(0, params)
                val x = (left + dx) / step
                for (y in dy until height step step) {
                    val row = when {
                        !shortPass -> (y - dy) / step
                        height >= 3 && y in 1..2 -> 3 - y
                        else -> y
                    }
                    frame.getRGB(0, row, frame.width, 1, pixels, (top + y) / step * w + x, w)
                }
            } finally {
                reader.dispose()
            }
        }
        return result
    }
}

/**
 * ImageIO may accept a premature GIF end code and fill the remaining rows with palette index 0.
 * Count lengths only, including skipped pixels, and leave the actual pixel decoding to ImageIO.
 */
private fun ByteBuffer.validatePixelCount(expected: Int, colors: Int) {
    val minimum = byte()
    valid(minimum in 2..8)
    val clear = 1 shl minimum
    val end = clear + 1
    val lengths = IntArray(4096) { 1 }
    var next = end + 1
    var size = minimum + 1
    var previous = 0
    var buffer = 0
    var bits = 0
    var block = 0
    var written = 0
    var resets = 0
    while (true) {
        while (bits < size) {
            if (block == 0) {
                block = byte()
                valid(block != 0)
            }
            buffer = buffer or (byte() shl bits)
            bits += 8
            block--
        }
        val code = buffer and ((1 shl size) - 1)
        bits -= size
        buffer = buffer ushr size
        when (code) {
            end -> {
                valid(written == expected && block == 0 && byte() == 0)
                return
            }
            clear -> {
                // Each reset makes the JDK reader reinitialize all 4096 entries.
                if (++resets > 131072) fail(FileError.LIMIT)
                valid(resets == 1 || previous > 0)
                next = end + 1
                size = minimum + 1
                previous = 0
            }
            else -> {
                valid((code >= clear || code < colors) && (code < next || code == next && previous > 0))
                if (previous > 0 && next < lengths.size) {
                    lengths[next++] = previous + 1
                    if (next == (1 shl size) && size < 12) size++
                }
                previous = lengths[code]
                written += previous
                valid(written <= expected)
            }
        }
    }
}
