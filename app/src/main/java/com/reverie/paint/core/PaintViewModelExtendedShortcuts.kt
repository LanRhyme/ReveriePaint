/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.R
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.Point2D

internal fun PaintViewModel.executeExtendedShortcut(id: String) {
    when (id) {
        "brush_fav" -> brushPresets.firstOrNull { it.index == brushPresetIndex }?.let { toggleFavoriteBrush(it.id) }
        "brush_rotate_left" -> updateBrushAngle((brushAngle + 345.0) % 360.0)
        "brush_rotate_right" -> updateBrushAngle((brushAngle + 15.0) % 360.0)
        "brush_rotate_reset" -> updateBrushAngle(0.0)
        "brush_opacity_half" -> updateToolOpacity(0.5)
        "brush_opacity_full" -> updateToolOpacity(1.0)
        "selection_erase" -> if (canEraseSelectedPixels()) eraseSelectedPixels() else unavailable()
        "selection_replace" -> updateSelectionMode(0)
        "selection_add" -> updateSelectionMode(1)
        "selection_sub" -> updateSelectionMode(2)
        "selection_intersect" -> updateSelectionMode(3)
        "selection_sample" -> updateSelectionSampleLayers(selectionSampling.next(referenceLayerId != 0L))
        "guide_show" -> toggleDrawingGuideLines()
        "guide_snap" -> {
            val guide = drawingGuide
            if (shortcutInput.down || !guide.canAssistDrawing) return unavailable()
            val next = guide.toggleAssistance()
            updateDrawingGuide(next)
            showActionToast(
                if (next.assistedDrawing) R.string.guide_pill_assisted_on else R.string.guide_pill_assisted_off,
                R.drawable.ic_grid,
            )
        }
        "guide_close" -> requestUiCommand("close_guide")
        "guide_symmetry", "guide_perspective" -> {
            val mode = if (id == "guide_symmetry") GuideMode.SYMMETRY else GuideMode.PERSPECTIVE
            val guide = drawingGuide
            updateDrawingGuide(guide.copy(
                mode = mode,
                assistedDrawing = guide.assistedDrawing && !(mode == GuideMode.PERSPECTIVE && guide.perspective3d),
                perspectiveVanishingPoints = guide.perspectiveVanishingPoints.ifEmpty {
                    listOf(Point2D(docWidth * .5f, docHeight * .35f))
                },
            ))
            if (!drawingGuideLinesVisible) toggleDrawingGuideLines()
            requestUiCommand("open_guide")
        }
        "layer_pick" -> requestUiCommand(id)
        "filter_recent_edit", "filter_recent_apply", "filter_reset" -> requestUiCommand(id)
        else -> when {
            id.startsWith("layer_") -> layerPropertyShortcut(id)
            id.startsWith("anim_") -> timelineShortcut(id)
        }
    }
}

private fun PaintViewModel.unavailable() {
    showActionToast(R.string.shortcut_unavailable, R.drawable.ic_grid)
}

private fun PaintViewModel.layerPropertyShortcut(id: String) {
    val index = currentLayerIndex
    val layer = layers.getOrNull(index) ?: return unavailable()
    if (layer.isBackground || layer.locked || isHistoryBlockedByTransform) return unavailable()
    val mask = LayerNodeType.isMask(layer.nodeType)
    when (id) {
        "layer_mask_apply" -> if (mask && ensureCollabLayerEditable(index)) applyMask(index) else unavailable()
        "layer_clip" -> if (!mask) setLayerClipped(index, !layer.clipped) else unavailable()
        "layer_inherit" -> if (!mask) setLayerAlphaInherited(index, !layer.alphaInherited) else unavailable()
        "layer_flip_h" -> flipLayerHorizontal(index)
        "layer_flip_v" -> flipLayerVertical(index)
        "layer_opacity_inc", "layer_opacity_dec" -> {
            val delta = if (id == "layer_opacity_inc") 0.1 else -0.1
            val value = (layer.opacity + delta).coerceIn(0.0, 1.0)
            if (layer.opacity != value) setLayerOpacity(index, value)
        }
    }
}

private fun PaintViewModel.timelineShortcut(id: String) {
    if (!anim.enabled) return unavailable()
    val track = anim.selectedTrack.takeIf { it >= 0 } ?: currentLayerIndex
    val time = anim.currentTime
    when (id) {
        "anim_first" -> animationSeek(anim.playbackStart)
        "anim_last" -> animationSeek(anim.playbackEnd)
        "anim_none" -> animationClearSelectedFrames()
        else -> {
            val layer = layers.getOrNull(track) ?: return unavailable()
            if (layer.isGroup || layer.isBackground) return unavailable()
            val frames = anim.keyframeCache[track].orEmpty()
            if (id !in listOf("anim_all", "anim_track_onion", "anim_copy") &&
                (layer.locked || !ensureCollabLayerEditable(track))
            ) return unavailable()
            when (id) {
                "anim_new", "anim_duplicate" -> animationAddKeyframe(track, duplicate = id == "anim_duplicate")
                "anim_paste" -> if (anim.hasFrameClipboard) animationPasteKeyframeFromClipboard(track, time)
                    else unavailable()
                "anim_track_onion" -> animationToggleLayerOnionMode(track)
                "anim_all" -> if (frames.isNotEmpty()) {
                    anim.isMultiSelectMode = true
                    animationSelectAllFrames(track)
                } else unavailable()
                else -> {
                    if (time !in frames) {
                        showActionToast(R.string.shortcut_no_frame, R.drawable.ic_clock)
                        return
                    }
                    when (id) {
                        "anim_copy" -> animationCopyKeyframeToClipboard(track, time)
                        "anim_cut" -> animationCutKeyframeToClipboard(track, time)
                        "anim_clear" -> animationClearKeyframe(track, time)
                        "anim_delete" -> animationRemoveKeyframe(track, time)
                    }
                }
            }
        }
    }
}
