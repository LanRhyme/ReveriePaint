// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.model.AnimationExportModel
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationGifPalette
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.awt.image.IndexColorModel
import java.awt.image.Raster
import java.io.OutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.metadata.IIOMetadata
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.stream.MemoryCacheImageOutputStream

internal fun writeGif(
    output: OutputStream,
    order: IntArray,
    exposures: Int,
    fps: Int,
    loop: Boolean,
    options: AnimationExportOptions?,
    checkActive: () -> Unit,
    render: (Int) -> BufferedImage,
) {
    val writer = ImageIO.getImageWritersByFormatName("gif").asSequence().firstOrNull() ?: fail(FileError.WRITE)
    try {
        val params = writer.defaultWriteParam.apply {
            if (canWriteProgressive()) progressiveMode = ImageWriteParam.MODE_DISABLED
        }
        val repeat = AnimationExportModel.normalizeGifRepeatCount(options?.gifRepeatCount, loop)
        val transparent = options?.backgroundPlan("gif")?.gifTransparent == true
        val dither = options?.gifDither == true
        MemoryCacheImageOutputStream(output).use { stream ->
            writer.output = stream
            writer.prepareWriteSequence(null)
            var elapsed = 0
            order.forEachIndexed { position, index ->
                val source = render(index)
                val image = if (transparent || dither) source.indexGif(transparent, dither, checkActive) else source
                val type = ImageTypeSpecifier(image)
                val metadata = writer.getDefaultImageMetadata(type, params)
                // Round absolute centiseconds, so e.g. 30 fps produces 3, 4, 3 instead of losing time every frame.
                val denominator = order.size.toLong() * fps
                val time = (position + 1L) * exposures * 100
                val end = ((time + denominator / 2) / denominator).toInt().coerceAtLeast(elapsed + 1)
                metadata.setFrameTiming(end - elapsed, if (position == 0) repeat else -1, transparent)
                writer.writeToSequence(IIOImage(image, null, metadata), params)
                stream.flushBefore(stream.streamPosition)
                elapsed = end
            }
            writer.endWriteSequence()
        }
    } finally {
        writer.dispose()
    }
}

/** Use the Android palette and Floyd–Steinberg mapping for transparent or dithered output. */
private fun BufferedImage.indexGif(transparent: Boolean, dither: Boolean, checkActive: () -> Unit): BufferedImage {
    val pixels = getRGB(0, 0, width, height, null, 0, width)
    val frame = AnimationGifPalette.quantize(pixels, width, height, transparent, dither) {
        checkActive()
        false
    } ?: fail(FileError.WRITE)
    val colors = IndexColorModel(8, 256, frame.palette, 0, false, if (transparent) 0 else -1)
    val data = DataBufferByte(frame.indices, frame.indices.size)
    val raster = Raster.createInterleavedRaster(data, width, height, width, 1, intArrayOf(0), null)
    return BufferedImage(colors, raster, false, null)
}

private fun IIOMetadata.setFrameTiming(delay: Int, repeat: Int, transparent: Boolean) {
    val name = nativeMetadataFormatName
    val root = getAsTree(name) as IIOMetadataNode
    val control = root.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
    control.setAttribute("delayTime", delay.toString())
    if (transparent) {
        // Clear even an opaque exposure so it cannot bleed through holes in the following frame.
        control.setAttribute("disposalMethod", "restoreToBackgroundColor")
        control.setAttribute("transparentColorFlag", "TRUE")
        control.setAttribute("transparentColorIndex", "0")
    }
    if (repeat >= 0) {
        val apps = IIOMetadataNode("ApplicationExtensions")
        apps.appendChild(IIOMetadataNode("ApplicationExtension").apply {
            setAttribute("applicationID", "NETSCAPE")
            setAttribute("authenticationCode", "2.0")
            userObject = byteArrayOf(1, repeat.toByte(), (repeat ushr 8).toByte())
        })
        root.appendChild(apps)
    }
    setFromTree(name, root)
}
