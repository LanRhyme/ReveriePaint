// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import javax.imageio.stream.ImageInputStream

internal const val MAX_IMAGE_METADATA = 2 * 1024 * 1024

/**
 * ImageIO decodes only the first frame of APNG and can return a raster despite a missing IEND
 * or a broken checksum. Only full-size RGBA8 layers and grayscale8 selections without metadata can be replaced.
 */
internal fun ImageInputStream.checkPng(
    width: Int = 0, height: Int = 0, reservedPaper: Boolean = false, selectionMask: Boolean = false,
    brushSource: Boolean = false, onOrientation: ((Int) -> Unit)? = null,
): Boolean {
    valid(readLong() == 0x89504e470d0a1a0auL.toLong())
    val buffer = ByteArray(32 * 1024)
    val type = ByteArray(4)
    val crc = CRC32()
    var chunks = 0
    var metadata = 0L
    var texts = 0
    var replaceable = true
    var orientation: Int? = null
    do {
        val length = readInt()
        valid(length >= 0)
        readFully(type)
        val tag = type.decodeToString()
        valid(tag.all { it in 'a'..'z' || it in 'A'..'Z' })
        valid((tag == "IHDR") == (chunks++ == 0))
        if (chunks > 32768) fail(FileError.LIMIT)
        if (selectionMask) supported(tag != "tRNS" && tag != "PLTE")
        when (tag) {
            "IHDR" -> valid(length == 13)
            "IEND" -> valid(length == 0)
            "IDAT" -> Unit
            "PLTE" -> valid(length in 3..768 && length % 3 == 0)
            "tRNS" -> valid(length in 1..256)
            "acTL", "fcTL", "fdAT" -> fail(FileError.FEATURES)
            "zTXt", "iTXt" -> if (++texts > 64) fail(FileError.LIMIT)
            else -> supported(tag.first() in 'a'..'z') // Unknown critical chunk.
        }
        if (tag != "IDAT") {
            metadata += length + 12L
            if (metadata > MAX_IMAGE_METADATA) fail(FileError.LIMIT)
            if (tag != "IHDR" && tag != "IEND") replaceable = false
        }
        crc.reset()
        crc.update(type)
        // A PNG eXIf chunk is a raw TIFF directory, without JPEG's APP1 prefix. Keep it together
        // only for brush imports, after applying the aggregate metadata limit above.
        val exif = brushSource && tag == "eXIf"
        val data = if (exif && length > buffer.size) ByteArray(length) else buffer
        var remaining = length
        while (remaining > 0) {
            val size = minOf(remaining, data.size)
            readFully(data, 0, size)
            crc.update(data, 0, size)
            remaining -= size
        }
        valid(readUnsignedInt() == crc.value)
        if (exif) {
            valid(orientation == null)
            orientation = if (length < 8) 1 else orientationTag(ByteBuffer.wrap(data, 0, length))
        } else if (tag == "IHDR") {
            val header = ByteBuffer.wrap(buffer)
            val w = header.int
            val h = header.int
            if (brushSource) brushSampleSize(w, h) else checkCanvas(w, h)
            val bits = header.get().toInt() and 255
            val colorType = header.get().toInt()
            supported(bits <= 8 || (brushSource && bits == 16 && colorType in setOf(0, 2, 4, 6)))
            val fullSize8 = w == width && h == height && bits == 8
            // A gray sample of 254 may round to sRGB white in getRGB. Only accept native RGB(A) paper.
            if (reservedPaper) supported(fullSize8 && (colorType == 2 || colorType == 6))
            if (selectionMask) {
                valid(w == width && h == height)
                supported(bits == 8 && colorType == 0)
            }
            replaceable = fullSize8 && colorType == (if (selectionMask) 0 else 6)
        }
    } while (tag != "IEND")
    valid(read() == -1)
    seek(0)
    if (orientation != null) onOrientation?.invoke(orientation)
    return replaceable
}

/** Read only the APP1 Exif orientation, before ImageIO discards JPEG metadata. */
internal fun ImageInputStream.jpegOrientation(): Int {
    valid(readUnsignedShort() == 0xffd8)
    try {
        while (streamPosition < MAX_IMAGE_METADATA) {
            valid(readUnsignedByte() == 0xff)
            var marker = readUnsignedByte()
            while (marker == 0xff) marker = readUnsignedByte()
            when (marker) {
                0xda, 0xd9 -> return 1 // Image data or EOI.
                0x01, in 0xd0..0xd7 -> continue // Standalone markers.
            }
            val length = readUnsignedShort() - 2
            valid(length >= 0)
            if (marker == 0xe1 && length >= 14) {
                val bytes = ByteArray(length)
                readFully(bytes)
                if (bytes.decodeToString(0, 6) == "Exif\u0000\u0000") {
                    return orientationTag(ByteBuffer.wrap(bytes, 6, length - 6).slice())
                }
            } else {
                skipBytes(length)
            }
        }
        fail(FileError.LIMIT)
    } finally {
        seek(0)
    }
}

internal fun orientationTag(tiff: ByteBuffer): Int {
    when (tiff.short.toInt()) {
        0x4949 -> tiff.order(ByteOrder.LITTLE_ENDIAN)
        0x4d4d -> tiff.order(ByteOrder.BIG_ENDIAN)
        else -> return 1
    }
    if (tiff.short.toInt() != 42) return 1
    val directory = tiff.int
    if (directory !in 8..tiff.limit() - 2) return 1
    val count = tiff.getShort(directory).toInt() and 0xffff
    if (count > (tiff.limit() - directory - 2) / 12) return 1
    repeat(count) { index ->
        val tag = directory + 2 + index * 12
        if (tiff.getShort(tag).toInt() != 0x0112) return@repeat
        if (tiff.getShort(tag + 2).toInt() != 3 || tiff.getInt(tag + 4) != 1) return 1
        return tiff.getShort(tag + 8).toInt().takeIf { it in 1..8 } ?: 1
    }
    return 1
}
