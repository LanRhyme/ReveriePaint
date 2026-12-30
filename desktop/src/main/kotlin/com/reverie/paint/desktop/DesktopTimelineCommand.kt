// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.files.checkAnimationAssets
import com.reverie.paint.studio.StudioDocument
import com.reverie.paint.studio.StudioState
import com.reverie.paint.studio.TimelineAction
import com.reverie.paint.studio.TimelineBatch
import com.reverie.paint.studio.TimelineEdit
import com.reverie.paint.studio.timelineAudioChanged
import com.reverie.paint.studio.timelineResult

/** Capture mutable lists on the UI thread. Only an accepted worker edit may publish a result. */
internal class DesktopTimelineCommand(input: TimelineEdit, private val source: StudioDocument) {
    private val request = when (input) {
        is TimelineEdit.Batch -> input.copy(times = input.times.toList())
        is TimelineEdit.Cycles -> input.copy(cycles = input.cycles.toList())
        is TimelineEdit.Camera -> input.copy(keys = input.keys.toList())
        is TimelineEdit.Motion -> input.copy(keys = input.keys.toList())
        is TimelineEdit.Audio -> input.copy(clips = input.clips.toList())
        is TimelineEdit.FramesToLayers -> input.copy(times = input.times.toList())
        else -> input
    }
    private var regions = 0
    private var activateCamera = false
    private var removedAudio = false

    val exclusive get() = request !is TimelineEdit.Seek
    val selecting get() = (request as? TimelineEdit.Seek)?.layerId != null

    private fun canStartTimeline() = when (request) {
        is TimelineEdit.Key -> request.action == TimelineAction.Enable
        is TimelineEdit.Batch -> request.action == TimelineBatch.Clear || request.action == TimelineBatch.Paste
        is TimelineEdit.Motion -> request.keys.isNotEmpty()
        else -> false
    }

    fun run(document: StudioDocument?, revision: Long, hasTimeline: Boolean): Boolean {
        // Successive seeks can share a queue. Destructive edits always require the captured document.
        if (document == null || exclusive && source !== document) return false
        if (!hasTimeline && canStartTimeline()) checkAnimationAssets()
        return when (val edit = request) {
            is TimelineEdit.Seek -> {
                val index = edit.layerId?.let { id -> document.layers.indexOfFirst { it.id == id } }
                (index == null || index >= 0) && Core.seekTimeline(edit.time) &&
                    (index == null || Core.selectLayer(index))
            }
            is TimelineEdit.Key -> Core.editTimeline(
                revision, edit.layerId, edit.action.code, edit.time, edit.value,
            )
            is TimelineEdit.Batch -> Core.editTimelineKeys(
                revision, edit.layerId, edit.action.code, edit.times.toIntArray(), edit.value,
            )
            is TimelineEdit.Cycles -> Core.setTimelineCycles(revision, edit.cycles)
            is TimelineEdit.Motion -> Core.setTimelineMotion(revision, edit.layerId, edit.keys)
            is TimelineEdit.Audio -> {
                removedAudio = edit.clips.size < Core.timeline()?.audio.orEmpty().size
                Core.setTimelineAudio(revision, edit.clips)
            }
            is TimelineEdit.Caption -> Core.editCaption(revision, edit.index, edit.text)
            is TimelineEdit.SplitCaption -> Core.editCaption(revision, edit.index, edit.left, edit.right)
            is TimelineEdit.RemoveCaption -> Core.removeCaption(revision, edit.index)
            TimelineEdit.ClearStoryboard -> Core.clearStoryboard(revision)
            is TimelineEdit.DeleteTrack -> {
                val index = document.layers.indexOfFirst { it.id == edit.layerId }
                index >= 0 && Core.info().revision == revision && Core.removeLayer(index)
            }
            is TimelineEdit.StaticLayer -> Core.setTimelineStatic(
                revision, edit.layerId, edit.foreground, edit.enabled,
            )
            is TimelineEdit.Camera -> {
                val current = Core.timeline() ?: return false
                activateCamera = edit.keys.isNotEmpty() && edit.keys.size >= current.camera.size
                Core.setTimelineCamera(revision, edit.keys)
            }
            is TimelineEdit.Settings -> Core.setTimelineSettings(
                revision, edit.fps, edit.first, edit.last, edit.custom,
            )
            is TimelineEdit.Inbetween -> Core.generateInbetween(
                revision, edit.layerId, edit.timeA, edit.timeB, edit.targetTime, edit.t, edit.strokeColor,
            )
            is TimelineEdit.PropagateColor -> {
                regions = Core.animationPropagateColor(revision, edit.layerId, edit.fromTime, edit.toTime)
                regions >= 0
            }
            is TimelineEdit.FramesToLayers -> Core.framesToLayers(
                revision, edit.layerId, edit.times, edit.groupName, edit::frameName,
            )
        }
    }

    fun applied(state: StudioState) {
        if (request is TimelineEdit.Batch) state.animation.batchApplied(request)
        if (activateCamera) state.animation.cameraEnabled = true
        if (removedAudio) state.timelineAudioChanged(added = false)
        state.timelineResult(request, regions)
    }
}
