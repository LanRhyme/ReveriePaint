// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationCycleModel.MAX_TIME
import com.reverie.paint.model.SrtCue
import com.reverie.paint.model.SrtImportException
import com.reverie.paint.model.SrtStoryboard
import com.reverie.paint.model.StoryboardFrame

/**
 * [cues] keeps the full script, including deleted shots and empty drafts. In single-frame mode
 * [frames] holds one key time per cue, or -1 for a deleted shot. An empty table means the archive
 * did not store one. Legacy timed captions use [fps] and the original millisecond timestamps.
 * [layer] uses [RasterTrack.layer] positions. A missing layer keeps the reference text readable.
 */
data class RasterStoryboard(
    val cues: List<SrtCue>,
    val frames: List<Int>,
    val fps: Int,
    val layer: Int?,
    val singleFrame: Boolean,
) {
    /** Index into the full script for each visible row. An unresolved binding hides no captions. */
    val visibleIndices: List<Int>
        get() = if (singleFrame && frames.size == cues.size) frames.indices.filter { frames[it] >= 0 }
        else cues.indices.toList()

    /** Empty when no unambiguous jump or PDF preview can be made. Never return a partial shot list. */
    fun shots(timeline: RasterTimeline): List<StoryboardFrame> {
        if (!singleFrame) {
            if (fps !in 1..240) return emptyList()
            val shots = try {
                SrtStoryboard.frames(cues, fps)
            } catch (_: SrtImportException) {
                return emptyList()
            }
            return if (shots.any { it.start !in 0..MAX_TIME }) emptyList() else shots
        }
        val track = timeline.tracks.firstOrNull { it.layer == layer } ?: return emptyList()
        val mapped = mapping(track) ?: return emptyList()
        if (!mapped.complete) return emptyList()
        return SrtStoryboard.resizedShots(
            mapped.visibleIndices.map(cues::get), mapped.visibleIndices.map(mapped.cueTimes::get), track.lastHold,
        )
    }

    internal fun mapping(track: RasterTrack): SrtStoryboard.FrameMapping? =
        SrtStoryboard.reconcileFrameMapping(cues.size, frames, visibleIndices, track.frames.map { it.time })

    /** Value validation only. The archive and editor also check the binding against the actual layer tree. */
    fun valid(): Boolean = try {
        checkStoryboard()
        true
    } catch (_: ProjectFormatException) {
        false
    }

    internal fun checkStoryboard(): ByteArray {
        if (cues.size > SrtStoryboard.MAX_CUES || frames.size > SrtStoryboard.MAX_CUES) fail(ProjectIssue.LIMIT)
        valid(cues.isNotEmpty() && fps in 1..240 && (layer == null || layer >= 0))
        valid(frames.isEmpty() || singleFrame && frames.size == cues.size)
        var previous = -1
        for (time in frames) {
            if (time == -1) continue
            if (time > MAX_TIME) fail(ProjectIssue.LIMIT)
            valid(time > previous)
            previous = time
        }
        var length = 0L
        var end = 0L
        for (cue in cues) {
            length += cue.text.length
            if (length > SrtStoryboard.MAX_BYTES) fail(ProjectIssue.LIMIT)
            valid(cue.startMs >= end && cue.endMs > cue.startMs && cue.endMs <= SrtStoryboard.MAX_TIMESTAMP_MS)
            valid('\u0000' !in cue.text)
            end = cue.endMs
        }
        // Check the canonical payload too. Numbering and timestamp headers can push a plain script
        // over budget. Internal blank lines and unpaired surrogates must not rewrite the caption.
        val bytes = SrtStoryboard.encode(cues)
        if (bytes.size > SrtStoryboard.MAX_BYTES) fail(ProjectIssue.LIMIT)
        try {
            valid(SrtStoryboard.parseStored(bytes.decodeToString()) == cues)
        } catch (_: SrtImportException) {
            fail(ProjectIssue.DAMAGED)
        }
        return bytes
    }
}
