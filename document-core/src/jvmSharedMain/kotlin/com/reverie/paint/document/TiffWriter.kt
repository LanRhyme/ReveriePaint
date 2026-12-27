// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Classic TIFF 6.0, RGB8 with unassociated alpha. Supply straight ARGB in top-first order.
 * Strips bound the memory used on Android and let both hosts stream to non-seekable files.
 */
fun writeTiff(
    stream: OutputStream,
    width: Int,
    height: Int,
    dpi: Int,
    readRows: (top: Int, rows: Int, argb: IntArray) -> Unit,
) {
    require(width in 1..65535 && height in 1..65535)
    require(dpi in MIN_CANVAS_DPI..MAX_CANVAS_DPI)
    val rowBytes = width * 4
    val rows = (65536 / rowBytes).coerceIn(1, height)
    val strips = (height + rows - 1) / rows
    val entries = 14
    val bits = 8 + 2 + entries * 12 + 4
    val resolution = bits + 8
    val offsets = resolution + 16
    val counts = offsets + strips * 4
    val data = if (strips == 1) offsets else counts + strips * 4
    require(data + rowBytes.toLong() * height <= Int.MAX_VALUE)
    val header = ByteBuffer.allocate(data).order(ByteOrder.LITTLE_ENDIAN)
    fun tag(id: Int, type: Int, value: Int, count: Int = 1) {
        header.putShort(id.toShort()).putShort(type.toShort()).putInt(count).putInt(value)
    }
    header.putShort(0x4949).putShort(42).putInt(8).putShort(entries.toShort())
    tag(256, 4, width)
    tag(257, 4, height)
    tag(258, 3, bits, 4) // BitsPerSample
    tag(259, 3, 1) // No compression
    tag(262, 3, 2) // RGB
    tag(273, 4, if (strips == 1) data else offsets, strips)
    tag(277, 3, 4) // SamplesPerPixel
    tag(278, 4, rows)
    tag(279, 4, if (strips == 1) rowBytes * height else counts, strips)
    tag(282, 5, resolution)
    tag(283, 5, resolution + 8)
    tag(284, 3, 1) // Interleaved channels
    tag(296, 3, 2) // Inches
    tag(338, 3, 2) // Straight alpha
    header.putInt(0) // No next IFD
    repeat(4) { header.putShort(8) }
    repeat(2) { header.putInt(dpi).putInt(1) }
    if (strips > 1) {
        repeat(strips) { header.putInt(data + it * rows * rowBytes) }
        repeat(strips) { header.putInt(minOf(rows, height - it * rows) * rowBytes) }
    }
    check(header.position() == data)
    stream.write(header.array())
    val pixels = IntArray(rows * width)
    val bytes = ByteArray(rows * rowBytes)
    for (y in 0 until height step rows) {
        val lines = minOf(rows, height - y)
        readRows(y, lines, pixels)
        var offset = 0
        for (index in 0 until lines * width) {
            val p = pixels[index]
            bytes[offset++] = (p ushr 16).toByte()
            bytes[offset++] = (p ushr 8).toByte()
            bytes[offset++] = p.toByte()
            bytes[offset++] = (p ushr 24).toByte()
        }
        stream.write(bytes, 0, offset)
    }
}
