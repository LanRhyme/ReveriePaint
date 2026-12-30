// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationExportModel
import com.reverie.paint.model.AnimationExportOptions
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.CameraKey
import java.awt.AlphaComposite
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.Channels
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageOutputStream

internal val animationExportExtensions = listOf("gif", "zip", "mp4", "webp")

private fun checkSequenceFormat(format: String, mix: TimelineAudioMix?, options: AnimationExportOptions?) {
    if (options?.valid() == false) fail(FileError.LIMIT)
    val extensions = if (mix == null) animationExportExtensions else timelineAudioExportExtensions
    if (format !in extensions) fail(FileError.EXTENSION)
}

/** Engine thread only. The caller supplies playback order, including any return leg. */
@Throws(IOException::class)
internal fun exportAnimation(
    file: File, indices: List<Int>, background: Int, fps: Int, loop: Boolean, destination: FileVersion? = null,
) = exportAnimation(file, indices, background, fps, loop, destination, TimelineTask())

@Throws(IOException::class)
internal fun exportAnimation(
    file: File, indices: List<Int>, background: Int, fps: Int, loop: Boolean, destination: FileVersion? = null,
    task: TimelineTask, options: AnimationExportOptions? = null,
) = exportAnimation(
    file, indices, background, fps, if (loop) AnimationPlaybackMode.LOOP else AnimationPlaybackMode.ONCE,
    destination, task, options,
)

/** The range indexes the forward list. Mirror only those chosen frames, never an already mirrored sequence. */
@Throws(IOException::class)
internal fun exportAnimation(
    file: File, indices: List<Int>, background: Int, fps: Int, mode: AnimationPlaybackMode,
    destination: FileVersion? = null, task: TimelineTask, options: AnimationExportOptions? = null,
): Unit = fileIO(FileError.WRITE) {
    task.checkActive()
    if (options?.valid() == false) fail(FileError.LIMIT)
    val info = Core.info()
    val layers = info.layers
    if (fps !in 1..30 || indices.size !in 1..2 * Core.MAX_LAYERS) fail(FileError.LIMIT)
    val range = options?.range ?: indices.indices
    if (range.last > indices.lastIndex) fail(FileError.LIMIT)
    val order = indices.subList(range.first, range.last + 1).toIntArray().withReturn(mode)
    if (order.size > 2 * Core.MAX_LAYERS) fail(FileError.LIMIT)
    if (background != -1 && layers.getOrNull(background)?.visible != true) fail(FileError.TRANSFER)
    if (order.any { it <= background || layers.getOrNull(it)?.visible != true }) fail(FileError.TRANSFER)
    val hide = options?.backgroundPlan(file.extension)?.hideBackgroundLayer == true
    encodeFrames(
        file, destination, info.width, info.height, order, fps, mode != AnimationPlaybackMode.ONCE,
        beforePublish = {
            task.checkActive()
            if (Core.info().revision != info.revision) fail(FileError.CHANGED)
        },
        progress = task::report, options = options, checkActive = task::checkActive,
    ) { index, argb, width, height ->
        task.checkActive()
        transfer(Core.renderAnimationFrame(index, if (hide) -1 else background, argb, width, height))
    }
}

/** Each turnaround occurs once. Timeline callers expand local drawing cycles first. */
internal fun IntArray.withReturn(mode: AnimationPlaybackMode): IntArray {
    if (mode != AnimationPlaybackMode.PING_PONG || size < 3) return this
    val count = size * 2 - 2
    return IntArray(count) { i -> this[if (i < size) i else count - i] }
}

/** Callers resolve the source range before passing exposures. The encoder owns sampling and output geometry. */
internal fun encodeFrames(
    file: File, destination: FileVersion?, sourceWidth: Int, sourceHeight: Int,
    exposures: IntArray, fps: Int, loop: Boolean, beforePublish: () -> Unit = {},
    progress: (Int, Int) -> Unit = { _, _ -> },
    cameraAt: ((Int) -> CameraKey?)? = null,
    mix: TimelineAudioMix? = null,
    options: AnimationExportOptions? = null,
    checkActive: () -> Unit = {},
    draw: (Int, IntArray, Int, Int) -> Unit,
) {
    val format = file.extension.lowercase()
    checkSequenceFormat(format, mix, options)
    if (fps !in 1..240 || exposures.size !in 1..2 * AnimationCycleModel.MAX_EXPOSURES ||
        sourceWidth !in 1..Core.MAX_SIDE || sourceHeight !in 1..Core.MAX_SIDE
    ) fail(FileError.LIMIT)
    val order = playbackOrder(format, exposures, fps)
    if (format == "wav") {
        val target = fileIO(FileError.WRITE) { FileVersion.observe(file, destination) }
        progress(0, order.size)
        return writeFrameSequence(target, order, fps, beforePublish = beforePublish, progress = progress, mix = mix)
    }
    val (width, height) = options?.dimensions(sourceWidth, sourceHeight, format) ?: when (format) {
        "gif" -> AnimationPlaybackModel.proxySize(sourceWidth, sourceHeight, 1280)
        "mp4", "mov" -> AnimationExportModel.exportDimensions(sourceWidth, sourceHeight, 1f, "mp4")
        "webp" -> AnimationPlaybackModel.proxySize(sourceWidth, sourceHeight, 3840)
        else -> sourceWidth to sourceHeight
    }
    checkCanvas(width, height)
    if (!AnimationExportOptions.fitsPixelBudget(format, width, height, order.size)) fail(FileError.LIMIT)

    val target = fileIO(FileError.WRITE) { FileVersion.observe(file, destination) }
    progress(0, order.size)
    // Native projections can only shrink. For tiny canvases stretch to the minimum H.264 block independently.
    val drawW = minOf(width, sourceWidth)
    val drawH = minOf(height, sourceHeight)
    val plan = options?.backgroundPlan(format)
    val fill = plan?.fillColor
    val paper = format == "gif" && plan?.gifTransparent != true && fill == null
    val camera = cameraAt?.let { TimelineCameraProjection(width, height, sourceWidth, paper) }
    val opaque = paper && camera == null
    val type = if (opaque) BufferedImage.TYPE_INT_RGB else BufferedImage.TYPE_INT_ARGB
    val image = BufferedImage(drawW, drawH, type)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    val output = if (drawW == width && drawH == height) image else BufferedImage(width, height, type)
    // Leave opaque WebP frames packed as ARGB so the JNI encoder can consume this same buffer.
    val flattened = fill?.let {
        val layout = if (format == "gif") BufferedImage.TYPE_INT_RGB else BufferedImage.TYPE_INT_ARGB
        BufferedImage(width, height, layout)
    }
    val scaler = if (output === image) null else output.createGraphics().apply {
        composite = AlphaComposite.Src
        setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
    }
    try {
        val duration = if (format == "gif") exposures.size else order.size
        writeFrameSequence(
            target, order, fps, loop, duration, beforePublish, progress,
            mix = mix, options = options, checkActive = checkActive,
        ) { index ->
            draw(index, argb, drawW, drawH)
            if (opaque) for (i in argb.indices) {
                argb[i] = AnimationExportModel.compositeOverBackground(argb[i], -1)
            }
            scaler?.drawImage(image, 0, 0, width, height, null)
            val scene = camera?.frame(output, cameraAt(index)) ?: output
            if (fill == null || flattened == null) return@writeFrameSequence scene

            // Fill after camera projection, including uncovered edges. Never tint a held source in place.
            val src = (scene.raster.dataBuffer as DataBufferInt).data
            val dst = (flattened.raster.dataBuffer as DataBufferInt).data
            for (i in dst.indices) {
                if (i % 65536 == 0) checkActive()
                dst[i] = AnimationExportModel.compositeOverBackground(src[i], fill)
            }
            flattened
        }
    } finally {
        scaler?.dispose()
    }
}

private fun playbackOrder(format: String, exposures: IntArray, fps: Int): IntArray {
    val count = AnimationExportOptions.encodedFrameCount(format, exposures.size, fps)
    return when {
        // Keep the original duration while sampling a GIF at up to 30 fps.
        count < exposures.size -> IntArray(count) { exposures[(it.toLong() * exposures.size / count).toInt()] }
        // A short MP4 repeats the complete sequence, including any return leg.
        count > exposures.size -> IntArray(count) { exposures[it % exposures.size] }
        else -> exposures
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
    mix: TimelineAudioMix? = null,
    options: AnimationExportOptions? = null,
    checkActive: () -> Unit = {},
    render: (Int) -> BufferedImage = { fail(FileError.TRANSFER) },
) {
    val format = target.path.toFile().extension.lowercase()
    checkSequenceFormat(format, mix, options)
    if (order.isEmpty() || exposures < order.size || fps !in 1..240) fail(FileError.LIMIT)
    val sound = mix?.let {
        if (exposures != order.size) fail(FileError.LIMIT)
        TimelineSoundtrack(it, order.size, fps, maxBytes)
    }
    atomicWriteChannel(target, beforePublish) { file ->
        val channel = FrameChannel(file, minOf(maxBytes, MAX_SEQUENCE_BYTES))
        var rendered = 0
        fun frame(index: Int) = render(index).also { progress(++rendered, order.size) }
        try {
            when (format) {
                "mov" -> writeMov(channel, order, fps, checkNotNull(sound), render, progress)
                "wav" -> checkNotNull(sound).writeWave(channel, progress)
                "mp4" -> writeMp4(channel, order, fps, ::frame)
                "webp" -> writeAnimatedWebp(channel, order, fps, loop, options, ::frame)
                else -> Channels.newOutputStream(channel).buffered().use { output ->
                    if (format == "gif") writeGif(output, order, exposures, fps, loop, options, checkActive, ::frame)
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
