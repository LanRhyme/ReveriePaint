// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteOrder
import javax.imageio.stream.FileImageInputStream

internal val brushImageExtensions = listOf("png", "jpg", "jpeg", "webp", "bmp")

/** Match the power-of-two sampling of Android brush imports. ImageIO rounds partial rows up. */
internal fun brushSampleSize(width: Int, height: Int): Int {
    if (width !in 1..Core.MAX_SIDE || height !in 1..Core.MAX_SIDE) fail(FileError.LIMIT)
    var step = 1
    while (maxOf(width, height) > IMPORT_PATTERN_EDGE * step) step *= 2
    checkCanvas((width + step - 1) / step, (height + step - 1) / step)
    return step
}

/** Only source assets may be quantized. Documents, archive entries and stored masks stay strict. */
internal fun readBrushRaster(file: File): BufferedImage = when (file.extension.lowercase()) {
    "webp" -> readBrushWebp(file)
    "bmp" -> readBrushBitmap(file)
    else -> readPngOrJpeg(file)
}

/** Windows BITMAPINFOHEADER, uncompressed BI_RGB. The fourth byte of BGRX is reserved. */
private fun readBrushBitmap(file: File): BufferedImage = FileImageInputStream(file).use { input ->
    input.byteOrder = ByteOrder.LITTLE_ENDIAN
    valid(input.readUnsignedShort() == 0x4d42)
    val length = input.readUnsignedInt()
    valid(length == input.length() && input.readInt() == 0)
    val offset = input.readUnsignedInt()
    supported(input.readUnsignedInt() == 40L)
    val width = input.readInt()
    val signedHeight = input.readInt()
    val height = kotlin.math.abs(signedHeight)
    val step = brushSampleSize(width, height)
    valid(input.readUnsignedShort() == 1)
    val bits = input.readUnsignedShort()
    supported(bits in intArrayOf(1, 4, 8, 24, 32) && input.readInt() == 0)
    val stride = ((width * bits + 31) / 32) * 4
    val size = input.readUnsignedInt()
    val required = stride.toLong() * height
    valid((size == 0L || size == required) && offset >= 54L && offset + required <= length)
    val palette = input.readBitmapPalette(bits, offset)
    // A short palette can have invalid indices even in pixels discarded by subsampling.
    val scanStep = if (palette != null && palette.size < (1 shl bits)) 1 else step
    val result = BufferedImage((width + step - 1) / step, (height + step - 1) / step, BufferedImage.TYPE_INT_ARGB)
    val row = ByteArray(stride)
    for (y in 0 until height step scanStep) {
        val sourceY = if (signedHeight < 0) y else height - 1 - y
        input.seek(offset + sourceY.toLong() * stride)
        input.readFully(row)
        for (x in 0 until width step scanStep) {
            val argb = if (palette != null) {
                // Packed indices start with the most significant bit or nibble.
                val bit = x * bits
                val shift = 8 - bits - (bit % 8)
                val index = (row[bit / 8].toInt() ushr shift) and ((1 shl bits) - 1)
                valid(index < palette.size)
                if (x % step != 0 || y % step != 0) continue
                palette[index]
            } else {
                val i = x * (bits / 8)
                val b = row[i].toInt() and 255
                val g = row[i + 1].toInt() and 255
                val r = row[i + 2].toInt() and 255
                0xff000000.toInt() or (r shl 16) or (g shl 8) or b
            }
            result.setRGB(x / step, y / step, argb)
        }
    }
    result
}

private fun FileImageInputStream.readBitmapPalette(bits: Int, offset: Long): IntArray? {
    seek(46)
    val declared = readUnsignedInt()
    val count = if (bits <= 8 && declared == 0L) 1L shl bits else declared
    valid(54L + 4L * count <= offset)
    if (bits > 8) return null
    valid(count <= (1L shl bits))
    seek(54)
    return IntArray(count.toInt()) { readInt() or 0xff000000.toInt() }
}

private fun readPngOrJpeg(file: File): BufferedImage = FileImageInputStream(file).use { input ->
    val png = file.extension.equals("png", true)
    var orientation = 1
    if (png) {
        input.checkPng(brushSource = true) { orientation = it }
    } else {
        orientation = input.jpegOrientation()
    }
    withImageReader(input, png, brushSource = true) { reader, w, h ->
        val step = brushSampleSize(w, h)
        val params = reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }
        orientImage(reader.read(0, params).brushArgb(), orientation)
    }
}

/** Keep raw gray coverage (getRGB maps 128 to 188) and resolve PNG transparency before rounding. */
internal fun BufferedImage.brushArgb(): BufferedImage {
    if (type == BufferedImage.TYPE_INT_ARGB) return this
    val result = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val gray = colorModel.colorSpace.type == ColorSpace.TYPE_GRAY
    val depth = sampleModel.getSampleSize(0)
    val raw = !isAlphaPremultiplied && ((gray && depth == 8) || depth == 16)
    val row = IntArray(width)
    val bands = raster.numBands
    val samples = if (raw) IntArray(width * bands) else null
    for (y in 0 until height) {
        if (samples == null) {
            getRGB(0, y, width, 1, row, 0, width)
        } else {
            raster.getPixels(0, y, width, 1, samples)
            if (depth == 16) for (i in samples.indices) samples[i] = (samples[i] + 128) / 257
            for (x in row.indices) {
                val i = x * bands
                val a = if (colorModel.hasAlpha()) samples[i + bands - 1] else 255
                val rgb = if (gray) samples[i] * 0x010101
                    else (samples[i] shl 16) or (samples[i + 1] shl 8) or samples[i + 2]
                row[x] = (a shl 24) or rgb
            }
        }
        result.setRGB(0, y, width, 1, row, 0, width)
    }
    return result
}
