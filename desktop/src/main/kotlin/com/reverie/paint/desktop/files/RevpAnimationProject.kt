// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.RasterDocument
import com.reverie.paint.document.RasterFormat
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterMetadata
import com.reverie.paint.document.RasterProject
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.revpCompatible
import java.io.File
import java.util.zip.ZipFile

internal fun RasterDocument.canEdit(timeline: RasterTimeline): Boolean =
    archiveCodec.limits.fitsDocument(width, height, planeCount, selections.size, timeline) &&
        layers.all { it.node.revpCompatible && it.blendMode in Core.BLEND_MODES }

/**
 * Desktop snapshots must be the exact exposure at the saved playhead. An Android input can use
 * a different snapshot layout and is never an in-place target. Always address tracks by row.
 */
private class AnimationTransfer(
    zip: ZipFile, val project: RasterProject, val timeline: RasterTimeline, private val task: TimelineTask,
) {
    val data = ProjectTransfer(project.document)
    private val reader = LayerReader(zip, RasterFormat.REVP, project)
    private val exposures = mutableMapOf<String, IntArray>()
    private val total = timeline.tracks.sumOf { it.frames.size }
    private var count = 0
    var writable = false
        private set

    init {
        supported(project.document.layers.all { it.blendMode in Core.BLEND_MODES && it.node.revpCompatible })
        if (!project.document.canEdit(timeline)) fail(FileError.LIMIT)
        // Motion can animate static layers without a single raster key. In that case the
        // complete layer transfer is the only progress unit. Keep the key count exact.
        task.report(0, maxOf(1, total))
        writable = reader.read(data, task::checkActive)
        if (project.editable) for (track in timeline.tracks) {
            val key = timeline.exposureAt(track, timeline.current)
            val pixels = data.pixels[track.layer]
            if (key == null) valid(pixels.all { it == 0 }) else exposures[key.path] = pixels
        }
    }

    private inline fun <T> consume(read: () -> T): T {
        task.checkActive()
        // Once native upload has completed, retain only playhead planes awaiting verification.
        if (count == 0) {
            data.pixels.fill(IntArray(0))
            data.masks.fill(null)
            data.selectionMasks.fill(ByteArray(0))
        }
        val result = read()
        task.report(++count, total)
        return result
    }

    fun frame(key: RasterKeyframe): IntArray = consume {
        val pixels = reader.readFrame(key.path) { if (!it) writable = false }
        exposures.remove(key.path)?.let { valid(it.contentEquals(pixels)) }
        pixels
    }

    fun verify(key: RasterKeyframe) {
        if (key.path in exposures) frame(key)
        else consume { writable = reader.verifyFrame(key.path) && writable }
    }

    fun finish() {
        valid(count == total && exposures.isEmpty())
        if (total == 0) task.report(1, 1) else task.checkActive()
    }
}

internal fun installAnimation(
    zip: ZipFile, project: RasterProject, timeline: RasterTimeline, task: TimelineTask, beforeInstall: () -> Unit,
): OpenedDocument {
    val upload = AnimationTransfer(zip, project, timeline, task)
    val data = upload.data
    data.checkAnimationPatterns(task)
    val doc = data.document
    transfer(Core.replaceTimeline(
        doc.width, doc.height, doc.layerInfo(), data.pixels, doc.active, data.masks,
        doc.selections, data.selectionMasks, timeline, upload::frame, data.vector,
    ) {
        upload.finish()
        beforeInstall()
    })
    if (project.metadata.pigmentMixing == true) transfer(Core.setPigmentMixing(true))
    return OpenedDocument(upload.writable, project.metadata, project.importedClonePixels, animated = true)
}

/** Gallery and overwrite checks share the same playhead and PNG checks as installation. */
internal fun verifyAnimation(
    zip: ZipFile, project: RasterProject, timeline: RasterTimeline, task: TimelineTask = TimelineTask(),
): Boolean {
    val check = AnimationTransfer(zip, project, timeline, task)
    for (track in timeline.tracks) for (key in track.frames) check.verify(key)
    check.finish()
    return check.writable
}

/** Saving to an owned version can also remove its last track or add its first one. */
internal fun checkTimelineTarget(file: File): RasterMetadata = archiveCodec.openRevp(file).use { zip ->
    val (project, timeline) = archiveCodec.readRevpProject(zip)
    if (!project.editable || project.document.layers.any { it.blendMode !in Core.BLEND_MODES }) {
        fail(FileError.SAVE_COPY)
    }
    if (timeline == null) {
        // A static REVP can gain a new track after it has been opened.
        if (!LayerReader(zip, RasterFormat.REVP, project).read(null)) fail(FileError.SAVE_COPY)
    } else if (!verifyAnimation(zip, project, timeline)) fail(FileError.SAVE_COPY)
    project.metadata
}
