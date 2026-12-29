// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.DocumentInfo
import com.reverie.paint.model.AuthorProfile
import com.reverie.paint.desktop.core.LayerInfo
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.io.OutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import javax.imageio.ImageWriteParam
import javax.imageio.stream.FileImageInputStream
import javax.imageio.stream.ImageInputStream
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.math.roundToInt

/** A missing physical resolution leaves the host's document DPI default in effect. */
internal fun readDocumentImage(file: File, withDpi: Boolean = false): Pair<BufferedImage, Int?> {
    val extension = file.extension.lowercase()
    if (extension in DocumentFiles.imageExtensions) {
        return decodeRaster(file, extension == "png", Core.MAX_SIDE, withDpi)
    }
    val decoded = readFlatExport(file, Core.MAX_SIDE)
    return checkNotNull(decoded.image) to decoded.dpi
}

internal fun importImage(file: File): Int? {
    val (image, dpi) = readDocumentImage(file, withDpi = true)
    val layer = LayerInfo(0, file.nameWithoutExtension, true, 255)
    val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
    transfer(Core.replaceDocument(image.width, image.height, listOf(layer), arrayOf(pixels), 0))
    return dpi
}

/** Inserts a flat image above the active layer in a single undoable edit. The save target never changes. */
internal fun importImageLayer(file: File, fit: Boolean) = fileIO(FileError.DAMAGED) {
    val extension = file.extension.lowercase()
    if (extension !in DocumentFiles.documentImageExtensions) fail(FileError.EXTENSION)
    checkFileSize(file)
    val info = Core.info()
    if (!archiveCodec.limits.fits(info.width, info.height, info.planeCount + 1)) fail(FileError.LIMIT)
    val source = readDocumentImage(file).first
    val image = if (fit) source.fittedTo(info.width, info.height) else source
    val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
    val x = (info.width - image.width) / 2
    val y = (info.height - image.height) / 2
    val name = file.nameWithoutExtension.ifBlank { file.name }
    transfer(Core.importLayer(name, pixels, image.width, image.height, x, y))
}

/** Apply the same image validation and orientation rules to documents and reference previews. */
internal fun readRaster(file: File, png: Boolean, maxEdge: Int = Core.MAX_SIDE): BufferedImage =
    decodeRaster(file, png, maxEdge, withDpi = false).first

private fun decodeRaster(file: File, png: Boolean, maxEdge: Int, withDpi: Boolean): Pair<BufferedImage, Int?> =
    FileImageInputStream(file).use { input ->
        val orientation = input.checkRaster(png)
        val dpi = if (withDpi) input.physicalDpi(png) else null
        orientImage(readImage(input, png).thumbnail(maxEdge), orientation) to dpi
    }

internal fun ImageInputStream.checkRaster(png: Boolean): Int {
    if (!png) return jpegOrientation()
    checkPng()
    return 1
}

internal fun orientImage(image: BufferedImage, orientation: Int): BufferedImage {
    if (orientation == 1) return image
    // Transpose and reflect integer coordinates so a phone photo needs no interpolation.
    val swap = orientation >= 5
    val width = if (swap) image.height else image.width
    val height = if (swap) image.width else image.height
    val flipX = orientation == 2 || orientation == 3 || orientation == 6 || orientation == 7
    val flipY = orientation == 3 || orientation == 4 || orientation == 7 || orientation == 8
    val result = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val argb = (result.raster.dataBuffer as DataBufferInt).data
    val row = IntArray(image.width)
    for (y in 0 until image.height) {
        image.getRGB(0, y, row.size, 1, row, 0, row.size)
        for (x in row.indices) {
            val u = if (swap) y else x
            val v = if (swap) x else y
            val dx = if (flipX) width - 1 - u else u
            val dy = if (flipY) height - 1 - v else v
            argb[dy * width + dx] = row[x]
        }
    }
    return result
}

/** Ask for bounds before allocating the raster. Never decode a hidden full-size image for a tiny canvas. */
internal fun readImage(
    input: ImageInputStream,
    png: Boolean,
    maxWidth: Int = Core.MAX_SIDE,
    maxHeight: Int = Core.MAX_SIDE,
): BufferedImage = withImageReader(input, png, maxWidth, maxHeight) { reader, _, _ -> reader.read(0) }

internal fun <T> withImageReader(
    input: ImageInputStream,
    png: Boolean,
    maxWidth: Int = Core.MAX_SIDE,
    maxHeight: Int = Core.MAX_SIDE,
    brushSource: Boolean = false,
    decode: (reader: ImageReader, width: Int, height: Int) -> T,
): T {
    val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: fail(FileError.DAMAGED)
    try {
        valid(reader.formatName.equals(if (png) "png" else "jpeg", ignoreCase = true))
        reader.addIIOReadWarningListener { _, _ -> fail(FileError.DAMAGED) }
        reader.setInput(input, true, true)
        val w = reader.getWidth(0)
        val h = reader.getHeight(0)
        if (brushSource) brushSampleSize(w, h) else checkCanvas(w, h)
        supported(w <= maxWidth && h <= maxHeight)
        val model = reader.getRawImageType(0)?.sampleModel
        supported(model == null || model.sampleSize.all { it <= 8 || (brushSource && png && it == 16) })
        return decode(reader, w, h)
    } finally {
        reader.dispose()
    }
}

internal fun renderTransfer(info: DocumentInfo): BufferedImage {
    val image = BufferedImage(info.width, info.height, BufferedImage.TYPE_INT_ARGB)
    transfer(Core.render((image.raster.dataBuffer as DataBufferInt).data))
    return image
}

internal fun writePng(
    out: OutputStream, image: BufferedImage, dpi: Int? = null, author: AuthorProfile? = null,
) {
    if (dpi == null && author?.forExport() == null) {
        // Layer PNGs in editable projects must remain free of ancillary metadata.
        if (!ImageIO.write(image, "png", out)) fail(FileError.WRITE)
    } else {
        writeBitmap(out, image, png = true, dpi = dpi, author = author?.forExport())
    }
}

internal fun writeJpeg(
    out: OutputStream, image: BufferedImage, dpi: Int? = null, author: AuthorProfile? = null,
) {
    // Match ReverieCore::exportJpg on transparent paper.
    val opaque = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
    val graphics = opaque.createGraphics()
    try {
        graphics.drawImage(image, 0, 0, Color.WHITE, null)
    } finally {
        graphics.dispose()
    }
    writeBitmap(out, opaque, png = false, dpi = dpi, author = author?.forExport())
}

private fun writeBitmap(
    out: OutputStream, image: BufferedImage, png: Boolean, dpi: Int?, author: AuthorProfile?,
) {
    val format = if (png) "png" else "jpeg"
    val writer = ImageIO.getImageWritersByFormatName(format).asSequence().firstOrNull() ?: fail(FileError.WRITE)
    try {
        val params = writer.defaultWriteParam
        if (!png) {
            params.compressionMode = ImageWriteParam.MODE_EXPLICIT
            params.compressionQuality = .9f
        }
        val metadata = if (dpi == null && author == null) null
        else writer.imageMetadata(image, params, png, dpi, author)
        MemoryCacheImageOutputStream(out).use {
            writer.output = it
            writer.write(null, IIOImage(image, null, metadata), params)
        }
    } finally {
        writer.dispose()
    }
}

internal fun BufferedImage.thumbnail(edge: Int): BufferedImage = fittedTo(edge, edge)

private fun BufferedImage.fittedTo(maxWidth: Int, maxHeight: Int): BufferedImage {
    val scale = minOf(maxWidth.toDouble() / width, maxHeight.toDouble() / height)
    if (scale >= 1) return this
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    return resizedRaster(w, h)
}

internal fun BufferedImage.resizedRaster(w: Int, h: Int): BufferedImage {
    val thumb = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
    val graphics = thumb.createGraphics()
    try {
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        graphics.drawImage(this, 0, 0, w, h, null)
    } finally {
        graphics.dispose()
    }
    return thumb
}
