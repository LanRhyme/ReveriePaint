// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

internal fun RasterTimeline.cycleAt(time: Int): AnimationCycle? =
    cycles.getOrNull(AnimationCycleModel.cycleAt(cycles, time))

internal fun RasterTimeline.cycleRange(selection: TimelineSelection?): IntRange {
    val times = selection?.ordered
    return if (times.isNullOrEmpty()) first..last else times.first()..times.last()
}

internal fun RasterTimeline.fitsPlayback(start: Int, end: Int): Boolean =
    AnimationCycleModel.expandedLength(start, end, cycles) in 1L..MAX_TIMELINE_EXPOSURES.toLong()

internal data class TimelineCyclePlan(
    val error: StringResource? = null, val count: Int? = null, val change: TimelineEdit.Cycles? = null,
)

/** A cycle is document-wide. Keep off-range cycles intact and reject edits that would trim another cycle. */
internal fun RasterTimeline.planCycle(
    start: Int?, end: Int?, plays: Int?, replacing: AnimationCycle? = null,
): TimelineCyclePlan {
    if (start == null || end == null || plays == null || start !in 0..MAX_TIMELINE_TIME ||
        end !in start..MAX_TIMELINE_TIME || plays !in 2..AnimationCycleModel.MAX_PLAYS ||
        (replacing != null && replacing !in cycles)
    ) return TimelineCyclePlan(Res.string.timeline_cycle_invalid)
    val rest = if (replacing != null) cycles - replacing else cycles
    if (rest.size >= AnimationCycleModel.MAX_CYCLES) return TimelineCyclePlan(Res.string.timeline_cycle_full)
    if (rest.any { it.startFrame <= end && it.endFrame >= start }) {
        return TimelineCyclePlan(Res.string.timeline_cycle_overlap)
    }
    val updated = (rest + AnimationCycle(start, end, plays)).sortedBy { it.startFrame }
    val count = AnimationCycleModel.expandedLength(first, last, updated)
    if (count !in 1L..MAX_TIMELINE_EXPOSURES.toLong()) return TimelineCyclePlan(Res.string.timeline_cycle_limit)
    val change = if (updated == cycles) null else TimelineEdit.Cycles(updated)
    return TimelineCyclePlan(count = count.toInt(), change = change)
}

/** Wall time for one expanded forward pass, rounded once so even 240 fps is visible. */
internal fun playbackSeconds(count: Int, fps: Int): String {
    val millis = (count * 1000L + fps / 2) / fps
    val fraction = (millis % 1000).toString().padStart(3, '0').trimEnd('0')
    return if (fraction.isEmpty()) (millis / 1000).toString() else "${millis / 1000}.$fraction"
}
