// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.model.MAX_CANVAS_DPI
import com.reverie.paint.model.MIN_CANVAS_DPI
import java.awt.image.BufferedImage
import java.io.EOFException
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.ImageWriter
import javax.imageio.metadata.IIOMetadata
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.stream.ImageInputStream

private val supportedDpi = MIN_CANVAS_DPI..MAX_CANVAS_DPI
private const val HEADER_LIMIT = 2L * 1024 * 1024
private const val PHYS = 0x70485973
private const val IDAT = 0x49444154
private const val IEND = 0x49454e44
private const val JFIF = 0x4a464946

/**
 * Run after checkRaster on the same stream. Keep ImageIO's ignoreMetadata mode
 * and skip unrelated payloads without expanding compressed text or parsing Exif again.
 */
internal fun ImageInputStream.physicalDpi(png: Boolean): Int? {
    val limit = length().let { if (it < 0) HEADER_LIMIT else minOf(it, HEADER_LIMIT) }
    return try {
        val value = if (png) pngDpi(limit) else jpegDpi(limit)
        value?.takeIf { it in supportedDpi }
    } catch (_: EOFException) {
        null // The normal image decoder remains responsible for truncated input.
    } finally {
        seek(0)
    }
}

/** Both PNG and BMP store pixels per meter. PNG uses an unsigned 32-bit field. */
internal fun pixelsPerMeterToDpi(value: Long): Int? =
    ((value * 254 + 5000) / 10000).toInt().takeIf { it in supportedDpi }

private fun ImageInputStream.pngDpi(limit: Long): Int? {
    seek(8) // checkPng has already verified the signature, chunk lengths and CRCs.
    var dpi: Int? = null
    while (streamPosition <= limit - 8) {
        val size = readUnsignedInt()
        val type = readInt()
        if (type == IDAT || type == IEND) break
        val next = streamPosition + size + 4 // Includes CRC.
        if (next > limit) return null
        if (type == PHYS) {
            if (size != 9L || dpi != null) return null
            val x = readUnsignedInt()
            val y = readUnsignedInt()
            if (x != y || readUnsignedByte() != 1) return null
            dpi = pixelsPerMeterToDpi(x) ?: return null
        }
        seek(next)
    }
    return dpi
}

private fun ImageInputStream.jpegDpi(limit: Long): Int? {
    seek(2) // SOI. Only inspect a bounded prefix of application and comment segments.
    repeat(256) {
        if (streamPosition > limit - 4 || readUnsignedByte() != 0xff) return null
        var marker = readUnsignedByte()
        var padding = 0
        while (marker == 0xff) {
            if (++padding > 16 || streamPosition > limit - 3) return null
            marker = readUnsignedByte()
        }
        if (marker !in 0xe0..0xef && marker != 0xfe) return null
        val size = readUnsignedShort() - 2
        val next = streamPosition + size
        if (size < 0 || next > limit) return null
        if (marker == 0xe0 && size >= 14 && readInt() == JFIF && readUnsignedByte() == 0) {
            if (readUnsignedByte() != 1) return null // JFIF 1.x
            readUnsignedByte()
            val units = readUnsignedByte()
            val x = readUnsignedShort()
            val y = readUnsignedShort()
            val thumbWidth = readUnsignedByte()
            val thumbHeight = readUnsignedByte()
            if (x != y || size != 14 + 3 * thumbWidth * thumbHeight) return null
            return when (units) {
                1 -> x
                2 -> (x * 254 + 50) / 100 // Pixels per centimeter.
                else -> null // Unitless aspect ratio or unknown units.
            }
        }
        seek(next)
    }
    return null
}

internal fun ImageWriter.imageMetadata(
    image: BufferedImage, params: ImageWriteParam, png: Boolean, dpi: Int?, author: AuthorProfile?,
): IIOMetadata {
    if (dpi != null && dpi !in supportedDpi) fail(FileError.LIMIT)
    val type = ImageTypeSpecifier.createFromRenderedImage(image)
    val metadata = getDefaultImageMetadata(type, params) ?: fail(FileError.WRITE)
    val name = if (png) "javax_imageio_png_1.0" else "javax_imageio_jpeg_image_1.0"
    if (metadata.isReadOnly || metadata.nativeMetadataFormatName != name) fail(FileError.WRITE)
    if (png) {
        val root = IIOMetadataNode(name)
        if (dpi != null) {
            val perMeter = ((dpi * 10000 + 127) / 254).toString()
            root.appendChild(IIOMetadataNode("pHYs").apply {
                setAttribute("pixelsPerUnitXAxis", perMeter)
                setAttribute("pixelsPerUnitYAxis", perMeter)
                setAttribute("unitSpecifier", "meter")
            })
        }
        if (author != null) root.addPngCredit(author)
        metadata.mergeTree(name, root)
    } else {
        val root = metadata.getAsTree(name) as? IIOMetadataNode ?: fail(FileError.WRITE)
        if (dpi != null) {
            val jfif = root.getElementsByTagName("app0JFIF").item(0) as? IIOMetadataNode ?: fail(FileError.WRITE)
            jfif.setAttribute("resUnits", "1")
            jfif.setAttribute("Xdensity", dpi.toString())
            jfif.setAttribute("Ydensity", dpi.toString())
        }
        if (author != null) root.addJpegCredit(author)
        metadata.setFromTree(name, root)
    }
    return metadata
}
