// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.AbrSampleReader
import com.reverie.paint.model.IMPORT_PATTERN_EDGE
import com.reverie.paint.model.MAX_BRUSH_PIPE_BYTES
import com.reverie.paint.model.decodeBrushTip
import java.awt.image.BufferedImage
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

internal data class ImportedTip(
    val name: String,
    val width: Int,
    val height: Int,
    val mask: ByteArray,
    val spacing: Float = .25f,
    val angle: Float = 0f,
)

internal val stampExtensions = listOf("gbr", "gih", "abr") + tipImageExtensions

private const val MAX_TIP_SIDE = 512
private const val MAX_TIP_NAME = 80
private const val GBR_MAGIC = 0x47494d50 // GIMP
private const val GBR_HEADER_SIZE = 28
private const val MAX_GBR_TITLE_BYTES = 4096

internal fun File.tipLabel() = tipName(nameWithoutExtension.ifBlank { "Brush" })

/** Preserve the input bytes of an animated tip. Actual frame validation happens before installation. */
internal fun readPipeFile(file: File): ByteArray = fileIO(FileError.DAMAGED) {
    checkFileSize(file)
    if (file.length() > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
    val data = file.inputStream().use { it.readNBytes(MAX_BRUSH_PIPE_BYTES + 1) }
    if (data.size > MAX_BRUSH_PIPE_BYTES) fail(FileError.LIMIT)
    data
}

/** Static masks only. Animated tips must pass through the linked asset store. */
@Throws(IOException::class)
internal fun readTips(file: File): List<ImportedTip> = fileIO(FileError.DAMAGED) {
    checkFileSize(file)
    val stem = file.tipLabel()
    when (file.extension.lowercase()) {
        in tipImageExtensions -> listOf(readImageTip(readBrushRaster(file), stem))
        "gbr" -> listOf(readGbr(file, stem))
        "abr" -> buildList {
            val base = file.abrBaseName()
            AbrSampleReader.readFile(file, base) { sample -> add(sample.asTip("$base ${size + 1}")) }
        }
        else -> fail(FileError.EXTENSION)
    }
}

internal fun File.abrBaseName() =
    tipName(nameWithoutExtension.ifBlank { "Brush" }).take(MAX_TIP_NAME - 6).dropLastWhile { it.isHighSurrogate() }

internal fun AbrSampleReader.Sample.asTip(fallback: String, requireInk: Boolean = true) =
    resizeTip(tipName(name.ifBlank { fallback }), width, height, data, spacing.toFloat(), requireInk)

private fun tipName(name: String): String {
    val value = name.trim().take(MAX_TIP_NAME).dropLastWhile { it.isHighSurrogate() }.trimEnd()
    valid(value.isNotEmpty() && value.none { it.isISOControl() })
    return value
}

internal fun readImageTip(source: BufferedImage, name: String): ImportedTip {
    val image = source.brushArgb()
    val w = image.width
    val h = image.height
    val mask = ByteArray(w * h)
    val row = IntArray(w)
    var transparent = false
    if (image.colorModel.hasAlpha()) {
        for (y in 0 until h) {
            image.getRGB(0, y, w, 1, row, 0, w)
            for (x in 0 until w) {
                val alpha = row[x] ushr 24
                if (alpha != 255) transparent = true
                mask[y * w + x] = alpha.toByte()
            }
        }
    }
    if (!transparent) {
        for (y in 0 until h) {
            image.getRGB(0, y, w, 1, row, 0, w)
            for (x in 0 until w) {
                val c = row[x]
                val r = (c ushr 16) and 255
                val g = (c ushr 8) and 255
                val luma = (299 * r + 587 * g + 114 * (c and 255) + 500) / 1000
                mask[y * w + x] = (255 - luma).toByte()
            }
        }
    }
    return resizeTip(name, w, h, mask, .25f)
}

private data class GbrHeader(val w: Int, val h: Int, val channels: Int, val name: String, val spacing: Float)

/** The shared preview decoder also accepts pipes. Imported GBRs must contain exactly one complete frame. */
private fun DataInputStream.readGbrHeader(length: Long): GbrHeader {
    val header = readInt()
    val version = readInt()
    val w = readInt()
    val h = readInt()
    val channels = readInt()
    supported(version == 1 || version == 2)
    supported(channels == 1 || (version == 2 && channels == 4))
    checkCanvas(w, h)
    val percent = if (version == 2) {
        valid(readInt() == GBR_MAGIC)
        readInt().also { spacing -> valid(spacing > 0) }
    } else 25
    val prefix = if (version == 2) GBR_HEADER_SIZE else 20
    valid(header in (prefix + 1)..(prefix + MAX_GBR_TITLE_BYTES))
    valid(length == header + w.toLong() * h * channels)
    val title = ByteArray(header - prefix).also(::readFully)
    valid(title.indexOf(0.toByte()) == title.lastIndex)
    val name = title.decodeToString(endIndex = title.lastIndex, throwOnInvalidSequence = true)
    return GbrHeader(w, h, channels, name, percent / 100f)
}

/** Keep the original resolution and straight RGBA for the library. Only the portable stamp is reduced to 512. */
internal fun readGbrImage(file: File): BufferedImage {
    val limit = IMPORT_PATTERN_EDGE * IMPORT_PATTERN_EDGE * 4 + GBR_HEADER_SIZE + MAX_GBR_TITLE_BYTES
    if (file.length() > limit) fail(FileError.LIMIT)
    val bytes = file.inputStream().use { it.readNBytes(limit + 1) }
    if (bytes.size > limit) fail(FileError.LIMIT)
    return readGbrImage(bytes)
}

internal fun readGbrImage(bytes: ByteArray): BufferedImage {
    val header = DataInputStream(bytes.inputStream()).readGbrHeader(bytes.size.toLong())
    if (maxOf(header.w, header.h) > IMPORT_PATTERN_EDGE) fail(FileError.LIMIT)
    val tip = decodeBrushTip(bytes, pipe = false, maxEdge = IMPORT_PATTERN_EDGE, grayscaleAsMask = true)
        ?: fail(FileError.DAMAGED)
    supported(tip.argb.any { it ushr 24 != 0 })
    return BufferedImage(tip.width, tip.height, BufferedImage.TYPE_INT_ARGB).apply {
        setRGB(0, 0, width, height, tip.argb, 0, width)
    }
}

private fun readGbr(file: File, fallback: String): ImportedTip = DataInputStream(file.inputStream().buffered()).use {
    val (w, h, channels, name, spacing) = it.readGbrHeader(file.length())
    val mask = ByteArray(w * h)
    if (channels == 1) {
        it.readFully(mask)
    } else {
        val row = ByteArray(w * 4)
        for (y in 0 until h) {
            it.readFully(row)
            for (x in 0 until w) mask[y * w + x] = row[x * 4 + 3]
        }
    }
    valid(it.read() == -1)
    resizeTip(tipName(name.ifBlank { fallback }), w, h, mask, spacing)
}

/** Area-average coverage so thin marks survive reduction without creating a second full-size raster. */
private fun resizeTip(
    name: String, w: Int, h: Int, data: ByteArray, spacing: Float, requireInk: Boolean = true,
): ImportedTip {
    val scale = minOf(1.0, MAX_TIP_SIDE.toDouble() / maxOf(w, h))
    val width = (w * scale).roundToInt().coerceAtLeast(1)
    val height = (h * scale).roundToInt().coerceAtLeast(1)
    val mask = resizeMask(data, w, h, width, height)
    if (requireInk) supported(mask.any { it != 0.toByte() })
    return ImportedTip(name, width, height, mask, spacing.coerceIn(.05f, 2f))
}

/** Coverage averaging also preserves narrow lines when an imported tip changes roundness. */
internal fun resizeMask(data: ByteArray, w: Int, h: Int, width: Int, height: Int): ByteArray =
    if (width == w && height == h) data else {
        val area = w * h
        ByteArray(width * height) { index ->
            val left = (index % width) * w
            val top = (index / width) * h
            var total = 0L
            for (sy in top / height..(top + h - 1) / height) {
                val dy = minOf(top + h, (sy + 1) * height) - maxOf(top, sy * height)
                for (sx in left / width..(left + w - 1) / width) {
                    val dx = minOf(left + w, (sx + 1) * width) - maxOf(left, sx * width)
                    total += (data[sy * w + sx].toInt() and 255).toLong() * dx * dy
                }
            }
            ((total + area / 2) / area).toByte()
        }
    }

/** GBR v2 stores a mask and integer spacing in percent. It has no rotation field. */
@Throws(IOException::class)
internal fun writeTip(file: File, tip: ImportedTip) = fileIO(FileError.WRITE) {
    if (!file.extension.equals("gbr", ignoreCase = true)) fail(FileError.EXTENSION)
    if (tip.width !in 1..MAX_TIP_SIDE || tip.height !in 1..MAX_TIP_SIDE) fail(FileError.LIMIT)
    require(tip.mask.size == tip.width * tip.height && tip.mask.any { it != 0.toByte() })
    require(tip.name.isNotBlank() && tip.name.length <= MAX_TIP_NAME && tip.name.none { it.isISOControl() })
    require(tip.spacing in .05f..2f && tip.angle in -180f..180f)
    val title = tip.name.trim().encodeToByteArray(throwOnInvalidSequence = true)
    atomicWrite(file) { stream ->
        val out = DataOutputStream(stream)
        out.writeInt(GBR_HEADER_SIZE + title.size + 1)
        out.writeInt(2)
        out.writeInt(tip.width)
        out.writeInt(tip.height)
        out.writeInt(1)
        out.writeInt(GBR_MAGIC)
        out.writeInt((tip.spacing * 100).roundToInt())
        out.write(title)
        out.writeByte(0)
        out.write(tip.mask)
    }
}
