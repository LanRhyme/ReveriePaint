// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

internal const val TILE_SIDE = 64
internal const val TILE_PIXELS = TILE_SIDE * TILE_SIDE
internal enum class KraDevice(val bytesPerPixel: Int) { Paint(4), TransparencyMask(1) }

/**
 * One KisTiledDataManager v2 paint or mask device, after the caller has checked document limits.
 * Tiles live in device coordinates. Missing tiles are filled with the layer's default pixel.
 * The desktop raster cannot retain paint beyond the canvas, so never crop it silently.
 */
internal fun readKraTiles(
    input: InputStream, width: Int, height: Int, defaultPixel: Int, x: Int, y: Int,
    device: KraDevice = KraDevice.Paint,
): IntArray = try {
    val size = width.toLong() * height
    if (width <= 0 || height <= 0 || size > Int.MAX_VALUE || size * 4 > Runtime.getRuntime().maxMemory() / 2) {
        fail(ProjectIssue.LIMIT)
    }
    val stream = DataInputStream(input.buffered())
    // Legacy Krita devices start with a tile count and use a different binary layout.
    val version = stream.header()
    supported(version.toIntOrNull() == null)
    supported(version.field("VERSION") == 2)
    supported(stream.field("TILEWIDTH") == TILE_SIDE && stream.field("TILEHEIGHT") == TILE_SIDE)
    supported(stream.field("PIXELSIZE") == device.bytesPerPixel)
    val tileBytes = TILE_PIXELS * device.bytesPerPixel
    val count = stream.field("DATA")
    // A layer can be offset by a partial tile in both directions. Bound work even for sparse files.
    val maxTiles = (width / TILE_SIDE + 2L) * (height / TILE_SIDE + 2L)
    if (count > maxTiles) fail(ProjectIssue.LIMIT)
    val pixels = IntArray(size.toInt())
    if (defaultPixel != 0) pixels.fill(defaultPixel)
    val seen = HashSet<Pair<Int, Int>>()
    val encoded = ByteArray(tileBytes)
    val tile = ByteArray(tileBytes)
    repeat(count) {
        val header = stream.header().split(',')
        valid(header.size == 4)
        val left = header[0].number()
        val top = header[1].number()
        valid(left % TILE_SIDE == 0 && top % TILE_SIDE == 0 && seen.add(left to top))
        supported(header[2] == "LZF")
        val length = header[3].number()
        valid(length in 2..tileBytes + 1)
        // KisTileCompressor2 stores raw BGRA interleaved; only compressed data uses channel planes.
        val planar = when (stream.readUnsignedByte()) {
            0 -> {
                valid(length == tileBytes + 1)
                stream.readFully(tile)
                false
            }
            1 -> {
                stream.readFully(encoded, 0, length - 1)
                expandLzf(encoded, length - 1, tile)
                true
            }
            else -> fail(ProjectIssue.DAMAGED)
        }
        val stride = if (planar) TILE_PIXELS else 1
        for (i in 0 until TILE_PIXELS) {
            val base = if (planar) i else i * 4
            val color = when (device) {
                KraDevice.TransparencyMask -> 0xff000000.toInt() or (tile.u8(i) * 0x010101)
                KraDevice.Paint -> tile.u8(base) or (tile.u8(base + stride) shl 8) or
                    (tile.u8(base + 2 * stride) shl 16) or (tile.u8(base + 3 * stride) shl 24)
            }
            val px = left.toLong() + x + i % TILE_SIDE
            val py = top.toLong() + y + i / TILE_SIDE
            if (px in 0L until width.toLong() && py in 0L until height.toLong()) {
                pixels[py.toInt() * width + px.toInt()] = color
            } else {
                supported(color == defaultPixel)
            }
        }
    }
    valid(stream.read() == -1)
    pixels
} catch (_: EOFException) {
    fail(ProjectIssue.DAMAGED)
}

private fun String.number() = toIntOrNull() ?: fail(ProjectIssue.DAMAGED)

private fun DataInputStream.field(key: String) = header().field(key)

private fun String.field(key: String): Int {
    valid(startsWith("$key "))
    return substring(key.length + 1).number().also { valid(it >= 0) }
}

private fun DataInputStream.header(): String {
    val line = StringBuilder()
    while (true) {
        val c = read()
        if (c == 10) return line.toString()
        valid(c in 32..126 && line.length < 42)
        line.append(c.toChar())
    }
}

private fun ByteArray.u8(index: Int) = this[index].toInt() and 255

/** LZF tokens encode a literal run or a backwards distance and a possibly extended run length. */
private fun expandLzf(source: ByteArray, length: Int, output: ByteArray) {
    var pos = 0
    var written = 0
    fun next(): Int {
        valid(pos < length)
        return source.u8(pos++)
    }
    while (pos < length) {
        val token = next()
        if (token < 32) {
            val count = token + 1
            valid(count <= length - pos && count <= output.size - written)
            source.copyInto(output, written, pos, pos + count)
            pos += count
            written += count
        } else {
            val run = token ushr 5
            val count = run + 2 + if (run == 7) next() else 0
            val distance = ((token and 31) shl 8) + next() + 1
            valid(distance <= written && count <= output.size - written)
            // A match can overlap the current output, e.g. distance 1 repeats a single byte.
            repeat(count) {
                output[written] = output[written - distance]
                written++
            }
        }
    }
    valid(written == output.size)
}
