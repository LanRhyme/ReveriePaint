// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.SrtImportException
import com.reverie.paint.model.SrtStoryboard

internal const val SINGLE_FRAME = "single-frame"

/** Defer resolving the physical track row until paper, masks, group order and paint channels are known. */
internal class RevpStoryboard(
    private val bytes: ByteArray,
    private val frames: List<Int>,
    private val fps: Int?,
    private val row: Int?,
    private val singleFrame: Boolean,
) {
    fun resolve(
        document: RasterDocument, tracks: List<RasterTrack>, positions: IntArray, defaultFps: Int, desktop: Boolean,
    ): RasterStoryboard {
        val cues = try {
            val text = SrtStoryboard.decode(bytes)
            if (frames.isEmpty()) SrtStoryboard.parseStored(text) else SrtStoryboard.parseMapped(text)
        } catch (error: SrtImportException) {
            if (error.reason == SrtImportException.Reason.TOO_LARGE) fail(ProjectIssue.LIMIT)
            fail(ProjectIssue.DAMAGED)
        }
        // Older Android projects did not persist a binding. Never pick one of several namesakes.
        // A stale explicit binding must not fall back to a different track after a deletion.
        val track = when {
            row == null -> tracks.singleOrNull { isLegacyStoryboardLayerName(document.layers[it.layer].name) }
            row > 0 -> tracks.singleOrNull { it.layer == positions.getOrNull(row) }
            else -> null
        }
        val board = RasterStoryboard(cues, frames, fps ?: defaultFps, track?.layer, singleFrame)
        val canonical = board.checkStoryboard()
        val resolved = board.followKeys(track)
        if (desktop) {
            // An in-place target must already have the complete, unambiguous desktop representation.
            valid(fps != null && (row == -1 || row != null && track != null))
            valid(canonical.contentEquals(bytes) && resolved == board)
        }
        return resolved
    }
}

internal fun Map<RevpTimelineAsset, ByteArray>.readStoryboard(): RevpStoryboard? {
    val bytes = get(RevpTimelineAsset.Script)
    fun text(asset: RevpTimelineAsset) = get(asset)?.decodeToString()
    val fps = text(RevpTimelineAsset.ScriptFps)?.assetInt(1)
    val row = text(RevpTimelineAsset.ScriptTrack)?.assetInt(-1)
    val layout = text(RevpTimelineAsset.ScriptLayout)
    val times = text(RevpTimelineAsset.ScriptFrames)
    if (bytes == null) {
        valid(fps == null && row == null && layout == null && times == null)
        return null
    }
    supported(layout == null || layout == SINGLE_FRAME)
    valid(layout != null || times == null)
    if (times != null && times.count { it == ',' } >= SrtStoryboard.MAX_CUES) fail(ProjectIssue.LIMIT)
    val frames = times?.split(',')?.map { it.assetInt(-1) }.orEmpty()
    return RevpStoryboard(bytes, frames, fps, row, layout != null)
}

/** Match Android after a resize. Never invent times on an incomplete track or revive -1 deletions. */
private fun RasterStoryboard.followKeys(track: RasterTrack?): RasterStoryboard {
    if (!singleFrame || track == null) return this
    val updated = mapping(track)?.cueTimes ?: return this
    return if (frames == updated) this else copy(frames = updated)
}

internal fun RasterStoryboard.forRevpSave(tracks: List<RasterTrack>): RasterStoryboard {
    checkStoryboard()
    val track = layer?.let { position ->
        tracks.singleOrNull { it.layer == position } ?: fail(ProjectIssue.DAMAGED)
    }
    return copy(cues = cues.toList(), frames = frames.toList()).followKeys(track)
}
