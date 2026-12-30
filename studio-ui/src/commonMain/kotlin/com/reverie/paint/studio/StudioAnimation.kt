// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.document.RasterTrack
import com.reverie.paint.document.ShiftTraceState
import com.reverie.paint.model.AnimationCycle
import com.reverie.paint.model.AnimationCycleModel
import com.reverie.paint.model.AnimationPlaybackMode
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.AudioClip
import com.reverie.paint.model.CameraKey
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.TimelineViewMode

/** Zero-based document times. The host resolves stable layer IDs on the engine thread. */
sealed interface TimelineEdit {
    data class Seek(val time: Int, val layerId: Long? = null) : TimelineEdit
    /** Indices always address all stored cues, including hidden shots. */
    data class Caption(val index: Int, val text: String) : TimelineEdit
    data class SplitCaption(val index: Int, val left: String, val right: String) : TimelineEdit
    data class RemoveCaption(val index: Int) : TimelineEdit
    data object ClearStoryboard : TimelineEdit
    data class Key(
        val layerId: Long, val action: TimelineAction, val time: Int, val value: Int = 0,
    ) : TimelineEdit
    data class Settings(val fps: Int, val first: Int, val last: Int, val custom: Boolean) : TimelineEdit
    data class Cycles(val cycles: List<AnimationCycle>) : TimelineEdit
    data class Camera(val keys: List<CameraKey>) : TimelineEdit
    data class Motion(val layerId: Long, val keys: List<LayerPose>) : TimelineEdit
    /** Confirmed removal of a layer and all of its frames, including a group’s children. */
    data class DeleteTrack(val layerId: Long) : TimelineEdit
    /** Retained metadata in original order. Imports go through onImportAudio and the host owns all media. */
    data class Audio(val clips: List<AudioClip>) : TimelineEdit
    data class StaticLayer(val layerId: Long, val foreground: Boolean, val enabled: Boolean) : TimelineEdit
    data class Inbetween(
        val layerId: Long, val timeA: Int, val timeB: Int, val targetTime: Int = -1,
        val t: Float = .5f, val strokeColor: Int = 0xff000000.toInt(),
    ) : TimelineEdit
    data class PropagateColor(val layerId: Long, val fromTime: Int, val toTime: Int) : TimelineEdit
    data class FramesToLayers(
        val layerId: Long, val times: List<Int>, val groupName: String, val frameTemplate: String,
    ) : TimelineEdit {
        fun frameName(number: String): String = frameTemplate.replace("%1\$s", number)
    }
    data class Batch(
        val layerId: Long, val action: TimelineBatch, val times: List<Int>, val value: Int = 0,
    ) : TimelineEdit
}

/** Explicit wire codes keep the host contract independent of toolbar order. */
enum class TimelineAction(val code: Int) {
    Enable(0), Blank(1), Duplicate(2), Remove(3), Move(4), Tag(5), Hold(6), Onion(7), Copy(8),
}

internal const val MAX_TIMELINE_TIME = AnimationCycleModel.MAX_TIME
internal const val MAX_TIMELINE_EXPOSURES = AnimationCycleModel.MAX_EXPOSURES
internal const val MAX_TIMELINE_KEYS = 4096

@Stable
class StudioAnimationState {
    internal var pendingDeletion by mutableStateOf<TrackDeletion?>(null)
    private var snapshot by mutableStateOf<RasterTimeline?>(null)
    var timeline: RasterTimeline?
        get() = snapshot
        set(value) {
            if (snapshot !== value) pendingDeletion = null
            if (value == null) {
                mode = AnimationPlaybackMode.LOOP
                viewMode = TimelineViewMode.TIMELINE
                resetDocument()
                unsupportedAudioNames = emptySet()
                audioWaveforms = emptyMap()
            }
            snapshot = value
        }
    var onEdit by mutableStateOf<((TimelineEdit) -> Unit)?>(null)
    var onMotionPreview by mutableStateOf<MotionPreviewRequest?>(null)
    internal var motionEditor by mutableStateOf<Long?>(null)
    var onImportMedia by mutableStateOf<((layerId: Long, time: Int, fps: Int) -> Unit)?>(null)
    var onImportStoryboard by mutableStateOf<((text: String?, name: String) -> Unit)?>(null)
    var onExportStoryboard by mutableStateOf<((cells: Int) -> Unit)?>(null)
    var onImportAudio by mutableStateOf<(() -> Unit)?>(null)
    var unsupportedAudioNames by mutableStateOf<Set<String>>(emptySet())
    /** Whole-source peak envelopes, 0..1. UI windows sample the current trim without copying the recording. */
    var audioWaveforms by mutableStateOf<Map<String, List<Float>>>(emptyMap())
    var mode by mutableStateOf(AnimationPlaybackMode.LOOP)
    var viewMode by mutableStateOf(TimelineViewMode.TIMELINE)
    var showThumbnails by mutableStateOf(true)
    var thumbnailRevision by mutableLongStateOf(0L)
    var onThumbnail by mutableStateOf<TimelineThumbnailRequest?>(null)
    var onShiftFrame by mutableStateOf<ShiftFrameRequest?>(null)
    var onShiftTrace by mutableStateOf<((active: Boolean) -> Unit)?>(null)
    var shiftTrace by mutableStateOf(ShiftTraceState())
        internal set
    internal val tracing by derivedStateOf { shiftTrace.active }

    /** Called on document replacement only. A layer switch retains the alignment of both light tables. */
    fun clearShiftTrace() {
        shiftTrace = ShiftTraceState()
    }

    // Temporary preview and export override. Camera keys remain in the project when this is off.
    var cameraEnabled by mutableStateOf(true)
    var hasClipboard by mutableStateOf(false)
    internal val selection = TimelineSelectionState()

    // Timeline/X-sheet only. The layers dock has its own independent set.
    internal var collapsedGroups by mutableStateOf(emptySet<Long>())

    /** Layer IDs can repeat across projects. Seeks and layer changes must keep the current folds. */
    fun resetDocument() {
        collapsedGroups = emptySet()
        cameraEnabled = true
        clearShiftTrace()
        clearSelection()
    }

    fun clearSelection() {
        motionEditor = null
        pendingDeletion = null
        selection.exit()
    }

    /** Called by the host only after the edited track has been published. */
    fun batchApplied(edit: TimelineEdit.Batch) {
        selection.applied(edit, timeline)
    }

    // The drawing preference survives changing projects. The host applies it before the first brush dab.
    var manualKeyframes by mutableStateOf(false)
    var onManualKeyframes by mutableStateOf<((Boolean) -> Unit)?>(null)
    var onionSkin by mutableStateOf(false)
    var onionSettings by mutableStateOf(OnionSettings())
    var onOnionChange by mutableStateOf<((Boolean, OnionSettings) -> Unit)?>(null)

    fun toggleOnion() {
        if (timeline != null) onOnionChange?.invoke(!onionSkin, onionSettings)
    }

    fun applyOnion(settings: OnionSettings) {
        if (timeline != null) onOnionChange?.invoke(true, settings)
    }

    fun projection(document: StudioDocument): FrameProjection? =
        if (tracing) null else timeline?.let { onionSettings.timelineProjection(it, document, onionSkin) }

    /** Previous/next step through exposures, including holds and time outside a custom playback range. */
    fun destination(command: Command): Int? = timeline?.let { destination(command, it) }

    fun destination(command: Command, snapshot: RasterTimeline): Int? {
        val time = snapshot.current
        return when (command) {
            Command.FirstFrame -> snapshot.first
            Command.LastFrame -> snapshot.last
            Command.PreviousFrame -> time - 1
            Command.NextFrame -> time + 1
            else -> return null
        }.takeIf { it != time && it in 0..MAX_TIMELINE_TIME }
    }

    internal fun beforeFirstKey(document: StudioDocument): Boolean {
        val snapshot = timeline ?: return false
        if (snapshot.markerAt(document.active) != null) return false
        val track = snapshot.tracks.firstOrNull { it.layer == document.active } ?: return false
        return snapshot.current < track.frames.first().time
    }
}

internal fun StudioState.timelineReady() = animation.onEdit != null && layerShortcutReady() &&
    !lasso.active && !layerOpacity.dragging && flipbook.display.solo == null

internal fun RasterTimeline.automaticRange(): IntRange = includeMotion(
    AnimationPlaybackModel.computeAutoPlaybackRange(
        tracks.associate { it.layer to it.frames.map(RasterKeyframe::time) },
        tracks.associate { it.layer to it.lastHold }, fallbackLength = 1,
    ),
)

internal fun timelineSettings(fps: Int?, first: Int?, last: Int?, custom: Boolean): TimelineEdit.Settings? {
    if (fps == null || fps !in 1..240 || first == null || last == null || first !in 0..MAX_TIMELINE_TIME ||
        last !in first..MAX_TIMELINE_TIME || last - first >= MAX_TIMELINE_EXPOSURES
    ) return null
    return TimelineEdit.Settings(fps, first, last, custom)
}

private fun RasterTrack.vacantAtOrAfter(time: Int): Int? {
    var target = time
    var index = frames.binarySearchBy(time) { it.time }
    while (index in frames.indices && frames[index].time == target) {
        if (target >= MAX_TIMELINE_TIME) return null
        index++
        target++
    }
    return target.takeIf { it in 0..MAX_TIMELINE_TIME }
}

/** Resolve operations against the active drawing and the key that owns the current exposure. */
internal class TimelineTools(
    val document: StudioDocument,
    val timeline: RasterTimeline?,
    /** A context action can target a different cell without moving the playhead or replacing the snapshot. */
    val time: Int = timeline?.current ?: 0,
) {
    val layer = document.current
    val marker = timeline?.markerAt(document.active)
    val storyboardTrack = timeline?.protectsStoryboard(document.active) == true
    // Keep any underlying key in the snapshot for save and clear, out of reach of per-frame actions.
    val track = timeline?.tracks?.firstOrNull { it.layer == document.active }?.takeIf { marker == null }
    val exposure = track?.frameAt(time)
    val editable = marker == null && layer != null && layer.node.paint && layer.supportsPixelActions &&
        document.canEdit(document.active)
    private val room = !storyboardTrack && (timeline?.tracks?.sumOf { it.frames.size } ?: 0) < MAX_TIMELINE_KEYS
    val insertion = track?.vacantAtOrAfter(time)
    val canCopy get() = editable && room && exposure != null

    private fun key(action: TimelineAction, time: Int, value: Int = 0) =
        layer?.takeIf { editable }?.let { TimelineEdit.Key(it.id, action, time, value) }

    /** Predict the automatic bounds without copying the key list or mutating the snapshot. */
    fun fitsRange(target: Int, moving: Boolean = false, hold: Int? = null): Boolean {
        if (timeline == null || timeline.customRange) return true
        val removed = if (moving) exposure?.time else null
        val keys = track?.frames
        var first = minOf(target, keys?.firstOrNull { it.time != removed }?.time ?: target)
        val end = maxOf(target, keys?.lastOrNull { it.time != removed }?.time ?: target)
        var last = end + (hold ?: track?.lastHold ?: 1) - 1
        for (other in timeline.tracks) {
            if (other === track) continue
            first = minOf(first, other.frames.first().time)
            last = maxOf(last, other.frames.last().time + other.lastHold - 1)
        }
        val range = timeline.includeMotion(first..last)
        return range.last <= MAX_TIMELINE_TIME && timeline.fitsPlayback(range.first, range.last)
    }

    /** A pinned reference is a track property. Toggling it must not select the layer or move the playhead. */
    fun toggleOnion(index: Int): TimelineEdit.Key? {
        if (timeline?.markerAt(index) != null) return null
        val target = document.layers.getOrNull(index) ?: return null
        val channel = timeline?.tracks?.firstOrNull { it.layer == index } ?: return null
        if (!target.supportsPaint || target.node.hasText || !document.unlocked(index)) return null
        return TimelineEdit.Key(target.id, TimelineAction.Onion, time, if (channel.onion) 0 else 1)
    }

    fun enable() = if (track == null && room && fitsRange(0)) key(TimelineAction.Enable, 0) else null

    fun blank() = insertion?.takeIf { room && fitsRange(it) }?.let { key(TimelineAction.Blank, it) }

    fun duplicate(): TimelineEdit.Key? {
        if (insertion == null || exposure == null || !canCopy || !fitsRange(insertion)) return null
        // Skip consecutive keys without accidentally cloning the *last* key in the run.
        return if (track?.frameAt(insertion - 1) == exposure) key(TimelineAction.Duplicate, insertion)
        else key(TimelineAction.Copy, exposure.time, insertion)
    }

    fun remove() = exposure?.takeIf { !storyboardTrack && (track?.frames?.size ?: 0) > 1 }
        ?.let { key(TimelineAction.Remove, it.time) }

    fun transfer(time: Int?, copy: Boolean): TimelineEdit.Key? {
        if (time == null || time !in 0..MAX_TIMELINE_TIME || exposure == null || track == null ||
            track.frameAt(time)?.time == time || (copy && !room) || !fitsRange(time, moving = !copy)
        ) return null
        if (storyboardTrack && !track.keepsShotOrder(exposure.time, time)) return null
        return key(if (copy) TimelineAction.Copy else TimelineAction.Move, exposure.time, time)
    }

    fun tag(value: Int) = exposure?.takeIf { value in 0..3 && it.tag != value }?.let {
        key(TimelineAction.Tag, it.time, value)
    }

    fun hold(length: Int?): TimelineEdit.Key? {
        if (track == null || length == null || length !in 1..MAX_TIMELINE_EXPOSURES || length == track.lastHold) {
            return null
        }
        val time = track.frames.last().time
        if (!fitsRange(time, hold = length)) return null
        return key(TimelineAction.Hold, time, length)
    }

    /** Ignore actions from a popup that outlived a layer switch, undo or project replacement. */
    fun dispatch(state: StudioState, edit: TimelineEdit?): Boolean {
        if (edit == null || document !== state.document || timeline !== state.animation.timeline ||
            !state.timelineReady()
        ) return false
        // The track confirmation owns the only destructive branch dispatch.
        if (edit is TimelineEdit.DeleteTrack) return false
        if (edit is TimelineEdit.StaticLayer && !acceptsMarker(edit)) return false
        if (edit is TimelineEdit.Motion && !LayerMotionTools(this).accepts(edit)) return false
        val submit = state.animation.onEdit ?: return false
        submit(edit)
        return true
    }
}
