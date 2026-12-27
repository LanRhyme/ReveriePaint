// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.Workspace
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.roundToInt

@Composable
fun StudioWorkspace(
    state: StudioState,
    title: String,
    logo: Painter,
    input: CanvasInput,
    tiles: TileRenderer,
    onCommand: (Command) -> Unit,
    onLayerEdit: (LayerEdit) -> Unit,
    modifier: Modifier = Modifier,
    cursors: DockCursors = DockCursors(),
    onFrameDisplay: (FrameDisplay) -> Unit = { state.flipbook.display = it },
) {
    val labels = studioPanelLabels()
    val layout: (Workspace) -> Unit = { state.workspace = it }
    Column(modifier.fillMaxSize().background(RevoTheme.colors.bg)) {
        DockWorkspace(
            state.workspace, layout, { labels[it].orEmpty() },
            Modifier.weight(1f), StudioTool.entries.size, cursors,
        ) { item, flow ->
            when (item) {
                DockItem.TOP -> StudioTopBar(state, flow.vertical, title, logo, onCommand, layout)
                DockItem.TOOLS -> StudioTools(state, flow)
                DockItem.SLIDERS -> StudioSliders(state, flow)
                DockItem.COLOR -> StudioColorPanel(state)
                DockItem.BRUSH -> StudioBrushPanel(state)
                DockItem.REFERENCE -> StudioOverview(state, tiles) { onCommand(Command.Reference) }
                DockItem.LAYERS -> StudioLayers(state, { onCommand(Command.AddLayer) }, onLayerEdit)
                DockItem.QUICK_ACTION -> StudioQuickActions(state, onCommand)
                DockItem.QUICK_BRUSH -> StudioQuickBrushes(state, flow)
                DockItem.QUICK_COLOR -> StudioQuickColor(state)
                DockItem.QUICK_OKLCH -> StudioOklch(state)
                DockItem.QUICK_LAYER -> StudioQuickLayers(state, onCommand, onLayerEdit)
                DockItem.TIMELINE -> StudioTimeline(state, onCommand, onLayerEdit, onFrameDisplay)
                DockItem.MIXING -> StudioMixing(state)
                DockItem.CANVAS -> StudioCanvas(state, input, tiles)
                else -> Unit
            }
        }
        StudioStatus(state, onCommand, layout, onFrameDisplay)
    }
}

@Composable
private fun StudioStatus(
    state: StudioState, execute: (Command) -> Unit, layout: (Workspace) -> Unit,
    onFrameDisplay: (FrameDisplay) -> Unit,
) {
    val colors = RevoTheme.colors
    val doc = state.document
    val view = state.viewport
    @Composable
    fun label(text: String, modifier: Modifier = Modifier) {
        Text(text, modifier, colors.subText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Row(
        Modifier.fillMaxWidth().height(36.dp).background(colors.panelHi).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!state.workspace.visible(DockItem.TOP)) WorkspaceMenu(state, layout) { execute(Command.Layouts) }
        if (state.busy) label(stringResource(Res.string.working)) else {
            label("${doc.width} × ${doc.height} px")
        }
        if (state.tool == StudioTool.Liquify) LiquifySettingsButton(state)
        if (state.tool.gradient) {
            ActionIcon(Icons.Rounded.Tune, stringResource(Res.string.gradients_title), !state.busy) {
                state.editingGradient = true
            }
        }
        if (doc.current != null && !doc.editable) {
            label(stringResource(Res.string.layer_not_editable), Modifier.weight(1f))
        } else {
            val tool = when (state.tool) {
                StudioTool.Brush -> state.stamps.current?.name ?: stringResource(state.tip.title)
                StudioTool.Eraser -> listOfNotNull(
                    stringResource(state.tool.title), state.stamps.current?.name,
                ).joinToString(" · ")
                else -> stringResource(state.tool.title)
            }
            val description = when (state.tool) {
                StudioTool.Brush, StudioTool.Eraser, StudioTool.Line, StudioTool.Rectangle, StudioTool.Ellipse ->
                    tool + "   " + state.diameterText
                StudioTool.Liquify -> stringResource(state.liquify.mode.title) + "   " + state.liquify.sizeText
                StudioTool.LinearGradient, StudioTool.RadialGradient ->
                    state.gradient.title() + "   " + stringResource(
                        when {
                            state.gradient.stops.isNotEmpty() -> Res.string.gradients_custom
                            state.fadeToTransparent -> Res.string.gradient_to_alpha
                            else -> Res.string.gradient_to_color
                        },
                    )
                else -> tool
            }
            label(description, Modifier.weight(1f))
        }
        if (state.hasCheckpoint) label(stringResource(Res.string.recovery_saved))
        val display = state.flipbook.display
        if (display.mode == FrameMode.ALL) label(stringResource(Res.string.draft_mode))
        else {
            val title = if (display.mode == FrameMode.ONION) Res.string.onion else Res.string.frame_current
            RevoTextButton(
                { onFrameDisplay(display.copy(mode = FrameMode.ALL)) }, Modifier.height(30.dp),
                enabled = !state.busy, primary = true,
            ) {
                Text(stringResource(title), fontSize = 12.sp)
                Icon(Icons.Rounded.Close, stringResource(Res.string.frame_all), Modifier.size(16.dp))
            }
        }
        ActionIcon(Icons.Rounded.Remove, stringResource(Res.string.zoom_out)) { execute(Command.ZoomOut) }
        label("${(view.scale * 100).roundToInt()}%")
        ActionIcon(Icons.Rounded.Add, stringResource(Res.string.zoom_in)) { execute(Command.ZoomIn) }
        ActionIcon(Icons.Rounded.FitScreen, stringResource(Res.string.fit_canvas)) { execute(Command.Fit) }
        ActionIcon(Icons.AutoMirrored.Rounded.RotateLeft, stringResource(Res.string.rotate_left)) {
            execute(Command.RotateLeft)
        }
        label("${view.view.rotation.roundToInt()}°")
        ActionIcon(Icons.AutoMirrored.Rounded.RotateRight, stringResource(Res.string.rotate_right)) {
            execute(Command.RotateRight)
        }
        ActionIcon(Icons.Rounded.Flip, stringResource(Res.string.mirror), selected = view.mirrored) {
            execute(Command.Mirror)
        }
        ActionIcon(Icons.Rounded.Keyboard, stringResource(Res.string.shortcuts)) { execute(Command.Shortcuts) }
    }
}
