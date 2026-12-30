// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.OutputStream
import java.util.BitSet

/** Write a v2 paint device into the caller's ZIP entry. Coordinates are relative to the canvas origin. */
internal fun writeKraTiles(
    output: OutputStream, width: Int, height: Int, pixels: IntArray, device: KraDevice,
) {
    valid(width > 0 && height > 0 && width.toLong() * height == pixels.size.toLong())
    if (device == KraDevice.Paint) {
        writeTiles(output, width, height, device, 0) { pixels[it] }
    } else {
        writeTiles(output, width, height, device, 255) { pixels[it].maskCoverage() }
    }
}

/** Saved selections already carry coverage bytes. The default outside the canvas is unselected. */
internal fun writeKraSelectionTiles(output: OutputStream, width: Int, height: Int, coverage: ByteArray) {
    valid(width > 0 && height > 0 && width.toLong() * height == coverage.size.toLong())
    valid(coverage.any { it != 0.toByte() })
    writeTiles(output, width, height, KraDevice.Alpha8, 0) { coverage[it].toInt() and 255 }
}

private inline fun writeTiles(
    output: OutputStream, width: Int, height: Int, device: KraDevice, defaultPixel: Int, sample: (Int) -> Int,
) {
    val mask = device == KraDevice.Alpha8
    val columns = (width - 1) / TILE_SIDE + 1
    val rows = (height - 1) / TILE_SIDE + 1
    // DATA precedes the tiles. Count them without buffering a second copy of the canvas.
    val occupied = BitSet(columns * rows)
    for (y in 0 until height) {
        val row = y / TILE_SIDE * columns
        for (x in 0 until width) {
            // Keep transparent RGB on paint layers and omit only tiles equal to the device default.
            if (sample(y * width + x) != defaultPixel) {
                occupied.set(row + x / TILE_SIDE)
            }
        }
    }
    val header = "VERSION 2\nTILEWIDTH $TILE_SIDE\nTILEHEIGHT $TILE_SIDE\n" +
        "PIXELSIZE ${device.bytesPerPixel}\nDATA ${occupied.cardinality()}\n"
    output.write(header.encodeToByteArray())

    // KisTileCompressor2 labels both encodings LZF. A zero prefix means raw interleaved bytes.
    val tile = ByteArray(1 + TILE_PIXELS * device.bytesPerPixel)
    for (index in 0 until columns * rows) {
        if (!occupied[index]) continue
        val left = index % columns * TILE_SIDE
        val top = index / columns * TILE_SIDE
        val w = minOf(width - left, TILE_SIDE)
        val h = minOf(height - top, TILE_SIDE)
        if (w < TILE_SIDE || h < TILE_SIDE) tile.fill(defaultPixel.toByte(), fromIndex = 1)
        for (y in 0 until h) {
            var dest = 1 + y * TILE_SIDE * device.bytesPerPixel
            val start = (top + y) * width + left
            for (x in 0 until w) {
                val pixel = sample(start + x)
                if (mask) {
                    tile[dest++] = pixel.toByte()
                } else {
                    tile[dest++] = pixel.toByte()
                    tile[dest++] = (pixel ushr 8).toByte()
                    tile[dest++] = (pixel ushr 16).toByte()
                    tile[dest++] = (pixel ushr 24).toByte()
                }
            }
        }
        output.write("$left,$top,LZF,${tile.size}\n".encodeToByteArray())
        output.write(tile)
    }
}

// Match PixelAlpha::maskValueFromQColor, including the rounding before applying alpha.
private fun Int.maskCoverage(): Int {
    val gray = ((this ushr 16 and 255) * 30 + (this ushr 8 and 255) * 59 + (this and 255) * 11 + 50) / 100
    return (gray * (this ushr 24) + 127) / 255
}
