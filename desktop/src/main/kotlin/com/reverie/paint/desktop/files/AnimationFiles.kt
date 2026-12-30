// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AnimationExportModel
import com.reverie.paint.model.AnimationPlaybackModel
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.Channels
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.ImageWriteParam
import javax.imageio.metadata.IIOMetadata
import javax.imageio.metadata.IIOMetadataNode
import javax.imageio.stream.MemoryCacheImageOutputStream

/** Engine thread only. The caller supplies playback order, including any return leg. */
@Throws(IOException::class)
internal fun exportAnimation(
    file: File, indices: List<Int>, background: Int, fps: Int, loop: Boolean, destination: FileVersion? = null,
) {
    val info = Core.info()
    val layers = info.layers
    if (fps !in 1..30 || indices.size !in 1..2 * Core.MAX_LAYERS) fail(FileError.LIMIT)
    val order = indices.toIntArray()
    if (background != -1 && layers.getOrNull(background)?.visible != true) fail(FileError.TRANSFER)
    if (order.any { it <= background || layers.getOrNull(it)?.visible != true }) fail(FileError.TRANSFER)
    encodeFrames(file, destination, info.width, info.height, order, fps, loop) { index, argb, width, height ->
        transfer(Core.renderAnimationFrame(index, background, argb, width, height))
    }
}

/** Both the layer flipbook and time-based playback use the same encoder and atomic publication. */
internal fun encodeFrames(
    file: File, destination: FileVersion?, sourceWidth: Int, sourceHeight: Int,
    exposures: IntArray, fps: Int, loop: Boolean, beforePublish: () -> Unit = {},
    progress: (Int, Int) -> Unit = { _, _ -> },
    draw: (Int, IntArray, Int, Int) -> Unit,
) {
    val gif = when (file.extension.lowercase()) {
        "gif" -> true
        "zip" -> false
        else -> fail(FileError.EXTENSION)
    }
    if (fps !in 1..240 || exposures.isEmpty()) fail(FileError.LIMIT)
    val order = if (gif && fps > 30) {
        // Limit encoded frame count while keeping the source duration, including held exposures.
        val count = ((exposures.size.toLong() * 30 + fps / 2) / fps).toInt().coerceAtLeast(1)
        IntArray(count) { i -> exposures[(i.toLong() * exposures.size / count).toInt()] }
    } else exposures
    val (width, height) = if (gif) {
        AnimationPlaybackModel.proxySize(sourceWidth, sourceHeight, 1280)
    } else sourceWidth to sourceHeight
    checkCanvas(width, height)
    // One forward and one reverse traversal of the largest supported document.
    if (width.toLong() * height * order.size > 2L * Core.MAX_TOTAL_PIXELS) fail(FileError.LIMIT)

    val target = fileIO(FileError.WRITE) { FileVersion.observe(file, destination) }
    val type = if (gif) BufferedImage.TYPE_INT_RGB else BufferedImage.TYPE_INT_ARGB
    val image = BufferedImage(width, height, type)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    writeFrameSequence(target, order, fps, loop, exposures.size, beforePublish, progress) { index ->
        draw(index, argb, width, height)
        if (gif) for (i in argb.indices) argb[i] = AnimationExportModel.compositeOverBackground(argb[i], -1)
        image
    }
}

/** The renderer can reuse one image. A GIF's timing is based on all exposures, including skipped ones. */
internal fun writeFrameSequence(
    target: FileVersion,
    order: IntArray,
    fps: Int,
    loop: Boolean = true,
    exposures: Int = order.size,
    beforePublish: () -> Unit = {},
    progress: (Int, Int) -> Unit = { _, _ -> },
    zipName: (Int, Int) -> String = { i, digits -> (i + 1).toString().padStart(digits, '0') + ".png" },
    maxBytes: Long = MAX_SEQUENCE_BYTES,
    render: (Int) -> BufferedImage,
) {
    val format = target.path.toFile().extension.lowercase()
    if (format !in setOf("mp4", "gif", "zip")) fail(FileError.EXTENSION)
    if (order.isEmpty() || exposures < order.size || fps !in 1..240) fail(FileError.LIMIT)
    atomicWriteChannel(target, beforePublish) { file ->
        val channel = FrameChannel(file, maxBytes)
        var rendered = 0
        fun frame(index: Int) = render(index).also { progress(++rendered, order.size) }
        try {
            if (format == "mp4") {
                writeMp4(channel, order, fps, ::frame)
            } else {
                Channels.newOutputStream(channel).buffered().use { output ->
                    if (format == "gif") writeGif(output, order, exposures, fps, loop, ::frame)
                    else writePngSequence(output, order, zipName, ::frame)
                }
            }
        } catch (e: IOException) {
            // ImageIO wraps an exception from the stream in one or more IIOExceptions.
            if (channel.limitExceeded) fail(FileError.LIMIT, e)
            throw e
        }
    }
}

private fun writePngSequence(
    output: OutputStream, order: IntArray, name: (Int, Int) -> String, render: (Int) -> BufferedImage,
) {
    ZipOutputStream(output).use { zip ->
        zip.setLevel(Deflater.NO_COMPRESSION)
        val digits = maxOf(4, order.size.toString().length)
        order.forEachIndexed { position, index ->
            zip.putNextEntry(ZipEntry(name(position, digits)))
            // Keep only this frame's compressed output. ImageIO's default disk cache can outlive a failed write.
            val frame = render(index)
            MemoryCacheImageOutputStream(zip).use { stream ->
                if (!ImageIO.write(frame, "png", stream)) fail(FileError.WRITE)
            }
            zip.closeEntry()
        }
    }
}

private fun writeGif(
    output: OutputStream,
    order: IntArray,
    exposures: Int,
    fps: Int,
    loop: Boolean,
    render: (Int) -> BufferedImage,
) {
    val writer = ImageIO.getImageWritersByFormatName("gif").asSequence().firstOrNull() ?: fail(FileError.WRITE)
    try {
        val params = writer.defaultWriteParam.apply {
            if (canWriteProgressive()) progressiveMode = ImageWriteParam.MODE_DISABLED
        }
        val repeat = AnimationExportModel.normalizeGifRepeatCount(null, loop)
        MemoryCacheImageOutputStream(output).use { stream ->
            writer.output = stream
            writer.prepareWriteSequence(null)
            var elapsed = 0
            order.forEachIndexed { position, index ->
                val image = render(index)
                // Let ImageIO build a palette for each RGB frame.
                val type = ImageTypeSpecifier.createFromRenderedImage(image)
                val metadata = writer.getDefaultImageMetadata(type, params)
                // Round absolute centiseconds, so e.g. 30 fps produces 3, 4, 3 instead of losing time every frame.
                val denominator = order.size.toLong() * fps
                val time = (position + 1L) * exposures * 100
                val end = ((time + denominator / 2) / denominator).toInt().coerceAtLeast(elapsed + 1)
                metadata.setFrameTiming(end - elapsed, if (position == 0) repeat else -1)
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

private fun IIOMetadata.setFrameTiming(delay: Int, repeat: Int) {
    val name = nativeMetadataFormatName
    val root = getAsTree(name) as IIOMetadataNode
    val control = root.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode
    control.setAttribute("delayTime", delay.toString())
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
