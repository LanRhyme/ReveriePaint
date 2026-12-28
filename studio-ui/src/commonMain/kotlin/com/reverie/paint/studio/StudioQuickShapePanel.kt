// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.WorkspaceMode
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun StudioQuickShapeOverlay(state: StudioState) {
    val draft = state.quickShape
    val motion = RevoTheme.motion
    val target = draft.motion
    LaunchedEffect(target, motion) {
        if (target == null) return@LaunchedEffect
        if (motion != RevoMotion.Off && target.progress < 1f) {
            animate(target.progress, 1f, animationSpec = motion.exitTween(180)) { progress, _ ->
                target.progress = progress.coerceIn(0f, 1f)
            }
        }
        target.progress = 1f
    }
    val off = motion == RevoMotion.Off
    AnimatedVisibility(
        visible = draft.active,
        enter = if (off) EnterTransition.None else fadeIn(motion.enterSpring()),
        exit = if (off) ExitTransition.None else fadeOut(motion.exitTween(150)),
        modifier = Modifier.fillMaxSize().zIndex(2000f),
    ) {
        val floating = state.style.mode == WorkspaceMode.FLOATING
        val topPadding = state.style.floating.toolPanelTopPadding(floating) - 8.dp
        Box(Modifier.fillMaxSize()) { StudioQuickShapePanel(state, topPadding.coerceAtLeast(16.dp)) }
    }
}

internal fun DrawScope.drawQuickShapeHandles(state: StudioState, accent: Color, panel: Color) {
    val draft = state.quickShape
    if (draft.stage != ShapeStage.Editing) return
    drawPaintingQuickShapeHandles(draft.shape ?: return, draft.options.boxHandles, panel, accent) {
        state.viewport.docToScreen(Offset(it.x, it.y))
    }
}

@Composable
internal fun BoxScope.StudioQuickShapePanel(state: StudioState, topPadding: Dp) {
    val draft = state.quickShape
    val type = remember(draft) { derivedStateOf { draft.shape?.type } }.value ?: return
    val colors = RevoTheme.colors
    val style = QuickShapeBarStyle(
        colors.panel, colors.panelHi, colors.accent, colors.onAccent, colors.text, colors.subText,
        RevoTheme.corners.panel, RevoTheme.corners.sm,
    )
    if (draft.stage != ShapeStage.Editing) {
        PaintingQuickShapePrompt(
            type, draft.stage == ShapeStage.Holding, !state.busy, topPadding, style,
            draft::keepFreehand, draft::edit, draft::accept,
        )
        return
    }
    val curved by remember(draft) { derivedStateOf { draft.shape?.contourCurved == true } }
    PaintingQuickShapeBar(
        type = type, boxHandles = draft.options.boxHandles, contour = draft.options.contour, curved = curved,
        committing = state.busy, reshapeHeld = draft.reshapeHeld, onReshapePointer = { draft.reshapeHeld = it != null },
        style = style, onKeep = draft::keepFreehand, onAccept = draft::accept,
        onAction = { action ->
            val current = draft.shape ?: return@PaintingQuickShapeBar
            val next = action.transform(current)
            when (action) {
                ShapeEdit.Horizontal, ShapeEdit.Vertical, ShapeEdit.Diagonal, ShapeEdit.Smaller, ShapeEdit.Larger,
                ShapeEdit.Counterclockwise, ShapeEdit.Clockwise -> draft.animatedChange(next)
                else -> draft.change(next)
            }
        },
        modifier = Modifier.align(Alignment.TopCenter).padding(top = topPadding, start = 12.dp, end = 12.dp),
    )
}
