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

typealias PsdTransfer = RasterTransfer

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

private const val MASK_CHANNEL = -2

private data class Channel(val shift: Int, val length: Int)
private data class Bounds(val x: Int, val y: Int, val width: Int, val height: Int)
private data class UserMask(val bounds: Bounds, val black: Boolean, val enabled: Boolean)

private data class Record(
    val layer: RasterLayer,
    val bounds: Bounds,
    val mask: UserMask?,
    val divider: Int,
    val channels: List<Channel>,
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
    // Each group has a second, empty marker. Only real layers and user masks allocate planes.
    if (count > 2L * limits.maxLayers) fail(ProjectIssue.LIMIT)
    val records = List(count) { readRecord(infoEnd, width, height, limits.maxNameLength) }
    val dataBytes = records.sumOf { layer -> layer.channels.sumOf { it.length.toLong() } }
    valid(infoEnd - filePointer - dataBytes in 0L..3L)
    val document = layerTree(width, height, records, resources.active ?: records.lastIndex)
    limits.validate(document)
    if (width.toLong() * height * document.planeCount * 4 > Runtime.getRuntime().maxMemory() / 2) {
        fail(ProjectIssue.LIMIT)
    }
    beforeTransfer(document)
    val pixels = Array(document.layers.size) { IntArray(0) }
    val masks = if (records.any { it.mask != null }) arrayOfNulls<IntArray>(pixels.size) else null
    var index = 0
    for (record in records) {
        if (record.divider == 3) {
            // Only the bounding marker lacks a logical layer slot.
            for (channel in record.channels) readRows(filePointer + channel.length, 0, 0, null)
        } else {
            pixels[index] = readLayer(record, width, height, masks, index)
            index++
        }
    }
    zeroes((infoEnd - filePointer).toInt())
    valid(filePointer + 4 <= maskEnd)
    supported(readInt() == 0) // No global layer mask.
    // Krita appends an empty pattern list even for a document containing only paint layers.
    if (maskEnd - filePointer >= 12) {
        supported(key() == "8BIM" && key() == "Patt" && readInt() == 0)
    }
    supported(maskEnd - filePointer in 0L..3L)
    zeroes((maskEnd - filePointer).toInt())
    readRows(end, width, height * channels, null)
    valid(filePointer == end && length() == end)
    return PsdTransfer(document, pixels, resources.dpi, masks)
}

private class PsdResources(val active: Int?, val dpi: Int?)

/** Resource IDs carrying extra channels, selections or unknown features are intentionally excluded. */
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
            1039 -> {
                if (size > MAX_SRGB_PROFILE_BYTES) fail(ProjectIssue.LIMIT)
                checkSrgbProfile(ByteArray(size.toInt()).also { readFully(it) })
            }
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

/** PSD stores the end marker below a group's children and its folder above them. */
private fun layerTree(width: Int, height: Int, records: List<Record>, activeRecord: Int): RasterDocument {
    val layers = mutableListOf<RasterLayer>()
    var active = -1
    var depth = 0
    for ((index, record) in records.withIndex()) {
        when (record.divider) {
            3 -> {
                // At maximum layer depth an empty folder may still own a mask. It has
                // one more bounding marker, but no layer at that temporary depth.
                if (++depth > LayerNode.MAX_DEPTH + 1) fail(ProjectIssue.LIMIT)
                continue
            }
            1, 2 -> valid(--depth >= 0)
        }
        if (index == activeRecord) active = layers.size
        val layer = record.layer
        layers += layer.copy(node = layer.node.copy(depth = depth))
    }
    valid(depth == 0 && active >= 0)
    supported(layers.any { it.node.paint })
    return RasterDocument(width, height, layers, active)
}

private fun RandomAccessFile.bounds(width: Int, height: Int): Bounds {
    val top = readInt()
    val left = readInt()
    val bottom = readInt()
    val right = readInt()
    valid(bottom >= top && right >= left)
    supported(left >= 0 && top >= 0 && right <= width && bottom <= height)
    valid((right == left) == (bottom == top))
    return Bounds(left, top, right - left, bottom - top)
}

private fun RandomAccessFile.readUserMask(end: Long, width: Int, height: Int): UserMask? {
    val maskEnd = sectionEnd(end)
    if (maskEnd == filePointer) return null
    supported(maskEnd - filePointer == 20L)
    val bounds = bounds(width, height)
    val background = readUnsignedByte()
    supported(background == 0 || background == 255)
    val flags = readUnsignedByte()
    supported(flags and 0xfc == 0) // No inversion, density, feather or vector mask.
    zeroes(2)
    return UserMask(bounds, background == 0, flags and 2 == 0)
}

private fun RandomAccessFile.readRecord(end: Long, width: Int, height: Int, maxName: Int): Record {
    val bounds = bounds(width, height)
    val count = readUnsignedShort()
    supported(count in 3..5)
    val channels = List(count) {
        val shift = when (readShort().toInt()) {
            MASK_CHANNEL -> MASK_CHANNEL
            -1 -> 24
            0 -> 16
            1 -> 8
            2 -> 0
            else -> fail(ProjectIssue.FEATURES) // Real user masks and additional channels.
        }
        Channel(shift, readInt().also { valid(it >= 2) })
    }
    val shifts = channels.map { it.shift }.toSet()
    valid(shifts.size == count && shifts.containsAll(listOf(0, 8, 16)))
    valid(key() == "8BIM")
    val recordKey = key()
    supported(recordKey == "pass" || recordKey in psdBlends)
    var blendKey = recordKey
    val opacity = readUnsignedByte()
    supported(readUnsignedByte() == 0) // No clipping.
    val flags = readUnsignedByte()
    supported(flags and 0xe4 == 0)
    zeroes(1)
    val extraEnd = sectionEnd(end)
    if (extraEnd - filePointer > 64 * 1024) fail(ProjectIssue.LIMIT)
    val mask = readUserMask(extraEnd, width, height)
    valid((MASK_CHANNEL in shifts) == (mask != null))
    val rangesEnd = sectionEnd(extraEnd)
    supported(rangesEnd - filePointer <= 40 && (rangesEnd - filePointer) % 8 == 0L)
    while (filePointer < rangesEnd) supported(readInt() == 0x0000ffff) // Default blend-if ranges only.
    val legacyName = pascal(4)
    var unicode: String? = null
    var protection = 0
    var label = 0
    var divider = 0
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
                label = when (val value = readUnsignedShort()) {
                    in 0..6 -> value
                    7 -> 8 // Gray.
                    else -> fail(ProjectIssue.FEATURES)
                }
                zeroes(6)
            }
            "lsct" -> {
                supported(size == 4L || size == 12L || size == 16L)
                divider = readInt()
                supported(divider in 0..3)
                if (size >= 12L) {
                    valid(key() == "8BIM")
                    val mode = key()
                    if (divider == 1 || divider == 2) blendKey = mode else supported(mode == blendKey)
                }
                if (size == 16L) supported(readInt() == 0) // No scene groups.
            }
            "iOpa" -> {
                valid(size == 4L)
                supported(readUnsignedByte() == 255)
                zeroes(3)
            }
            else -> fail(ProjectIssue.FEATURES) // Includes text, smart objects, effects and adjustment layers.
        }
        valid(filePointer == blockEnd)
        if (size % 2L != 0L) zeroes(1)
    }
    valid(filePointer == extraEnd)
    // A legacy non-ASCII Pascal string alone does not identify its character encoding.
    val name = unicode ?: legacyName.also { supported(it.all { byte -> byte >= 0 }) }.decodeToString()
    supported(name.none { it.code >= 0xfffe || it.code < 32 && it != '\t' && it != '\r' && it != '\n' })
    val alphaLocked = (flags or protection) and 1 != 0
    if (divider == 0) {
        supported(flags and 16 == 0)
    } else {
        supported(bounds.width == 0 && !alphaLocked)
        // Folder RGB and alpha have only compression words. Channel -2 uses its own bounds.
        supported(channels.all { it.shift == MASK_CHANNEL || it.length == 2 })
        if (divider == 3) supported(mask == null && label == 0 && protection == 0)
    }
    // Accept the folder key in either location, never on paint or bounding records. A non-default
    // opacity can change the rendered PSD even though the Android pass-through model ignores it.
    val passThrough = blendKey == "pass"
    if (recordKey == "pass") supported(passThrough)
    val blend = if (passThrough) {
        supported(divider in 1..2 && mask == null && opacity == 255 && (recordKey == "norm" || recordKey == "pass"))
        "normal"
    } else psdBlends[blendKey] ?: fail(ProjectIssue.FEATURES)
    val node = LayerNode(
        kind = if (divider == 0) LayerKind.Paint else LayerKind.Group, passThrough = passThrough,
        maskEnabled = mask?.enabled, maskDefaultBlack = mask?.black == true,
    )
    val layer = RasterLayer(name, flags and 2 == 0, opacity, protection < 0, blend, alphaLocked, node, colorLabel = label)
    return Record(layer, bounds, mask, divider, channels)
}

private fun RandomAccessFile.readLayer(
    record: Record, width: Int, height: Int, masks: Array<IntArray?>?, index: Int,
): IntArray {
    val pixels = if (record.divider == 0) IntArray(width * height) else IntArray(0)
    val bounds = record.bounds
    if (record.channels.none { it.shift == 24 }) {
        for (y in bounds.y until bounds.y + bounds.height) {
            val start = y * width + bounds.x
            pixels.fill(0xff000000.toInt(), start, start + bounds.width)
        }
    }
    for (channel in record.channels) {
        val end = filePointer + channel.length
        if (channel.shift == MASK_CHANNEL) {
            val mask = checkNotNull(record.mask)
            val area = mask.bounds
            val coverage = IntArray(width * height)
            coverage.fill(if (mask.black) 0xff000000.toInt() else -1)
            readRows(end, area.width, area.height) { row, bytes ->
                var offset = (area.y + row) * width + area.x
                for (b in bytes) coverage[offset++] = 0xff000000.toInt() or ((b.toInt() and 255) * 0x010101)
            }
            checkNotNull(masks)[index] = coverage
        } else {
            readRows(end, bounds.width, bounds.height) { row, bytes ->
                var offset = (bounds.y + row) * width + bounds.x
                for (b in bytes) {
                    pixels[offset] = pixels[offset] or ((b.toInt() and 255) shl channel.shift)
                    offset++
                }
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
