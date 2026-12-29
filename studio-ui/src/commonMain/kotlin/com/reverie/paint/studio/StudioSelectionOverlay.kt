// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import com.reverie.paint.model.CanvasDecorGeometry

@Composable
internal fun rememberSelectionOverlay(state: StudioState, editing: Boolean, enclosing: Boolean): SelectionOverlay? {
    val active by remember(state) {
        derivedStateOf {
            state.lasso.active || state.selectionPreview != null || state.document.selection != null
        }
    }
    val flash = rememberSelectionFlash(state.document.selection, state.appearance.speed)
    if (editing || (!active && !enclosing)) return null
    val phase = rememberSelectionPhase(state.appearance.speed)
    val mask = if (enclosing) null else rememberSelectionMask(state, phase)
    val paths = remember { SelectionDrawing() }
    return remember(paths, mask, phase, flash) { SelectionOverlay(paths, mask, phase, flash) }
}

internal class SelectionDrawing {
    val currentPath = SelectionPath()
    val previewPath = SelectionPath()
    val draftPath = Path()
    val ants = SelectionAnts()
}

internal class SelectionOverlay(
    private val paths: SelectionDrawing,
    private val mask: SelectionMask?,
    private val phase: State<Float>?,
    private val flash: State<Float>?,
) {
    fun draw(scope: DrawScope, state: StudioState, enclosure: Path?, accent: Color) = with(scope) {
        val doc = state.document
        val scale = state.viewport.scale
        val progress = phase?.value ?: 0f
        val preview = state.selectionPreview
        // Magic wand and similar color already return the combined mask. Move replaces the original position.
        val combine = preview != null && state.tool.selects && !state.colorPreviewVisible
        val selecting = combine || state.lasso.active || enclosure != null
        val saved = doc.selection?.takeIf {
            !state.colorPreviewVisible && (preview == null || combine) &&
                CanvasDecorGeometry.selectionOutlineVisible(true, false, selecting, state.selectionMode)
        }?.let { paths.currentPath.update(it) }
        val live = preview?.let { paths.previewPath.update(it) }
        when {
            live != null -> mask?.draw(
                this, state, live, saved,
                when {
                    state.colorPreviewVisible -> state.selectionPreviewMask
                    saved != null -> state.selectionMaskImage
                    else -> null
                },
            )
            saved != null && !state.lasso.active -> mask?.draw(this, state, saved, image = state.selectionMaskImage)
        }
        clipRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat()) {
            if (saved != null) {
                paths.ants.draw(this, saved, state, progress)
                drawSelectionContourFlash(saved, scale, flash?.value ?: 1f, accent)
            }
            if (live != null) {
                if (combine && state.tool == StudioTool.Lasso) {
                    drawLassoBoundary(live, scale, progress, multiPart = false)
                } else paths.ants.draw(this, live, state, progress)
            }
            if (enclosure != null) drawLassoBoundary(enclosure, scale, progress, multiPart = false)
        }
        state.lasso.draw(this, paths.draftPath, state, mask, accent, saved)
    }
}
