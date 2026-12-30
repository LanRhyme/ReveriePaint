// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.text.input.TextFieldValue
import com.reverie.paint.document.RasterStoryboard
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.model.SrtStoryboard

internal fun RasterTimeline.hasStoryboardBinding(index: Int) = storyboard?.layer == index

/** Legacy scripts have no frame list. An all-hidden single-frame script has no shots to isolate. */
internal fun RasterTimeline.usesStoryboardCel(index: Int): Boolean {
    val script = storyboard ?: return false
    return !hasStoryboardBinding(index) && markerAt(index) == null &&
        (script.frames.isEmpty() || script.frames.any { it >= 0 })
}

internal fun RasterTimeline.protectsStoryboard(index: Int) =
    storyboard?.singleFrame == true && hasStoryboardBinding(index)

/** A script is positional. A move across either neighbor would silently swap their captions. */
internal fun RasterTrack.keepsShotOrder(from: Int, to: Int): Boolean {
    val i = frames.binarySearchBy(from) { it.time }
    if (i < 0) return false
    return to > (frames.getOrNull(i - 1)?.time ?: -1) && to < (frames.getOrNull(i + 1)?.time ?: MAX_TIMELINE_TIME + 1)
}

/** The native shift and exposure operations move following keys when needed. They never overtake them. */
internal fun TimelineBatch.preservesShotCount() = when (this) {
    TimelineBatch.Copy, TimelineBatch.Shift, TimelineBatch.AdjustExposure, TimelineBatch.SetDuration,
    TimelineBatch.RippleDuration -> true
    TimelineBatch.Clear, TimelineBatch.Cut, TimelineBatch.Paste, TimelineBatch.Delete,
    TimelineBatch.Duplicate, TimelineBatch.RippleDelete -> false
}

internal fun StudioDocument.storyboardName(base: String): String {
    val taken = layers.mapTo(hashSetOf()) { it.name }
    if (base !in taken) return base
    return (2..taken.size + 1).firstNotNullOf { n -> "$base $n".takeUnless { it in taken } }
}

internal fun StudioState.importStoryboard(text: String?, base: String): Boolean {
    val open = animation.onImportStoryboard ?: return false
    if (!timelineReady() || (text != null && text.isBlank())) return false
    open(text, document.storyboardName(base))
    return true
}

/** Keep visible indices for the list, translating to original asset indices only at dispatch. */
internal class StoryboardShots(val board: RasterStoryboard, timeline: RasterTimeline) {
    val indices = board.visibleIndices
    val shots = board.shots(timeline)
    val mapped = shots.isNotEmpty() && shots.size == indices.size
    fun active(time: Int) = if (mapped) SrtStoryboard.findActiveFrameIndex(shots, time) else -1
    fun cue(position: Int) = indices.getOrNull(position)?.let { board.cues.getOrNull(it) }
}

/** All writes and jumps use the same immutable snapshot as the list and its confirmation text. */
internal class StoryboardActions(val source: TimelineTools, val list: StoryboardShots) {
    private val board = list.board
    private val timeline = source.timeline
    private val doc = source.document
    private val index = board.layer
    private val layer = index?.let { doc.layers.getOrNull(it) }
    val canWrite = index != null && layer != null && doc.unlocked(index) && !layer.node.maskSelected
    val canRemove = canWrite && board.singleFrame && list.mapped && index != null && doc.canEdit(index) &&
        layer?.supportsPixelActions == true && !layer.alphaLocked && timeline?.markerAt(index) == null
    val canSplit = canRemove && board.cues.size < SrtStoryboard.MAX_CUES && timeline != null &&
        timeline.tracks.sumOf { it.frames.size } < MAX_TIMELINE_KEYS

    fun seek(position: Int): TimelineEdit.Seek? {
        if (!list.mapped) return null
        val frame = list.shots.getOrNull(position)?.start ?: return null
        return TimelineEdit.Seek(frame, layer?.id)
    }

    fun caption(position: Int, text: String): TimelineEdit.Caption? {
        val cue = list.indices.getOrNull(position) ?: return null
        if (!canWrite || !text.canStoreCaption()) return null
        val clean = text.trim()
        if (clean.isEmpty() || clean == board.cues[cue].text) return null
        return TimelineEdit.Caption(cue, clean)
    }

    fun split(position: Int, value: TextFieldValue): TimelineEdit.SplitCaption? {
        val cue = list.indices.getOrNull(position) ?: return null
        if (!canSplit || value.composition != null || !value.text.canStoreCaption()) return null
        val caret = value.selection.start
        val text = value.text
        if (caret in 1 until text.length && text[caret - 1].isHighSurrogate() && text[caret].isLowSurrogate()) {
            return null
        }
        val left = text.substring(0, caret).trimStart()
        val right = text.substring(caret).trimEnd()
        // Preserve separator whitespace for an undo that rejoins the two halves.
        SrtStoryboard.splitCue(board.cues, cue, left, right) ?: return null
        return TimelineEdit.SplitCaption(cue, left, right)
    }

    fun remove(position: Int): TimelineEdit.RemoveCaption? =
        list.indices.getOrNull(position)?.takeIf { canRemove }?.let { TimelineEdit.RemoveCaption(it) }

    fun export(state: StudioState, cells: Int): Boolean {
        val save = state.animation.onExportStoryboard ?: return false
        if (!list.mapped || (cells != 4 && cells != 6) || !state.timelineReady() ||
            timeline !== state.animation.timeline || doc !== state.document
        ) return false
        save(cells)
        return true
    }
}

// Empty interior lines delimit SRT records. Reject them instead of producing a broken project asset.
internal fun String.canStoreCaption(): Boolean =
    length <= SrtStoryboard.MAX_BYTES && '\u0000' !in this && trim().lineSequence().none { it.isBlank() }
