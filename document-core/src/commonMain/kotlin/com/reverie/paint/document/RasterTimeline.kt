// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

/** The layer snapshots in an animated archive represent a single instant, never a static import. */
data class RevpContents(val project: RasterProject, val timeline: RasterTimeline?)

/** The source path is an import locator only. A writer derives it again from the new layer tree. */
data class RasterKeyframe(val time: Int, val path: String = "", val tag: Int = 0)

data class RasterTrack(
    val layer: Int, val frames: List<RasterKeyframe>, val lastHold: Int = 1, val onion: Boolean = false,
) {
    init {
        require(layer >= 0 && lastHold > 0 && frames.isNotEmpty() && frames.first().time >= 0)
        require((1..frames.lastIndex).all { frames[it - 1].time < frames[it].time })
    }

    /** Before the first key the channel is empty. The final key remains exposed on longer timelines. */
    fun frameAt(time: Int): RasterKeyframe? {
        val index = frames.binarySearchBy(time) { it.time }
        return frames.getOrNull(if (index < 0) -index - 2 else index)
    }
}

/** Inclusive playback range. The saved playhead can lie outside a custom playback range. */
data class RasterTimeline(
    val fps: Int, val first: Int, val last: Int, val current: Int, val tracks: List<RasterTrack>,
    val ignoredAnnotations: Boolean = false,
    /** A custom interval stays fixed, even if it is one exposure or happens to match the engine default. */
    val customRange: Boolean = false,
) {
    init {
        require(fps in 1..240 && first >= 0 && last >= first && current >= 0 && tracks.isNotEmpty())
        require(tracks.map { it.layer }.distinct().size == tracks.size)
    }

    /** Render the opening exposure even if the range starts in the middle of a hold. */
    fun changeTimes(): List<Int> = buildSet {
        add(first)
        for (track in tracks) for (frame in track.frames) {
            if (frame.time in first..last) add(frame.time)
        }
    }.sorted()
}

/** Android pads row and time to minimum widths. A mask or reserved paper can shift every later path. */
internal fun revpFramePath(row: Int, time: Int): String =
    "frame_" + row.toString().padStart(3, '0') + "_" + time.toString().padStart(5, '0') + ".png"

fun RasterDocument.revpFramePath(useExistingPaper: Boolean, layer: Int, time: Int): String {
    valid(layer in layers.indices && time >= 0)
    val row = revpLayerIndices(useExistingPaper)[layer]
    valid(row > 0)
    return revpFramePath(row, time)
}
