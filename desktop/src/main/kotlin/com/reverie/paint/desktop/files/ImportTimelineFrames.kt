// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.files

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core

/**
 * Engine thread only. Keep all decoded images in an unpublished native track until the final
 * version and cancellation checks. The decoders may reuse their ARGB array on each call.
 */
internal fun importTimelineFrames(
    sources: List<FileVersion>, revision: Long, layerId: Long, start: Int, fps: Int,
    width: Int, height: Int, task: TimelineTask,
): Int = fileIO(FileError.TRANSFER) {
    task.checkActive()
    val limit = Core.beginTimelineMedia(revision, layerId, start, fps)
    if (limit < 0) fail(FileError.CHANGED)
    if (limit == 0) fail(FileError.LIMIT)
    try {
        val count = decodeTimelineMedia(sources, width, height, fps, limit, task) { frame ->
            task.checkActive()
            transfer(Core.stageTimelineMedia(frame))
        }
        task.checkActive()
        if (!Core.commitTimelineMedia(count)) fail(FileError.LIMIT)
        count
    } finally {
        Core.discardTimelineMedia()
    }
}
