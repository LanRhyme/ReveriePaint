// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.AnimationCameraModel
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.MotionEase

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
    val cycles: List<AnimationCycle> = emptyList(),
    /** Document coordinates, sampled at the source exposure after cycle expansion. */
    val camera: List<CameraKey> = emptyList(),
    /** Logical layer positions like [RasterTrack.layer], never engine IDs or physical archive rows. */
    val backgroundLayer: Int? = null,
    val foregroundLayer: Int? = null,
    /** Script text and its exposure references are metadata, never pixels in rendered frames. */
    val storyboard: RasterStoryboard? = null,
    /** Trimming and moving a clip share its original encoded source across snapshots. */
    val audio: List<RasterAudioClip> = emptyList(),
    /** Logical layer positions, including groups and static drawings with no raster track. */
    val motion: Map<Int, List<LayerPose>> = emptyMap(),
) {
    init {
        require(fps in 1..240 && first >= 0 && last >= first && current >= 0)
        require(tracks.isNotEmpty() || motion.isNotEmpty())
        require(tracks.map { it.layer }.distinct().size == tracks.size)
    }

    /** One pass before any whole-sequence playback mode. Check again if an editor owns mutable lists. */
    val playbackCount: Int get() = checkedPlaybackCount(first, last, cycles)

    fun playbackTimes(): IntArray {
        checkedPlaybackCount(first, last, cycles)
        return AnimationCycleModel.expand(first, last, cycles)
    }

    /** Marking a lone drawing keeps its original key and makes it visible before its start. */
    fun exposureAt(track: RasterTrack, time: Int): RasterKeyframe? =
        if (track.frames.size == 1 && (track.layer == backgroundLayer || track.layer == foregroundLayer)) {
            track.frames.single()
        } else track.frameAt(time)

    /** Null keeps the original pixels intact. Camera keys never split raster exposures. */
    fun cameraAt(time: Int): CameraKey? {
        if (camera.isEmpty()) return null
        val key = AnimationCameraModel.interpolate(camera, time)
        return key.takeUnless { AnimationCameraModel.isIdentity(it) }
    }

    /** Local pose before parent groups. Outside a keyed interval the nearest endpoint is held. */
    fun motionAt(layer: Int, time: Int): LayerPose? = AnimationMotionModel.at(motion[layer].orEmpty(), time)

    /** Render the opening exposure even if the range starts in the middle of a hold. */
    fun changeTimes(): List<Int> = buildSet {
        add(first)
        for (track in tracks) for (frame in track.frames) {
            if (frame.time in first..last) add(frame.time)
        }
        if (motion.isNotEmpty()) addMotionChanges()
    }.sorted()

    // Count overlapping interpolation intervals once, even with many animated groups. A held
    // segment only needs a new preview at its right key. Camera sampling stays independent.
    private fun MutableSet<Int>.addMotionChanges() {
        checkedPlaybackCount(first, last, cycles)
        val changes = IntArray(last - first + 2)
        for (keys in motion.values) {
            for (i in 1 until keys.size) {
                val a = keys[i - 1]
                val b = keys[i]
                if (b.frame <= first || a.frame >= last) continue
                if (a.tx == b.tx && a.ty == b.ty && a.angle == b.angle && a.scale == b.scale &&
                    a.px == b.px && a.py == b.py
                ) continue
                val start = if (a.ease == MotionEase.HOLD) b.frame else maxOf(first, a.frame + 1)
                if (start > last) continue
                changes[start - first]++
                changes[minOf(last, b.frame) - first + 1]--
            }
        }
        var running = 0
        for (time in first..last) {
            running += changes[time - first]
            if (running > 0) add(time)
        }
    }
}

/** Check every cycle even outside the custom playback range. Only overlapping times consume exposures. */
internal fun checkedPlaybackCount(first: Int, last: Int, cycles: List<AnimationCycle>): Int {
    valid(first >= 0 && last >= first)
    if (last > AnimationCycleModel.MAX_TIME || cycles.size > AnimationCycleModel.MAX_CYCLES) fail(ProjectIssue.LIMIT)
    var previous = -1
    for (cycle in cycles) {
        valid(cycle.startFrame > previous && cycle.startFrame <= cycle.endFrame && cycle.plays >= 2)
        if (cycle.endFrame > AnimationCycleModel.MAX_TIME || cycle.plays > AnimationCycleModel.MAX_PLAYS) {
            fail(ProjectIssue.LIMIT)
        }
        previous = cycle.endFrame
    }
    val count = AnimationCycleModel.expandedLength(first, last, cycles)
    if (count > AnimationCycleModel.MAX_EXPOSURES) fail(ProjectIssue.LIMIT)
    return count.toInt()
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
