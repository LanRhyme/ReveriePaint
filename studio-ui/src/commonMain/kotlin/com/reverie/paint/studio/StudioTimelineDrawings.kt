// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.RasterKeyframe
import com.reverie.paint.model.FramesToLayersOps
import com.reverie.paint.studio.resources.*

/** Resolve a held exposure to its drawing. Adjacent drawings are keys, not adjacent timeline cells. */
internal class TimelineDrawings(
    private val source: TimelineTools, private val selection: TimelineSelection? = null,
) {
    private val layer = source.layer
    val layerName get() = layer?.name.orEmpty()
    private val keys = source.track?.frames.orEmpty()
    val current = source.exposure?.time
    private val index = if (current == null) -1 else keys.binarySearchBy(current) { it.time }
    val before = keys.getOrNull(index - 1)?.time
    val after = if (index < 0) null else keys.getOrNull(index + 1)?.time
    val ripple = current != null && after == current + 1
    val target = if (current == null || after == null || ripple) after else (current + after) / 2
    private val paintable = selection == null && source.editable && layer?.alphaLocked == false

    fun inbetween(
        color: Int = 0xff000000.toInt(), targetTime: Int? = -1, t: Float = .5f,
    ): TimelineEdit.Inbetween? {
        if (!paintable || layer == null || current == null || after == null || !source.canCopy ||
            !t.isFinite() || t <= 0f || t >= 1f || targetTime == null ||
            (targetTime != -1 && targetTime !in (current + 1) until after)
        ) return null
        if (ripple) {
            val last = keys.last().time
            if (last >= MAX_TIMELINE_TIME || !source.fitsRange(last + 1)) return null
        }
        return TimelineEdit.Inbetween(layer.id, current, after, targetTime, t, color)
    }

    fun propagate(previous: Boolean): TimelineEdit.PropagateColor? {
        if (!paintable || current == null || layer == null) return null
        val from = (if (previous) before else after) ?: return null
        return TimelineEdit.PropagateColor(layer.id, from, current)
    }

    val count get() = selection?.ordered?.size ?: keys.size

    /** Never turn an empty selection in multi-select mode into a whole-track conversion. */
    fun layers(groupTemplate: String, frameTemplate: String): TimelineEdit.FramesToLayers? {
        if (layer == null || !source.editable || layer.node.depth >= LayerNode.MAX_DEPTH ||
            (selection != null && (selection.ordered.isEmpty() || !selection.matches(source))) ||
            "%1\$d" !in groupTemplate || "%1\$s" !in frameTemplate
        ) return null
        val plan = FramesToLayersOps.plan(
            source.document.active, selection?.ordered.orEmpty(), keys.map(RasterKeyframe::time),
            layer.supportsPaint, layer.locked,
        ) as? FramesToLayersOps.Plan.Ready ?: return null
        val names = source.document.layers.mapTo(hashSetOf()) { it.name }
        val group = (1..names.size + 1).firstNotNullOf { n ->
            groupTemplate.replace("%1\$d", n.toString()).takeUnless { it in names }
        }
        return TimelineEdit.FramesToLayers(layer.id, plan.times, group, frameTemplate)
    }
}

/**
 * Right-clicking an inactive row must not switch the working layer before confirmation. Use a local
 * target for planning only, then dispatch through the original document. A batch is never transferable.
 */
internal fun TimelineTools.trackConversion(index: Int, selection: TimelineSelection?): TimelineDrawings? {
    if (index !in document.layers.indices || timeline == null) return null
    if (selection != null && (index != document.active || selection.ordered.isEmpty() || !selection.matches(this))) {
        return null
    }
    val target = if (index == document.active) this else TimelineTools(document.copy(active = index), timeline, time)
    if (!target.editable || target.track == null) return null
    return TimelineDrawings(target, selection)
}

/** Called after the host has published a completed edit. Zero fills is a valid, unchanged result. */
fun StudioState.timelineResult(edit: TimelineEdit, regions: Int = 0) {
    when (edit) {
        is TimelineEdit.StaticLayer -> {
            if (edit.enabled) animation.selection.clearLayer(edit.layerId)
            val message = when {
                !edit.enabled -> Res.string.timeline_static_cleared
                edit.foreground -> Res.string.timeline_static_fg_done
                else -> Res.string.timeline_static_bg_done
            }
            actions.show(message, Res.drawable.ic_layers)
        }
        is TimelineEdit.Inbetween -> actions.show(Res.string.timeline_inbetween_done, Res.drawable.ic_magicwand)
        is TimelineEdit.FramesToLayers -> {
            collapseConvertedGroup(edit)
            actions.show(Res.string.timeline_to_layers_done, Res.drawable.ic_layers, edit.times.size)
        }
        is TimelineEdit.PropagateColor -> when {
            regions > 0 -> actions.show(Res.string.timeline_propagate_done, Res.drawable.ic_fill, regions)
            regions == 0 -> actions.show(Res.string.timeline_propagate_none, Res.drawable.ic_fill)
            else -> Unit
        }
        else -> Unit
    }
}
