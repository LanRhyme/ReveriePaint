/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.R
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.AnimationPlaybackModel
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.Point2D
import java.util.concurrent.ConcurrentHashMap

internal class LayerMotionState {
    // Each queued operation owns one time slot. Superseded slider events skip native work.
    val pending = ConcurrentHashMap<Pair<Long, Int>, Any>()
}

// Runtime node IDs survive reordering. Only persistent UUIDs are written to the project.
internal fun PaintViewModel.syncLayerMotion() {
    val tracks = mutableMapOf<Long, List<LayerPose>>()
    for (name in ReverieCoreBridge.revAssetNames()) {
        if (!name.startsWith(AnimationMotionModel.PREFIX)) continue
        val index = ReverieCoreBridge.layerIndexByUuid(name.removePrefix(AnimationMotionModel.PREFIX))
        if (index < 0) continue
        val keys = AnimationMotionModel.decode(ReverieCoreBridge.revAssetBytes(name))
        if (keys.isNotEmpty()) tracks[ReverieCoreBridge.layerId(index)] = keys
    }
    anim.motionTracks = tracks
}

internal fun AnimationState.autoRange(): IntRange {
    val raster = AnimationPlaybackModel.computeAutoPlaybackRange(keyframeCache, lastFrameHold, length)
    if (motionTracks.isEmpty()) return raster
    val first = motionTracks.values.minOf { it.first().frame }
    val last = motionTracks.values.maxOf { it.last().frame }
    return minOf(first, raster.first)..maxOf(last, raster.last)
}

internal fun PaintViewModel.motionCenter(layerId: Long, onResult: (Point2D) -> Unit) {
    var point: Point2D? = null
    runCore(render = false, after = { point?.let(onResult) }) {
        val index = findCoreLayerIndexById(layerId)
        if (index < 0) return@runCore
        val b = ReverieCoreBridge.contentBoundsLayers(intArrayOf(index))
        point = if (b != null && b.size >= 4 && b[2] > 0 && b[3] > 0) {
            Point2D(b[0] + b[2] / 2f, b[1] + b[3] / 2f)
        } else Point2D(coreW / 2f, coreH / 2f)
    }
}

internal fun PaintViewModel.setLayerPose(layerId: Long, time: Int, pose: LayerPose?) {
    if (anim.isPlaying || !anim.enabled || time < 0) return
    val state = anim.motionState
    val slot = layerId to time
    val token = Any()
    state.pending[slot] = token
    runCore(render = false) {
        if (!state.pending.remove(slot, token) || anim.motionState !== state) return@runCore
        val index = findCoreLayerIndexById(layerId)
        if (index < 0) return@runCore
        val uuid = ReverieCoreBridge.layerUuid(index)
        if (uuid.isBlank()) return@runCore
        val original = anim.motionTracks[layerId].orEmpty()
        val updated = AnimationMotionModel.edit(original, time, pose)
        if (updated == original) return@runCore
        val name = AnimationMotionModel.PREFIX + uuid
        try {
            ReverieCoreBridge.storeRevAsset(name, AnimationMotionModel.encode(updated))
        } catch (e: Exception) {
            mainHandler.post { showActionToast(R.string.anim_motion_error) }
            return@runCore
        }
        anim.motionTracks = if (updated.isEmpty()) anim.motionTracks - layerId
            else anim.motionTracks + (layerId to updated)
        if (original.lastOrNull()?.frame != updated.lastOrNull()?.frame) {
            anim.length = maxOf(1, ReverieCoreBridge.animationLength())
        }
        if (!anim.hasCustomPlaybackRange) {
            val range = anim.autoRange()
            anim.playbackStart = range.first
            anim.playbackEnd = range.last
        }
        anim.revision++
        isModified = true
        hasPendingMajorOp = true
        scheduleRender()
    }
}
