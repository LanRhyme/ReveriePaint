// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlin.math.abs

/** One temporary bottom-first ARGB transfer. A caller must not install a partial document. */
class PsdTransfer internal constructor(
    val document: RasterDocument,
    val pixels: Array<IntArray>,
    val dpi: Int? = null,
)

/**
 * Layered PSD v1 only. Validate the complete file, including the merged preview, but never use
 * that preview to stand in for missing layers. Callers supply their own allocation policy.
 */
fun readPsd(file: File, limits: RasterLimits, beforeTransfer: (RasterDocument) -> Unit): PsdTransfer = try {
    RandomAccessFile(file, "r").use { it.readDocument(limits, beforeTransfer) }
} catch (_: EOFException) {
    fail(ProjectIssue.DAMAGED)
} catch (_: CharacterCodingException) {
    fail(ProjectIssue.DAMAGED)
}

private data class Channel(val shift: Int, val length: Int)

private data class Record(
    val layer: RasterLayer,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val channels: List<Channel>,
)

internal val psdBlends = mapOf(
    "norm" to "normal", "mul " to "multiply", "scrn" to "screen", "over" to "overlay",
    "dark" to "darken", "lite" to "lighten", "hLit" to "hard_light", "diff" to "diff", "smud" to "exclusion",
)

private fun RandomAccessFile.readDocument(
    limits: RasterLimits,
    beforeTransfer: (RasterDocument) -> Unit,
): PsdTransfer {
    val end = length()
    if (end > 384L * 1024 * 1024) fail(ProjectIssue.LIMIT)
    valid(key() == "8BPS")
    supported(readUnsignedShort() == 1)
    zeroes(6)
    val channels = readUnsignedShort()
    val height = readInt()
    val width = readInt()
    if (!limits.fits(width, height, 1) || maxOf(width, height) > 30000) fail(ProjectIssue.LIMIT)
    supported(channels in 3..4 && readUnsignedShort() == 8 && readUnsignedShort() == 3)
    supported(readInt() == 0) // RGB has no color mode data.
    val resources = readResources(end)
    val maskEnd = sectionEnd(end)
    supported(maskEnd > filePointer)
    val infoEnd = sectionEnd(maskEnd)
    supported(infoEnd > filePointer)
    val signedCount = readShort().toInt()
    val count = abs(signedCount)
    // A negative count identifies the fourth merged channel as transparency, not user channel data.
    supported(count > 0 && (signedCount < 0) == (channels == 4))
    if (!limits.fits(width, height, count)) fail(ProjectIssue.LIMIT)
    if (width.toLong() * height * count * 4 > Runtime.getRuntime().maxMemory() / 2) fail(ProjectIssue.LIMIT)
    val records = List(count) { readRecord(infoEnd, width, height, limits.maxNameLength) }
    val dataBytes = records.sumOf { layer -> layer.channels.sumOf { it.length.toLong() } }
    valid(infoEnd - filePointer - dataBytes in 0L..3L)
    val document = RasterDocument(width, height, records.map { it.layer }, resources.active ?: records.lastIndex)
    limits.validate(document)
    beforeTransfer(document)

    val pixels = Array(count) { i -> readLayer(records[i], width, height) }
    zeroes((infoEnd - filePointer).toInt())
    valid(filePointer + 4 <= maskEnd)
    supported(readInt() == 0) // No global layer mask.
    supported(maskEnd - filePointer in 0L..3L) // No additional global layer information.
    zeroes((maskEnd - filePointer).toInt())
    readRows(end, width, height * channels, null)
    valid(filePointer == end && length() == end)
    return PsdTransfer(document, pixels, resources.dpi)
}

private class PsdResources(val active: Int?, val dpi: Int?)

/** Resource IDs carrying profiles, extra channels, selections or unknown features are intentionally excluded. */
private fun RandomAccessFile.readResources(end: Long): PsdResources {
    val resourceEnd = sectionEnd(end)
    if (resourceEnd - filePointer > MAX_MANIFEST_BYTES) fail(ProjectIssue.LIMIT)
    val ids = mutableSetOf<Int>()
    var active: Int? = null
    var dpi: Int? = null
    while (filePointer < resourceEnd) {
        valid(key() == "8BIM")
        val id = readUnsignedShort()
        valid(ids.add(id))
        pascal(2)
        val blockEnd = sectionEnd(resourceEnd)
        val size = blockEnd - filePointer
        when (id) {
            1005 -> {
                valid(size == 16L)
                dpi = readResolutionInfo()
            }
            1024 -> {
                valid(size == 2L)
                active = readUnsignedShort()
            }
            1033, 1036 -> valid(size >= 28L) // Thumbnail.
            1044 -> valid(size == 4L) // Layer ID seed.
            else -> fail(ProjectIssue.FEATURES)
        }
        seek(blockEnd)
        if (size % 2L != 0L) zeroes(1)
    }
    valid(filePointer == resourceEnd)
    return PsdResources(active, dpi)
}

/** ResolutionInfo stores 16.16 pixels per inch. Unit fields only control display preferences. */
private fun RandomAccessFile.readResolutionInfo(): Int? {
    val horizontal = readInt()
    val horizontalUnit = readUnsignedShort()
    val widthUnit = readUnsignedShort()
    val vertical = readInt()
    val verticalUnit = readUnsignedShort()
    val heightUnit = readUnsignedShort()
    if (horizontal != vertical || horizontalUnit !in 1..2 || verticalUnit !in 1..2) return null
    if (widthUnit !in 1..5 || heightUnit !in 1..5) return null

    // ImageMagick can write an integer one 16.16 step away from the exact value.
    val dpi = when (horizontal and 0xffff) {
        0, 1 -> horizontal ushr 16
        0xffff -> (horizontal ushr 16) + 1
        else -> return null
    }
    return dpi.takeIf { it in MIN_CANVAS_DPI..MAX_CANVAS_DPI }
}

private fun RandomAccessFile.readRecord(end: Long, width: Int, height: Int, maxName: Int): Record {
    val top = readInt()
    val left = readInt()
    val bottom = readInt()
    val right = readInt()
    valid(bottom >= top && right >= left)
    supported(left >= 0 && top >= 0 && right <= width && bottom <= height)
    valid((right == left) == (bottom == top))
    val count = readUnsignedShort()
    supported(count in 3..4)
    val channels = List(count) {
        val shift = when (readShort().toInt()) {
            -1 -> 24
            0 -> 16
            1 -> 8
            2 -> 0
            else -> fail(ProjectIssue.FEATURES) // Masks and additional channels.
        }
        Channel(shift, readInt().also { valid(it >= 2) })
    }
    valid(channels.map { it.shift }.toSet() == if (count == 3) setOf(0, 8, 16) else setOf(0, 8, 16, 24))
    valid(key() == "8BIM")
    val blend = psdBlends[key()] ?: fail(ProjectIssue.FEATURES)
    val opacity = readUnsignedByte()
    supported(readUnsignedByte() == 0) // No clipping.
    val flags = readUnsignedByte()
    supported(flags and 0xf4 == 0) // Only transparency lock, visibility and bit-4 validity.
    zeroes(1)
    val extraEnd = sectionEnd(end)
    if (extraEnd - filePointer > 64 * 1024) fail(ProjectIssue.LIMIT)
    supported(readInt() == 0) // No layer mask.
    val rangesEnd = sectionEnd(extraEnd)
    supported(rangesEnd - filePointer <= 40 && (rangesEnd - filePointer) % 8 == 0L)
    while (filePointer < rangesEnd) supported(readInt() == 0x0000ffff) // Default blend-if ranges only.
    val legacyName = pascal(4)
    var unicode: String? = null
    var protection = 0
    val tags = mutableSetOf<String>()
    while (filePointer < extraEnd) {
        valid(key() == "8BIM")
        val tag = key()
        valid(tags.add(tag))
        val blockEnd = sectionEnd(extraEnd)
        val size = blockEnd - filePointer
        when (tag) {
            "luni" -> {
                val units = readInt()
                if (units !in 0..maxName + 1) fail(ProjectIssue.LIMIT)
                valid(blockEnd - filePointer - units * 2L in 0L..3L)
                val bytes = ByteArray(units * 2)
                readFully(bytes)
                val decoded = Charsets.UTF_16BE.newDecoder().decode(ByteBuffer.wrap(bytes))
                unicode = decoded.toString().removeSuffix("\u0000")
                zeroes((blockEnd - filePointer).toInt())
            }
            "lyid" -> {
                valid(size == 4L)
                readInt()
            }
            "lspf" -> {
                valid(size == 4L)
                protection = readInt()
                supported(protection in 0..1 || (protection < 0 && protection and 0x7ffffff8 == 0))
            }
            "lclr" -> {
                valid(size == 8L)
                supported(readUnsignedShort() == 0)
                zeroes(6)
            }
            "iOpa" -> {
                valid(size == 4L)
                supported(readUnsignedByte() == 255)
                zeroes(3)
            }
            else -> fail(ProjectIssue.FEATURES) // Includes groups, text, smart objects, effects and adjustment layers.
        }
        valid(filePointer == blockEnd)
        if (size % 2L != 0L) zeroes(1)
    }
    valid(filePointer == extraEnd)
    // A legacy non-ASCII Pascal string alone does not identify its character encoding.
    val name = unicode ?: legacyName.also { supported(it.all { byte -> byte >= 0 }) }.decodeToString()
    supported(name.none { it.code >= 0xfffe || it.code < 32 && it != '\t' && it != '\r' && it != '\n' })
    val layer = RasterLayer(name, flags and 2 == 0, opacity, protection < 0, blend, (flags or protection) and 1 != 0)
    return Record(layer, left, top, right - left, bottom - top, channels)
}

private fun RandomAccessFile.readLayer(record: Record, width: Int, height: Int): IntArray {
    val pixels = IntArray(width * height)
    if (record.channels.size == 3) {
        for (y in record.y until record.y + record.height) {
            val start = y * width + record.x
            pixels.fill(0xff000000.toInt(), start, start + record.width)
        }
    }
    for (channel in record.channels) {
        readRows(filePointer + channel.length, record.width, record.height) { row, bytes ->
            var offset = (record.y + row) * width + record.x
            for (b in bytes) {
                pixels[offset] = pixels[offset] or ((b.toInt() and 255) shl channel.shift)
                offset++
            }
        }
    }
    return pixels
}

private fun RandomAccessFile.readRows(end: Long, width: Int, rows: Int, consume: ((Int, ByteArray) -> Unit)?) {
    val row = ByteArray(width)
    when (readUnsignedShort()) {
        0 -> {
            valid(end - filePointer == rows.toLong() * width)
            if (consume == null) seek(end) else repeat(rows) { y ->
                readFully(row)
                consume(y, row)
            }
        }
        1 -> {
            valid(end - filePointer >= rows * 2L)
            val sizes = ByteBuffer.wrap(ByteArray(rows * 2).also { readFully(it) })
            val encoded = ByteArray(width * 2 + 128)
            repeat(rows) { y ->
                val length = sizes.short.toInt() and 0xffff
                valid(length in 1..encoded.size && length <= end - filePointer)
                readFully(encoded, 0, length)
                unpackRow(encoded, length, row)
                consume?.invoke(y, row)
            }
        }
        else -> fail(ProjectIssue.FEATURES)
    }
    valid(filePointer == end)
}

private fun unpackRow(input: ByteArray, length: Int, row: ByteArray) {
    var src = 0
    var dst = 0
    while (src < length) {
        val command = input[src++].toInt()
        if (command == -128) continue // PackBits no-op, sometimes used as an end marker.
        val count = abs(command) + 1
        valid(dst + count <= row.size)
        if (command < 0) {
            valid(src < length)
            row.fill(input[src++], dst, dst + count)
        } else {
            valid(src + count <= length)
            input.copyInto(row, dst, src, src + count)
            src += count
        }
        dst += count
    }
    valid(dst == row.size)
}

private fun RandomAccessFile.key(): String = ByteArray(4).also { readFully(it) }.decodeToString()

private fun RandomAccessFile.sectionEnd(parentEnd: Long): Long {
    val size = readInt().toLong() and 0xffffffffL
    valid(size <= parentEnd - filePointer)
    return filePointer + size
}

private fun RandomAccessFile.pascal(alignment: Int): ByteArray {
    val bytes = ByteArray(readUnsignedByte())
    readFully(bytes)
    zeroes((alignment - (bytes.size + 1) % alignment) % alignment)
    return bytes
}

private fun RandomAccessFile.zeroes(count: Int) {
    repeat(count) { valid(readUnsignedByte() == 0) }
}
