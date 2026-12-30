// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack

/** Batch timestamps are zero-based keys except for Clear and Paste, which address a timeline cell. */
enum class TimelineBatch(val code: Int) {
    Clear(0), Copy(1), Cut(2), Paste(3), Shift(4), Delete(5), Duplicate(6),
    AdjustExposure(7), SetDuration(8), RippleDelete(9), RippleDuration(10),
}

internal data class TimelineSelection(
    val layerId: Long, val track: RasterTrack, val selected: Set<Int>,
) {
    val ordered = track.frames.mapNotNull { it.time.takeIf(selected::contains) }

    fun matches(tools: TimelineTools): Boolean {
        val other = tools.track ?: return false
        return tools.layer?.id == layerId && other.layer == track.layer && (other === track ||
            (other.frames.size == track.frames.size && other.frames.indices.all { i ->
                other.frames[i].time == track.frames[i].time
            }))
    }

    fun duplicateStart(): Int {
        val end = ordered.last()
        return track.frames.firstOrNull { it.time > end }?.time ?: (end + 1)
    }
}

/** Selection belongs to one layer. Seeking, failed edits and temporary popups must not discard it. */
@Stable
internal class TimelineSelectionState {
    private var current by mutableStateOf<TimelineSelection?>(null)
    fun forTrack(tools: TimelineTools) = current?.takeIf { it.matches(tools) }

    fun enter(tools: TimelineTools) {
        val target = tools.layer ?: return
        val track = tools.track ?: return
        if (!tools.editable) return
        current = TimelineSelection(target.id, track, setOfNotNull(tools.exposure?.time))
    }

    fun exit() {
        current = null
    }

    fun clearLayer(id: Long) {
        if (current?.layerId == id) exit()
    }

    fun toggle(tools: TimelineTools, time: Int) {
        val selection = forTrack(tools) ?: return
        val key = selection.track.frameAt(time)?.time ?: return
        val times = selection.selected
        current = selection.copy(selected = if (key in times) times - key else times + key)
    }

    fun all(tools: TimelineTools, invert: Boolean = false) {
        val selection = forTrack(tools) ?: return
        val times = selection.track.frames.mapTo(mutableSetOf()) { it.time }
        if (invert) times.removeAll(selection.selected)
        current = selection.copy(selected = times)
    }

    fun applied(edit: TimelineEdit.Batch, timeline: RasterTimeline?) {
        val old = current ?: return
        if (old.layerId != edit.layerId || old.ordered != edit.times || edit.times.isEmpty()) return
        val track = timeline?.tracks?.firstOrNull { it.layer == old.track.layer } ?: return exit()
        val selected = when (edit.action) {
            TimelineBatch.Delete -> return exit()
            TimelineBatch.Shift, TimelineBatch.AdjustExposure -> {
                // These operations preserve the order of every key, including unselected ones.
                if (track.frames.size != old.track.frames.size) return exit()
                track.frames.indices.filter { old.track.frames[it].time in old.selected }
                    .mapTo(mutableSetOf()) { track.frames[it].time }
            }
            TimelineBatch.SetDuration -> edit.times.indices.mapTo(mutableSetOf()) {
                edit.times.first() + it * edit.value
            }
            TimelineBatch.Duplicate -> {
                val offset = old.duplicateStart() - edit.times.first()
                edit.times.mapTo(mutableSetOf()) { it + offset }
            }
            else -> return
        }
        val updated = TimelineSelection(old.layerId, track, selected)
        current = updated.takeIf { it.ordered.size == edit.times.size }
    }
}

/** Build requests from the same snapshot used by the buttons and confirmation text. */
internal class TimelineBatchTools(
    val source: TimelineTools, private val selection: TimelineSelection?, private val clipboard: Boolean,
) {
    private val timeline = source.timeline
    private val track = source.track
    private val owner = source.exposure
    private val target = timeline?.current ?: 0
    private val remaining = MAX_TIMELINE_KEYS - (timeline?.tracks?.sumOf { it.frames.size } ?: 0)
    val occupied = if (track == null) target == 0 else owner?.time == target
    val duration: Int? = if (track == null || owner == null) null else {
        val next = track.frames.firstOrNull { it.time > owner.time }
        next?.let { it.time - owner.time } ?: track.lastHold
    }
    val deletesAll get() = track != null && selection?.ordered?.size == track.frames.size

    fun edit(action: TimelineBatch, value: Int = 0): TimelineEdit.Batch? {
        val layer = source.layer ?: return null
        if (source.storyboardTrack && !action.preservesShotCount()) return null
        if (timeline == null || target !in 0..MAX_TIMELINE_TIME || !layer.supportsPaint ||
            layer.node.hasText || layer.node.maskSelected || (action != TimelineBatch.Copy && !source.editable)
        ) return null
        if (value != 0 && action != TimelineBatch.Shift && action != TimelineBatch.AdjustExposure &&
            action != TimelineBatch.SetDuration && action != TimelineBatch.RippleDuration
        ) return null
        val times = if (selection != null) {
            if (!selection.matches(source) || !validBatch(action, value, selection)) return null
            selection.ordered
        } else {
            val time = when (action) {
                TimelineBatch.Paste -> target.takeIf { clipboard && canInsertCell(clear = false) }
                TimelineBatch.Clear -> target.takeIf { track != null && canInsertCell(clear = true) }
                TimelineBatch.Copy, TimelineBatch.Cut, TimelineBatch.RippleDelete -> owner?.time
                TimelineBatch.RippleDuration -> owner?.time?.takeIf {
                    value in 1..MAX_TIMELINE_EXPOSURES && value != duration
                }
                else -> null
            } ?: return null
            listOf(time)
        }
        return TimelineEdit.Batch(layer.id, action, times, value)
    }

    private fun canInsertCell(clear: Boolean): Boolean {
        if (track == null) return source.enable() != null && (target == 0 || remaining >= 2)
        if (!occupied && source.blank()?.time != target) return false
        // Clearing the middle of a hold may need an extra key to restore the next exposure.
        val protect = clear && owner != null && track.frames.last().time > target &&
            track.frameAt(target + 1)?.time != target + 1
        return remaining >= (if (occupied) 0 else 1) + (if (protect) 1 else 0)
    }

    private fun validBatch(action: TimelineBatch, value: Int, selected: TimelineSelection): Boolean {
        val keys = selected.ordered
        if (keys.isEmpty()) return false
        val frames = selected.track.frames
        return when (action) {
            TimelineBatch.Delete -> true
            TimelineBatch.Duplicate -> remaining >= keys.size && value == 0 &&
                frames.last().time + selected.duplicateStart() - keys.first() <= MAX_TIMELINE_TIME
            TimelineBatch.Shift -> {
                // Leave enough room on the side of motion for keys pushed by this shift.
                val before = frames.binarySearchBy(keys.first()) { it.time }
                val after = frames.lastIndex - frames.binarySearchBy(keys.last()) { it.time }
                value != 0 && value in (before - keys.first())..(MAX_TIMELINE_TIME - keys.last() - after)
            }
            TimelineBatch.AdjustExposure -> value != 0 && value in -MAX_TIMELINE_EXPOSURES..MAX_TIMELINE_EXPOSURES
            TimelineBatch.SetDuration -> validSpacing(selected, value)
            else -> false
        }
    }

    /** An interval extension shifts intervening keys, but must never land on another key. */
    private fun validSpacing(selection: TimelineSelection, value: Int): Boolean {
        val times = selection.ordered
        if (times.size < 2 || value !in 1..MAX_TIMELINE_EXPOSURES) return false
        val end = times.first().toLong() + times.lastIndex.toLong() * value
        if (end > MAX_TIMELINE_TIME) return false
        val delta = maxOf(0, end.toInt() - times.last())
        val targets = mutableSetOf<Int>()
        var previous = -1
        var index = 0
        for (key in selection.track.frames) {
            val time = when {
                key.time in selection.selected -> times.first() + index++ * value
                key.time in times.first()..times.last() -> key.time + delta
                else -> key.time
            }
            if (!targets.add(time) || (source.storyboardTrack && time <= previous)) return false
            previous = time
        }
        return true
    }

    fun dispatch(state: StudioState, edit: TimelineEdit.Batch): Boolean {
        if (state.animation.selection.forTrack(source) != selection ||
            this.edit(edit.action, edit.value) != edit ||
            (edit.action == TimelineBatch.Paste && !state.animation.hasClipboard)
        ) return false
        return source.dispatch(state, edit)
    }
}
