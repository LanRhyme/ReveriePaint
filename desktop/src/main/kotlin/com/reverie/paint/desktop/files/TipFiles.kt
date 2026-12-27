// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.document.AbrSampleReader
import java.awt.color.ColorSpace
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

private const val MAX_TIP_SIDE = 512
private const val MAX_TIP_NAME = 80
private const val GBR_MAGIC = 0x47494d50 // GIMP
private const val GBR_HEADER_SIZE = 28

/** Mask import only. ABR presets, patterns and computed brushes are not evaluated. */
@Throws(IOException::class)
internal fun readTips(file: File): List<ImportedTip> = fileIO(FileError.DAMAGED) {
    checkFileSize(file)
    val stem = tipName(file.nameWithoutExtension.ifBlank { "Brush" })
    when (file.extension.lowercase()) {
        "png" -> listOf(readImageTip(readRaster(file, png = true), stem))
        "gbr" -> listOf(readGbr(file, stem))
        "abr" -> buildList {
            val base = stem.take(MAX_TIP_NAME - 6).dropLastWhile { it.isHighSurrogate() }
            AbrSampleReader.readFile(file, base) { sample ->
                val name = tipName(sample.name.ifBlank { "$base ${size + 1}" })
                add(resizeTip(name, sample.width, sample.height, sample.data, sample.spacing.toFloat()))
            }
        }
        else -> fail(FileError.EXTENSION)
    }
}

private fun tipName(name: String): String {
    val value = name.trim().take(MAX_TIP_NAME).dropLastWhile { it.isHighSurrogate() }.trimEnd()
    valid(value.isNotEmpty() && value.none { it.isISOControl() })
    return value
}

internal fun readImageTip(image: BufferedImage, name: String): ImportedTip {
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
        // Java's gray-to-sRGB conversion brightens midtones. Keep grayscale PNG samples as stored.
        val gray = image.colorModel.colorSpace.type == ColorSpace.TYPE_GRAY && image.sampleModel.getSampleSize(0) == 8
        for (y in 0 until h) {
            if (gray) image.raster.getSamples(0, y, w, 1, 0, row) else image.getRGB(0, y, w, 1, row, 0, w)
            for (x in 0 until w) {
                val c = row[x]
                val luma = if (gray) c else {
                    val r = (c ushr 16) and 255
                    val g = (c ushr 8) and 255
                    (299 * r + 587 * g + 114 * (c and 255) + 500) / 1000
                }
                mask[y * w + x] = (255 - luma).toByte()
            }
        }
    }
    return resizeTip(name, w, h, mask, .25f)
}

private fun readGbr(file: File, fallback: String): ImportedTip = DataInputStream(file.inputStream().buffered()).use {
    val header = it.readInt()
    val version = it.readInt()
    val w = it.readInt()
    val h = it.readInt()
    val channels = it.readInt()
    supported(version == 1 || version == 2)
    supported(channels == 1 || (version == 2 && channels == 4))
    checkCanvas(w, h)
    val percent = if (version == 2) {
        valid(it.readInt() == GBR_MAGIC)
        it.readInt().also { spacing -> valid(spacing > 0) }
    } else 25
    val prefix = if (version == 2) GBR_HEADER_SIZE else 20
    valid(header in (prefix + 1)..(prefix + 4096))
    valid(file.length() == header + w.toLong() * h * channels)
    val title = ByteArray(header - prefix).also(it::readFully)
    valid(title.indexOf(0.toByte()) == title.lastIndex)
    val name = title.decodeToString(endIndex = title.lastIndex, throwOnInvalidSequence = true)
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
    resizeTip(tipName(name.ifBlank { fallback }), w, h, mask, percent / 100f)
}

/** Area-average coverage so thin marks survive reduction without creating a second full-size raster. */
private fun resizeTip(name: String, w: Int, h: Int, data: ByteArray, spacing: Float): ImportedTip {
    val scale = minOf(1.0, MAX_TIP_SIDE.toDouble() / maxOf(w, h))
    val width = (w * scale).roundToInt().coerceAtLeast(1)
    val height = (h * scale).roundToInt().coerceAtLeast(1)
    val mask = if (scale == 1.0) data else {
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
    supported(mask.any { it != 0.toByte() })
    return ImportedTip(name, width, height, mask, spacing.coerceIn(.05f, 2f))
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
