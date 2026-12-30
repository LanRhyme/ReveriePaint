// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterAudioSource
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterProject
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationExportOptions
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
        if (updates.isNotEmpty() || timeline.motion.isNotEmpty()) {
            transfer(Core.renderTimelineFrame(indices.toIntArray(), updates.toTypedArray(), argb, width, height, time))
        }
    }

    fun finish() {
        reader.checkFrames(timeline, visited, task)
        task.checkActive()
    }
}

private fun withRenderer(
    zip: ZipFile, project: RasterProject, timeline: RasterTimeline, task: TimelineTask,
    hideBackground: Boolean = false, block: (TimelineRenderer) -> Unit,
) {
    val data = ProjectTransfer(project.document)
    val doc = data.document
    supported(doc.layers.all { it.blendMode in Core.BLEND_MODES })
    val reader = LayerReader(zip, RasterFormat.REVP, project)
    reader.read(data, task::checkActive)
    task.checkActive()
    val layers = doc.layerInfo().map {
        if (hideBackground && it.isBackground) it.copy(visible = false) else it
    }
    transfer(Core.withTimelineRenderer(
        doc.width, doc.height, layers, data.pixels, doc.active, data.masks, timeline.motion, data.vector,
    ) {
        // The isolated compositor has copied the planes. Do not retain both snapshots while decoding keys.
        data.pixels.fill(IntArray(0))
        data.masks.fill(null)
        data.selectionMasks.fill(ByteArray(0))
        data.vector.release()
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

/** The export projection changes neither the saved playback range nor the preview snapshot. */
private fun RasterTimeline.forExport(options: AnimationExportOptions?): RasterTimeline {
    if (options?.valid() == false) fail(FileError.LIMIT)
    val times = options?.range ?: return this
    return copy(first = times.first, last = times.last, customRange = true)
}

/** Project playback observes the complete layer stack without seeking the editor or growing history. */
internal fun exportProjectTimeline(
    source: ProjectTimeline, destination: FileVersion, mode: AnimationPlaybackMode, fps: Int, task: TimelineTask,
    decodedAudio: Map<RasterAudioSource, DecodedTimelineAudio> = emptyMap(),
    options: AnimationExportOptions? = null,
) = fileIO(FileError.WRITE) {
    val doc = Core.info()
    val snapshot = source.preview.timeline
    if (doc.revision != source.revision || Core.timeline() != snapshot) fail(FileError.CHANGED)
    val timeline = snapshot.forExport(options)
    val order = timeline.playbackTimes().withReturn(mode)
    task.checkActive()
    destination.checkCurrent()
    val format = destination.path.toFile().extension
    val mix = timeline.exportMix(format, mode, fps, task, decodedAudio)
    val hide = options?.backgroundPlan(format)?.hideBackgroundLayer == true
    val changes = timeline.changeTimes()
    var lastChange = Int.MIN_VALUE
    encodeFrames(
        destination.path.toFile(), destination, doc.width, doc.height, order, fps, mode != AnimationPlaybackMode.ONCE,
        beforePublish = {
            task.checkActive()
            if (Core.info().revision != source.revision || Core.timeline() != snapshot) fail(FileError.CHANGED)
        },
        progress = task::report,
        cameraAt = if (source.preview.cameraEnabled && timeline.camera.isNotEmpty()) timeline::cameraAt else null,
        mix = mix, options = options, checkActive = task::checkActive,
    ) { time, pixels, width, height ->
        task.checkActive()
        val index = changes.binarySearch(time)
        val change = if (index < 0) -index - 2 else index
        if (lastChange != change || timeline.motion.isNotEmpty()) {
            if (hide) transfer(Core.renderTimelineAt(time, pixels, width, height, true))
            else drawProject(time, pixels, width, height)
        }
        lastChange = change
    }
}

/** Reopen the same version and project at export resolution instead of upscaling a preview. */
internal fun exportTimeline(
    source: TimelineSource, file: File, destination: FileVersion?, mode: AnimationPlaybackMode, fps: Int,
    task: TimelineTask = TimelineTask(),
    decodedAudio: Map<RasterAudioSource, DecodedTimelineAudio> = emptyMap(),
    options: AnimationExportOptions? = null,
) = fileIO(FileError.DAMAGED) {
    val version = source.version
    version.checkCurrent()
    if (file.exists() && Files.isSameFile(file.toPath(), version.path)) fail(FileError.CHANGED)
    val target = fileIO(FileError.WRITE) { FileVersion.observe(file, destination) }
    val original = version.path.toFile()
    checkProjectSize(original)
    archiveCodec.openRevp(original).use { zip ->
        val (project, snapshot) = archiveCodec.readRevpProject(zip)
        if (snapshot == null || snapshot != source.preview.timeline) fail(FileError.CHANGED)
        val doc = project.document
        val timeline = snapshot.forExport(options)
        val order = timeline.playbackTimes().withReturn(mode)
        task.checkActive()
        val mix = timeline.exportMix(file.extension, mode, fps, task, decodedAudio)
        if (file.extension.equals("wav", ignoreCase = true)) {
            // A soundtrack needs no temporary native document or raster frame decompression.
            task.report(0, order.size)
            writeFrameSequence(
                target, order, fps, mix = mix, progress = task::report,
                beforePublish = {
                    task.checkActive()
                    version.checkCurrent()
                },
            )
            return@use
        }
        val hide = options?.backgroundPlan(file.extension)?.hideBackgroundLayer == true
        withRenderer(zip, project, timeline, task, hide) { renderer ->
            encodeFrames(
                file, target, doc.width, doc.height, order, fps, mode != AnimationPlaybackMode.ONCE,
                beforePublish = {
                    renderer.finish()
                    version.checkCurrent()
                },
                progress = task::report,
                cameraAt = if (timeline.camera.isNotEmpty()) timeline::cameraAt else null,
                mix = mix, options = options, checkActive = task::checkActive,
                draw = renderer::draw,
            )
        }
    }
}
