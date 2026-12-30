// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.resources.*

private const val MAX_IMPORT_FRAMES = 300
private const val NEW_TRACK_FPS = 12

/**
 * The picker runs after confirmation, so only the first possible overwrite is known here.
 * The host checks the actual decoded duration, pixel budget and playback range before publishing.
 */
internal class TimelineMediaRequest(
    private val source: TimelineTools,
    private val open: (Long, Int, Int) -> Unit,
) {
    val name = source.layer?.name.orEmpty()
    val time = source.timeline?.current ?: 0
    val fps = source.timeline?.fps ?: NEW_TRACK_FPS
    val videoFps = fps.coerceAtMost(60)
    val newTrack = source.track == null
    val limit = capacity()
    val blocked = when {
        source.storyboardTrack -> Res.string.storyboard_protected
        source.marker != null -> Res.string.timeline_media_static
        !source.editable -> Res.string.timeline_select_paint
        source.layer?.alphaLocked == true -> Res.string.timeline_media_alpha
        limit == 0 -> Res.string.timeline_limit
        else -> null
    }
    val firstOverlap: Int? = when {
        blocked != null -> null
        newTrack && time == 0 -> 0
        else -> source.track?.frames?.firstOrNull { it.time in time until time + limit }?.time
    }

    /** Replacing a key costs no additional slot. A new track preserves the original at time zero. */
    private fun capacity(): Int {
        if (time !in 0..MAX_TIMELINE_TIME) return 0
        val max = minOf(MAX_IMPORT_FRAMES, MAX_TIMELINE_TIME - time + 1)
        val timeline = source.timeline ?: return max
        val keys = source.track?.frames.orEmpty()
        var room = MAX_TIMELINE_KEYS - timeline.tracks.sumOf { it.frames.size }
        if (newTrack && time > 0) room--
        var count = 0
        while (count < max) {
            if (keys.binarySearchBy(time + count) { it.time } < 0) {
                if (room <= 0) break
                room--
            }
            count++
        }
        return count
    }

    fun ready(state: StudioState): Boolean = blocked == null && source.document === state.document &&
        source.timeline === state.animation.timeline && open === state.animation.onImportMedia && state.timelineReady()

    fun submit(state: StudioState, allowOverwrite: Boolean): Boolean {
        val layer = source.layer ?: return false
        if (!ready(state) || (firstOverlap != null && !allowOverwrite)) return false
        open(layer.id, time, fps)
        return true
    }
}

/** A cancelled or rejected import keeps any multi-selection and the previous notice. */
fun StudioState.timelineImported(count: Int) {
    if (count <= 0) return
    document.current?.let { animation.selection.clearLayer(it.id) }
    actions.show(Res.string.timeline_media_done, Res.drawable.ic_image, count)
}
