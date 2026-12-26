// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.BRUSH_GRID_MIN
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.model.workspace.RailFlow
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/** Returning from the eraser must keep a manually adjusted diameter. */
internal fun StudioState.chooseQuickBrush(next: BrushTip) {
    if (next != tip) diameter = next.diameter
    tip = next
    tool = StudioTool.Brush
}

private val BrushTip.icon get() = when (this) {
    BrushTip.Round -> Icons.Rounded.Circle
    BrushTip.Soft -> Icons.Rounded.BlurOn
    BrushTip.Pencil -> Icons.Rounded.Edit
    BrushTip.Calligraphy -> Icons.Rounded.Gesture
    BrushTip.Spray -> Icons.Rounded.Grain
    BrushTip.Pigment -> Icons.Rounded.WaterDrop
}

@Composable
fun StudioQuickBrushes(state: StudioState, flow: RailFlow) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val narrow = minOf(maxWidth, maxHeight) < BRUSH_GRID_MIN.dp
        val library = @Composable {
            QuickEditor(
                state, DockItem.BRUSH, StudioTool.Brush.icon, stringResource(Res.string.quick_open_brushes),
            ) { StudioBrushPanel(state) }
        }
        val eraser = @Composable {
            val selected = state.tool == StudioTool.Eraser
            ActionIcon(StudioTool.Eraser.icon, stringResource(Res.string.tool_eraser), !state.busy, selected) {
                state.tool = if (selected) StudioTool.Brush else StudioTool.Eraser
            }
        }
        val choices = @Composable {
            eraser()
            for (tip in BrushTip.entries) {
                val active = state.tool == StudioTool.Brush && state.tip == tip
                ActionIcon(tip.icon, stringResource(tip.title), !state.busy, active) { state.chooseQuickBrush(tip) }
            }
        }
        when {
            narrow && (flow.vertical || maxHeight > maxWidth) -> {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    library()
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { choices() }
                }
            }
            narrow -> {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    library()
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) { choices() }
                }
            }
            else -> {
                val showSliders = maxWidth >= 220.dp
                val columns = (maxWidth.value / 136f).toInt().coerceIn(1, 3)
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        library()
                        Text(
                            state.diameterText, modifier = Modifier.weight(1f), color = RevoTheme.colors.subText,
                            fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        eraser()
                    }
                    for (row in BrushTip.entries.chunked(columns)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (tip in row) {
                                RevoTextButton(
                                    { state.chooseQuickBrush(tip) }, Modifier.weight(1f),
                                    primary = state.tool == StudioTool.Brush && state.tip == tip, enabled = !state.busy,
                                ) {
                                    Icon(tip.icon, null, Modifier.size(16.dp))
                                    Text(
                                        stringResource(tip.title), fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    if (showSliders) {
                        Box(Modifier.fillMaxWidth().height(42.dp)) {
                            StudioSliders(state, RailFlow(vertical = false, lanes = 1))
                        }
                    }
                }
            }
        }
    }
}
