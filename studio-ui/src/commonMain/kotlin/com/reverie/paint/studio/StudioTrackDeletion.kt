// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoConfirmDialog

/**
 * Classify the target before checking whether editing is allowed. A hidden drawing or an empty
 * exposure must never fall back to removing the track. The worker rechecks the actual playhead.
 */
fun StudioState.deletesExposure(index: Int): Boolean {
    val timeline = animation.timeline ?: return false
    val layer = document.layers.getOrNull(index) ?: return false
    return layer.supportsPaint && layer.supportsPixelActions && timeline.markerAt(index) == null
}

/** Only a multi-key drawing loses a key. The storyboard host always keeps its timing. */
private fun RasterTimeline.deletedKey(index: Int): Int? {
    if (hasStoryboardBinding(index)) return null
    val track = tracks.firstOrNull { it.layer == index } ?: return null
    return track.takeIf { it.frames.size > 1 }?.frameAt(current)?.time
}

internal fun StudioState.deleteLabel(index: Int, fallback: StringResource): StringResource {
    val timeline = animation.timeline ?: return fallback
    return when {
        !deletesExposure(index) -> Res.string.anim_delete_track_confirm
        timeline.deletedKey(index) != null -> Res.string.timeline_delete
        else -> Res.string.timeline_clear
    }
}

@Composable
internal fun StudioState.layerDeletionMessage(index: Int): String {
    val name = document.layers[index].name
    val timeline = animation.timeline ?: return name
    val key = timeline.deletedKey(index)
    return if (key != null) stringResource(Res.string.timeline_delete_key_message, name, key + 1)
    else stringResource(Res.string.timeline_clear_cel_message, name, timeline.current + 1)
}

internal fun StudioState.canRemoveLayer(index: Int): Boolean {
    val timeline = animation.timeline ?: return document.canDelete(index)
    if (!deletesExposure(index)) return canDeleteTrack(index)
    if (!timelineReady() || !document.canEdit(index)) return false
    val track = timeline.tracks.firstOrNull { it.layer == index } ?: return true
    return timeline.current >= track.frames.first().time ||
        (track.frames.size == 1 && !timeline.hasStoryboardBinding(index))
}

private fun StudioState.removesAllTracks(indices: Set<Int>): Boolean {
    val timeline = animation.timeline ?: return false
    if (indices.isEmpty() || indices.any { it !in document.layers.indices }) return false
    val branch = document.selectedBranches(indices)
    return timeline.tracks.all { it.layer in branch } && timeline.motion.keys.all { it in branch }
}

/** A script or audio source needs a timeline even when its original drawing is unlinked. */
internal fun StudioState.protectsLastTrack(indices: Set<Int>): Boolean =
    animation.timeline?.requiresAnimatedTrack == true && removesAllTracks(indices)

internal fun StudioState.canDeleteBranches(indices: Set<Int>): Boolean {
    if (!document.canDeleteSelection(indices)) return false
    if (animation.timeline == null) return true
    return timelineReady() && !protectsLastTrack(indices) &&
        document.selectedBranches(indices).none { document.layers[it].isBackground }
}

internal fun StudioState.canDeleteTrack(index: Int): Boolean {
    val layer = document.layers.getOrNull(index) ?: return false
    return animation.timeline != null && !layer.node.maskSelected && canDeleteBranches(setOf(index))
}

/** The layer menu, shortcut and track header all ask once, even when the layer panel is closed. */
fun StudioState.confirmTrackDeletion(index: Int): Boolean {
    val timeline = animation.timeline ?: return false
    if (animation.pendingDeletion != null || !canDeleteTrack(index)) return false
    animation.pendingDeletion = TrackDeletion(document, timeline, index)
    return true
}

/** Keep the exact snapshot the user was asked about, including any group children. */
internal class TrackDeletion(
    private val document: StudioDocument, private val timeline: RasterTimeline, val index: Int,
) {
    private val layer = document.layers[index]

    fun valid(state: StudioState): Boolean = state.animation.pendingDeletion === this &&
        document === state.document && timeline === state.animation.timeline && state.canDeleteTrack(index)

    fun dismiss(state: StudioState) {
        if (state.animation.pendingDeletion === this) state.animation.pendingDeletion = null
    }

    fun confirm(state: StudioState) {
        val accepted = valid(state)
        dismiss(state)
        if (accepted) state.animation.onEdit?.invoke(TimelineEdit.DeleteTrack(layer.id))
    }
}

@Composable
internal fun StudioState.trackDeletionMessage(indices: Set<Int>): String {
    val names = indices.sortedDescending().joinToString("\n") { document.layers[it].name }
    val timeline = animation.timeline ?: return names
    val warning = when {
        removesAllTracks(indices) -> stringResource(Res.string.timeline_delete_last)
        timeline.storyboard?.layer?.let { it in document.selectedBranches(indices) } == true ->
            stringResource(Res.string.timeline_delete_storyboard_track)
        else -> ""
    }
    val removal = if (indices.size > 1) stringResource(Res.string.timeline_delete_branches, names)
        else stringResource(Res.string.anim_delete_track_message, names)
    return if (warning.isEmpty()) removal else "$removal\n\n$warning"
}

@Composable
internal fun TrackDeletionDialog(state: StudioState) {
    val request = state.animation.pendingDeletion ?: return
    if (!request.valid(state)) {
        SideEffect { request.dismiss(state) }
        return
    }
    RevoConfirmDialog(
        title = stringResource(Res.string.anim_delete_track_title),
        message = state.trackDeletionMessage(setOf(request.index)),
        confirmText = stringResource(Res.string.anim_delete_track_confirm),
        cancelText = stringResource(Res.string.cancel),
        onConfirm = { request.confirm(state) },
        onDismissRequest = { request.dismiss(state) },
        isDestructive = true,
    )
}
