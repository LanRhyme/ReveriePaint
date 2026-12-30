// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.awt.image.BufferedImage
import java.nio.ByteOrder
import javax.imageio.stream.FileImageInputStream

/** Windows BITMAPINFOHEADER, uncompressed BI_RGB. The fourth byte of BGRX is reserved. */
internal fun FileImageInputStream.readBitmap(sample: (Int, Int) -> Int?): FlatImage {
    byteOrder = ByteOrder.LITTLE_ENDIAN
    valid(readUnsignedShort() == 0x4d42)
    val fileSize = readUnsignedInt()
    valid(fileSize == length() && readInt() == 0)
    val offset = readUnsignedInt()
    supported(readUnsignedInt() == 40L)
    val width = readInt()
    val signedHeight = readInt()
    val height = kotlin.math.abs(signedHeight)
    val step = sample(width, height)
    valid(readUnsignedShort() == 1)
    val bits = readUnsignedShort()
    supported(bits in intArrayOf(1, 4, 8, 24, 32) && readInt() == 0)
    val stride = ((width * bits + 31) / 32) * 4
    val size = readUnsignedInt()
    val required = stride.toLong() * height
    valid((size == 0L || size == required) && offset >= 54L && offset + required <= fileSize)
    val ppm = readInt()
    val dpi = if (ppm == readInt() && ppm > 0) pixelsPerMeterToDpi(ppm.toLong()) else null
    val info = FlatImage(width, height, dpi)
    val palette = readBitmapPalette(bits, offset)
    if (step == null) return info
    // A short palette can have invalid indices even in pixels discarded by subsampling.
    val scanStep = if (palette != null && palette.size < (1 shl bits)) 1 else step
    val result = BufferedImage((width + step - 1) / step, (height + step - 1) / step, BufferedImage.TYPE_INT_ARGB)
    val row = ByteArray(stride)
    for (y in 0 until height step scanStep) {
        val sourceY = if (signedHeight < 0) y else height - 1 - y
        seek(offset + sourceY.toLong() * stride)
        readFully(row)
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
    return info.copy(image = result)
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
