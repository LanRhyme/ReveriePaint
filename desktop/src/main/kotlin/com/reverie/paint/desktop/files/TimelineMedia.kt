// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.model.AnimationCycleModel
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal val timelineMediaExtensions = DocumentFiles.imageExtensions + "mp4"
private const val MAX_IMPORT_BYTES = 384L * 1024 * 1024

/**
 * Transfers straight ARGB frames to a caller-owned staging transaction. The callback must copy
 * synchronously. Publish the staged keys only after this function returns successfully.
 */
internal fun decodeTimelineMedia(
    sources: List<FileVersion>,
    width: Int,
    height: Int,
    fps: Int,
    maxFrames: Int,
    task: TimelineTask,
    emit: (IntArray) -> Unit,
): Int = fileIO(FileError.DAMAGED) {
    task.checkActive()
    valid(sources.isNotEmpty())
    checkCanvas(width, height)
    val budget = minOf(maxFrames, Core.MAX_TOTAL_PIXELS / (width * height), AnimationCycleModel.MAX_EXPOSURES)
    if (fps !in 1..240 || sources.size > budget) fail(FileError.LIMIT)
    val inputs = sources.toList()
    var bytes = 0L
    for (source in inputs) {
        task.checkActive()
        source.checkCurrent()
        if (!Files.isRegularFile(source.path, NOFOLLOW_LINKS)) fail(FileError.CHANGED)
        val file = source.path.toFile()
        val extension = file.extension.lowercase()
        if (extension !in timelineMediaExtensions) fail(FileError.EXTENSION)
        supported(extension != "mp4" || inputs.size == 1)
        checkFileSize(file)
        bytes += source.sizeBytes ?: fail(FileError.CHANGED)
        if (bytes > MAX_IMPORT_BYTES) fail(FileError.LIMIT)
    }

    val output = TimelineMediaSink(width, height, fps, budget, task, emit)
    val single = inputs.singleOrNull()
    val kind = single?.path?.toFile()?.extension?.lowercase()
    try {
        if (single != null && kind == "mp4") {
            decodeTimelineVideo(single, output)
        } else {
            val animated = single != null && (kind == "gif" || kind == "webp") &&
                decodeAnimatedImage(single, kind, output)
            if (!animated) output.decodeImageSequence(inputs)
        }
    } catch (e: Exception) {
        // A file replaced mid-decode may also fail the codec's integrity checks.
        task.checkActive()
        inputs.forEach(FileVersion::checkCurrent)
        throw e
    }
    inputs.forEach {
        task.checkActive()
        it.checkCurrent()
    }
    output.finish()
}

private fun TimelineMediaSink.decodeImageSequence(inputs: List<FileVersion>) {
    begin(inputs.size)
    var decoded = 0L
    for (source in inputs) {
        task.checkActive()
        source.checkCurrent()
        val image = readRaster(source.path.toFile())
        source.checkCurrent()
        decoded += image.width.toLong() * image.height
        if (decoded > (1L shl 30)) fail(FileError.LIMIT)
        place(image)
        send()
    }
}

/** One reusable transfer buffer per import. A smaller image leaves transparent space to its right and below. */
internal class TimelineMediaSink(
    val width: Int, val height: Int, val fps: Int, val maxFrames: Int,
    val task: TimelineTask, private val emit: (IntArray) -> Unit,
) {
    private var total = 0
    private var sent = 0
    val canvas by lazy(LazyThreadSafetyMode.NONE) { BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB) }
    val pixels by lazy(LazyThreadSafetyMode.NONE) { (canvas.raster.dataBuffer as DataBufferInt).data }

    fun begin(count: Int) {
        valid(total == 0 && count > 0)
        if (count > maxFrames) fail(FileError.LIMIT)
        total = count
        task.report(0, total)
    }

    fun place(image: BufferedImage) {
        val w = minOf(width, image.width)
        val h = minOf(height, image.height)
        if (w < width || h < height) pixels.fill(0)
        image.getRGB(0, 0, w, h, pixels, 0, width)
    }

    fun send() {
        task.checkActive()
        valid(sent < total)
        emit(pixels)
        task.report(++sent, total)
    }

    fun finish(): Int {
        task.checkActive()
        valid(sent == total && sent > 0)
        return sent
    }
}
