// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterProject
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.studio.TimelinePreview
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.math.sqrt

/** An open preview owns only immutable proxies. No native document or source stream survives the task. */
internal class TimelineSource(val version: FileVersion, val preview: TimelinePreview) : OpenResult

internal class TimelineCancelled : Exception()

/** Report at most one UI update per percent, but check cancellation at every decode and render. */
internal class TimelineTask(private val publish: (Int, Int) -> Unit = { _, _ -> }) {
    @Volatile private var cancelled = false
    private var lastPercent = -1

    fun cancel() {
        cancelled = true
    }

    fun checkActive() {
        if (cancelled) throw TimelineCancelled()
    }

    fun report(done: Int, total: Int) {
        checkActive()
        val percent = 100 * done / total
        if (percent != lastPercent) {
            lastPercent = percent
            publish(done, total)
            checkActive()
        }
    }
}

/** Check unused keys too, including those outside a custom range or skipped by GIF sampling. */
internal fun LayerReader.checkFrames(
    timeline: RasterTimeline, visited: Set<String> = emptySet(), task: TimelineTask = TimelineTask(),
) {
    for (track in timeline.tracks) for (frame in track.frames) {
        if (frame.path in visited) continue
        task.checkActive()
        readFrame(frame.path)
    }
}

private class TimelineRenderer(
    private val reader: LayerReader, private val timeline: RasterTimeline, private val size: Int,
    private val task: TimelineTask,
) {
    private val loaded = IntArray(timeline.tracks.size) { Int.MIN_VALUE }
    private val visited = mutableSetOf<String>()

    /** The target buffer is retained across exposures. A hold can reuse the previous projection. */
    fun draw(time: Int, argb: IntArray, width: Int, height: Int) {
        task.checkActive()
        val indices = ArrayList<Int>()
        val updates = ArrayList<IntArray>()
        timeline.tracks.forEachIndexed { index, track ->
            val key = track.frameAt(time)
            val next = key?.time ?: -1
            if (loaded[index] == next) return@forEachIndexed
            task.checkActive()
            indices.add(track.layer)
            // Before a channel's first key, clear the saved playhead snapshot.
            updates.add(if (key == null) IntArray(size) else reader.readFrame(key.path).also { visited.add(key.path) })
            loaded[index] = next
        }
        if (updates.isNotEmpty()) {
            transfer(Core.renderTimelineFrame(indices.toIntArray(), updates.toTypedArray(), argb, width, height))
        }
    }

    fun finish() {
        reader.checkFrames(timeline, visited, task)
        task.checkActive()
    }
}

private fun withRenderer(
    zip: ZipFile, project: RasterProject, timeline: RasterTimeline, task: TimelineTask, block: (TimelineRenderer) -> Unit,
) {
    val data = ProjectTransfer(project.document)
    val doc = data.document
    supported(doc.layers.all { it.blendMode in Core.BLEND_MODES })
    val reader = LayerReader(zip, RasterFormat.REVP, project)
    reader.read(data, task::checkActive)
    task.checkActive()
    transfer(Core.withTimelineRenderer(doc.width, doc.height, doc.layerInfo(), data.pixels, doc.active, data.masks) {
        // The isolated compositor has copied the planes. Do not retain both snapshots while decoding keys.
        data.pixels.fill(IntArray(0))
        data.masks.fill(null)
        data.selectionMasks.fill(ByteArray(0))
        block(TimelineRenderer(reader, timeline, doc.width * doc.height, task))
    })
}

internal fun prepareTimeline(
    zip: ZipFile, project: RasterProject, timeline: RasterTimeline, task: TimelineTask,
): TimelinePreview {
    val changes = timeline.changeTimes()
    val doc = project.document
    val cap = sqrt(6_000_000.0 / changes.size).toInt().coerceAtMost(960)
    val (width, height) = AnimationPlaybackModel.proxySize(doc.width, doc.height, cap)
    val frames = ArrayList<ImageBitmap>(timeline.last - timeline.first + 1)
    task.report(0, changes.size)
    withRenderer(zip, project, timeline, task) { renderer ->
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val argb = (image.raster.dataBuffer as DataBufferInt).data
        changes.forEachIndexed { index, time ->
            renderer.draw(time, argb, width, height)
            val bitmap = image.toComposeImageBitmap()
            val end = changes.getOrNull(index + 1) ?: (timeline.last + 1)
            repeat(end - time) { frames.add(bitmap) }
            task.report(index + 1, changes.size)
        }
        renderer.finish()
    }
    return TimelinePreview(timeline, frames)
}

/** Reopen the same version and project at export resolution instead of upscaling a preview. */
internal fun exportTimeline(
    source: TimelineSource, file: File, destination: FileVersion?, mode: AnimationPlaybackMode, fps: Int,
    task: TimelineTask = TimelineTask(),
) = fileIO(FileError.DAMAGED) {
    val version = source.version
    version.checkCurrent()
    if (file.exists() && Files.isSameFile(file.toPath(), version.path)) fail(FileError.CHANGED)
    archiveCodec.openRevp(version.path.toFile()).use { zip ->
        val (project, timeline) = archiveCodec.readRevpProject(zip)
        if (timeline == null || timeline != source.preview.timeline) fail(FileError.CHANGED)
        val doc = project.document
        val count = timeline.last - timeline.first + 1
        val reverse = if (mode == AnimationPlaybackMode.PING_PONG) maxOf(0, count - 2) else 0
        val order = IntArray(count + reverse) { i ->
            if (i < count) timeline.first + i else timeline.last - 1 - (i - count)
        }
        task.report(0, order.size)
        withRenderer(zip, project, timeline, task) { renderer ->
            encodeFrames(
                file, destination, doc.width, doc.height, order, fps, mode != AnimationPlaybackMode.ONCE,
                beforePublish = {
                    renderer.finish()
                    version.checkCurrent()
                },
                progress = task::report,
                draw = renderer::draw,
            )
        }
    }
}
