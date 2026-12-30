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
internal class TimelineSource(
    val version: FileVersion, val preview: TimelinePreview, val canEditCopy: Boolean,
) : OpenResult

internal class TimelineCancelled : Exception()

/** Report at most one UI update per percent, but check cancellation at every decode and render. */
internal class TimelineTask(
    private val stopRequested: () -> Boolean = { false },
    private val publish: (Int, Int) -> Unit = { _, _ -> },
) {
    @Volatile private var cancelled = false
    private var lastPercent = -1

    fun cancel() {
        cancelled = true
    }

    fun checkActive() {
        if (cancelled || stopRequested()) throw TimelineCancelled()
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
        verifyFrame(frame.path)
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
            val key = timeline.exposureAt(track, time)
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

private typealias DrawExposure = (Int, IntArray, Int, Int) -> Unit

internal class ProjectTimeline(val preview: TimelinePreview, val revision: Long)

private fun renderPreview(
    sourceWidth: Int, sourceHeight: Int, timeline: RasterTimeline, task: TimelineTask, draw: DrawExposure,
    cameraEnabled: Boolean = true,
): TimelinePreview {
    val changes = timeline.changeTimes()
    val cap = sqrt(6_000_000.0 / changes.size).toInt().coerceAtMost(960)
    val (width, height) = AnimationPlaybackModel.proxySize(sourceWidth, sourceHeight, cap)
    val frames = ArrayList<ImageBitmap>(timeline.last - timeline.first + 1)
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val argb = (image.raster.dataBuffer as DataBufferInt).data
    task.report(0, changes.size)
    changes.forEachIndexed { index, time ->
        task.checkActive()
        draw(time, argb, width, height)
        val bitmap = image.toComposeImageBitmap()
        val end = changes.getOrNull(index + 1) ?: (timeline.last + 1)
        repeat(end - time) { frames.add(bitmap) }
        task.report(index + 1, changes.size)
    }
    return TimelinePreview(timeline, frames, sourceWidth, sourceHeight, cameraEnabled)
}

internal fun prepareTimeline(
    zip: ZipFile, project: RasterProject, timeline: RasterTimeline, task: TimelineTask,
): TimelinePreview {
    val doc = project.document
    lateinit var preview: TimelinePreview
    task.report(0, timeline.changeTimes().size)
    withRenderer(zip, project, timeline, task) { renderer ->
        preview = renderPreview(doc.width, doc.height, timeline, task, renderer::draw)
        renderer.finish()
    }
    return preview
}

private fun drawProject(time: Int, pixels: IntArray, width: Int, height: Int) {
    transfer(Core.renderTimelineAt(time, pixels, width, height))
}

internal fun previewProjectTimeline(
    task: TimelineTask, cameraEnabled: Boolean = true,
): ProjectTimeline = fileIO(FileError.TRANSFER) {
    val doc = Core.info()
    val timeline = Core.timeline() ?: fail(FileError.CHANGED)
    ProjectTimeline(renderPreview(doc.width, doc.height, timeline, task, ::drawProject, cameraEnabled), doc.revision)
}

private fun RasterTimeline.order(mode: AnimationPlaybackMode): IntArray {
    // Repeat the designated intervals before mirroring. The turnarounds each occur once.
    val forward = playbackTimes()
    if (mode != AnimationPlaybackMode.PING_PONG || forward.size < 3) return forward
    val size = forward.size * 2 - 2
    return IntArray(size) { i -> forward[if (i < forward.size) i else size - i] }
}

/** Project playback observes the complete layer stack without seeking the editor or growing history. */
internal fun exportProjectTimeline(
    source: ProjectTimeline, destination: FileVersion, mode: AnimationPlaybackMode, fps: Int, task: TimelineTask,
) = fileIO(FileError.WRITE) {
    val doc = Core.info()
    val timeline = source.preview.timeline
    if (doc.revision != source.revision || Core.timeline() != timeline) fail(FileError.CHANGED)
    val order = timeline.order(mode)
    task.checkActive()
    val changes = timeline.changeTimes()
    var lastChange = Int.MIN_VALUE
    encodeFrames(
        destination.path.toFile(), destination, doc.width, doc.height, order, fps, mode != AnimationPlaybackMode.ONCE,
        beforePublish = {
            task.checkActive()
            if (Core.info().revision != source.revision || Core.timeline() != timeline) fail(FileError.CHANGED)
        },
        progress = task::report,
        cameraAt = if (source.preview.cameraEnabled && timeline.camera.isNotEmpty()) timeline::cameraAt else null,
    ) { time, pixels, width, height ->
        task.checkActive()
        val index = changes.binarySearch(time)
        val change = if (index < 0) -index - 2 else index
        if (lastChange != change) drawProject(time, pixels, width, height)
        lastChange = change
    }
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
        val order = timeline.order(mode)
        task.checkActive()
        withRenderer(zip, project, timeline, task) { renderer ->
            encodeFrames(
                file, destination, doc.width, doc.height, order, fps, mode != AnimationPlaybackMode.ONCE,
                beforePublish = {
                    renderer.finish()
                    version.checkCurrent()
                },
                progress = task::report,
                cameraAt = if (timeline.camera.isNotEmpty()) timeline::cameraAt else null,
                draw = renderer::draw,
            )
        }
    }
}
