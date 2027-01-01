// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.readSvgTip
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import java.awt.color.ColorSpace
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.stream.FileImageInputStream
import javax.imageio.stream.ImageInputStream
import javax.imageio.stream.MemoryCacheImageInputStream

internal val brushImageExtensions = listOf("png", "jpg", "jpeg", "webp", "bmp", "gif")
internal val tipImageExtensions = brushImageExtensions + "svg"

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
    "gif" -> readBrushGif(file)
    "svg" -> readSvgTip(file)
    "webp" -> readBrushWebp(file)
    "bmp" -> FileImageInputStream(file).use { checkNotNull(it.readBitmap(::brushSampleSize).image) }
    else -> readPngOrJpeg(file)
}

private fun readPngOrJpeg(file: File): BufferedImage = FileImageInputStream(file).use { input ->
    readPngOrJpeg(input, file.extension.equals("png", true))
}

internal fun readBrushPng(bytes: ByteArray): BufferedImage =
    MemoryCacheImageInputStream(bytes.inputStream()).use { readPngOrJpeg(it, png = true) }

private fun readPngOrJpeg(input: ImageInputStream, png: Boolean): BufferedImage {
    var orientation = 1
    if (png) {
        input.checkPng(brushSource = true) { orientation = it }
    } else {
        orientation = input.jpegOrientation()
    }
    return withImageReader(input, png, brushSource = true) { reader, w, h ->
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
