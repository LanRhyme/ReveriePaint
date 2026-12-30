// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.reverie.paint.document.RasterTimeline
import com.reverie.paint.model.AnimationMotionModel
import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.Point2D

/**
 * Render one composite in document coordinates. A null pose reads the committed frame and the
 * untransformed content center. The host always delivers on the UI thread, even on failure.
 */
typealias MotionPreviewRequest =
    (layerId: Long, pose: LayerPose?, deliver: (ImageBitmap?, Point2D?) -> Unit) -> Unit

internal val RasterTimeline.requiresAnimatedTrack get() = storyboard != null || audio.isNotEmpty()

internal fun RasterTimeline.includeMotion(bounds: IntRange): IntRange {
    var first = bounds.first
    var last = bounds.last
    for (keys in motion.values) {
        if (keys.isEmpty()) continue
        first = minOf(first, keys.first().frame)
        last = maxOf(last, keys.last().frame)
    }
    return first..last
}

/** Count each logical track once even when both its drawings and its transform are animated. */
internal fun RasterTimeline.animatedLayerCount() = if (motion.isEmpty()) tracks.size
    else (tracks.map { it.layer } + motion.keys).distinct().size

/** A motion key changes the projection only. It never enables a raster channel or edits the original pixels. */
internal class LayerMotionTools(val source: TimelineTools) {
    private val timeline = source.timeline
    private val doc = source.document
    private val index = doc.active
    val layer = source.layer
    val time = timeline?.current ?: 0
    val editable = layer != null && !layer.isBackground && !layer.node.maskSelected &&
        (layer.node.paint || layer.node.group) && doc.unlocked(index) && doc.width > 0 && doc.height > 0
    val keys = timeline?.motion?.get(index).orEmpty()
    val saved = AnimationMotionModel.at(keys, time)
    private val position = keys.binarySearchBy(time) { it.frame }
    val keyed = position >= 0
    private val insertion = if (keyed) position else -position - 1
    val previous = keys.getOrNull(insertion - 1)?.frame
    val next = keys.getOrNull(if (keyed) insertion + 1 else insertion)?.frame
    val parents = if (layer == null || timeline == null) emptyList()
        else doc.ancestors(index).mapNotNull { timeline.motionAt(it, time) }.toList()

    val canSet = editable && (keyed || keys.size < AnimationMotionModel.LIMIT && (timeline == null ||
        timeline.motion.values.sumOf { it.size } < AnimationMotionModel.MAX_TOTAL_KEYS &&
            (timeline.customRange || timeline.fitsPlayback(minOf(time, timeline.first), maxOf(time, timeline.last)))))
    val lastTrack = timeline != null && timeline.tracks.isEmpty() && timeline.motion.keys == setOf(index)
    val protectLast = lastTrack && timeline?.requiresAnimatedTrack == true

    fun pose(center: Point2D? = null): LayerPose {
        if (saved != null) return saved
        val point = center?.takeIf { it.x in 0f..doc.width.toFloat() && it.y in 0f..doc.height.toFloat() }
            ?: Point2D(doc.width / 2f, doc.height / 2f)
        return LayerPose(frame = time, px = point.x, py = point.y)
    }

    fun set(pose: LayerPose): TimelineEdit.Motion? {
        if (!canSet || layer == null || pose.frame != time || !pose.valid() || keyed && pose == saved) return null
        val updated = AnimationMotionModel.edit(keys, time, pose)
        return TimelineEdit.Motion(layer.id, updated)
    }

    fun remove(all: Boolean): TimelineEdit.Motion? {
        if (!editable || layer == null || keys.isEmpty() || !all && !keyed) return null
        if (protectLast && (all || keys.size == 1)) return null
        return TimelineEdit.Motion(layer.id, if (all) emptyList() else AnimationMotionModel.edit(keys, time, null))
    }

    fun accepts(edit: TimelineEdit.Motion): Boolean {
        if (edit.layerId != layer?.id || !AnimationMotionModel.valid(edit.keys)) return false
        if (edit.keys.isEmpty()) return edit == remove(all = true)
        val at = edit.keys.binarySearchBy(time) { it.frame }
        return edit == if (at < 0) remove(all = false) else set(edit.keys[at])
    }
}

/** Parent poses apply from the immediate group outwards. Drag deltas use the reverse sequence. */
internal class MotionViewport(document: IntSize, view: IntSize, private val parents: List<LayerPose>) {
    val fit = minOf(
        view.width.toFloat() / document.width.coerceAtLeast(1),
        view.height.toFloat() / document.height.coerceAtLeast(1),
    ).coerceAtLeast(.000001f)
    val origin = Offset((view.width - document.width * fit) / 2f, (view.height - document.height * fit) / 2f)

    fun anchor(pose: LayerPose): Offset {
        var pivot = Point2D(pose.px + pose.tx, pose.py + pose.ty)
        for (parent in parents) pivot = parent.map(pivot)
        return origin + Offset(pivot.x, pivot.y) * fit
    }

    private fun local(screen: Offset): Point2D {
        val document = (screen - origin) / fit
        var point = Point2D(document.x, document.y)
        for (i in parents.indices.reversed()) point = parents[i].inverse(point)
        return point
    }

    fun drag(start: LayerPose, from: Offset, to: Offset, anchor: Boolean): LayerPose? {
        val delta = local(to) - local(from)
        val moved = if (anchor) start.anchorAt(Point2D(start.px + start.tx, start.py + start.ty) + delta)
            else start.copy(tx = start.tx + delta.x, ty = start.ty + delta.y)
        return moved.takeIf { it.valid() }
    }
}

/** Bound both memory and worker load: one in flight, one latest pose. Ignore stale or duplicate replies. */
internal class MotionPreviewQueue(
    private val layerId: Long,
    private val request: MotionPreviewRequest,
    private val display: (ImageBitmap?, Point2D?) -> Unit,
) {
    private class Frame(val pose: LayerPose?)
    private var active: Frame? = null
    private var pending: Frame? = null
    private var closed = false

    fun render(pose: LayerPose?) {
        if (closed) return
        if (active != null) {
            pending = if (active?.pose == pose) null else Frame(pose)
            return
        }
        val frame = Frame(pose)
        active = frame
        request(layerId, pose) { image, center ->
            if (active === frame) {
                active = null
                val next = pending
                pending = null
                if (next != null) render(next.pose) else display(image, center.takeIf { pose == null })
            }
        }
    }

    fun close() {
        closed = true
        pending = null
        active = null
    }
}
