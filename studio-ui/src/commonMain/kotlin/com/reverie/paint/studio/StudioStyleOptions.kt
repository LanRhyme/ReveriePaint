// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.*
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

@Composable
internal fun StudioStyleOptions(style: StudioLayoutStyle, update: (StudioLayoutStyle) -> Unit) {
    WorkspaceModeChoices(
        wide = true, selected = style.mode, onSelect = { update(style.copy(mode = it)) },
        labels = { mode ->
            val (name, hint) = when (mode) {
                WorkspaceMode.STUDIO -> Res.string.style_studio to Res.string.style_studio_hint
                WorkspaceMode.FLOATING -> Res.string.style_floating to Res.string.style_floating_hint
                WorkspaceMode.ATTACHED -> Res.string.style_attached to Res.string.style_attached_hint
            }
            stringResource(name) to stringResource(hint)
        },
    ) { mode, modifier ->
        StudioModePreview(mode, style.floating, style.leftHand, modifier, style.tools)
    }
    @Composable
    fun toggle(title: String, value: Boolean, change: (Boolean) -> Unit) {
        RevoSettingRow(title, Modifier.toggleable(value, role = Role.Switch, onValueChange = change)) {
            RevoSwitch(value, onCheckedChange = null)
        }
    }
    toggle(stringResource(Res.string.style_status), style.status) { update(style.copy(status = it)) }
    if (style.mode == WorkspaceMode.ATTACHED) {
        toggle(stringResource(Res.string.layout_left), style.leftHand) { update(style.copy(leftHand = it)) }
    }
    if (style.mode == WorkspaceMode.FLOATING) {
        FloatingRailOptions(style.floating) { update(style.copy(floating = it)) }
    }
}

@Composable
internal fun StudioModePreview(
    mode: WorkspaceMode,
    config: FloatingUiConfig,
    leftHand: Boolean,
    modifier: Modifier,
    pinned: List<StudioToolbarEntry> = StudioLayoutStyle().tools,
) {
    val tools = pinned.map { rememberVectorPainter(it.icon) } +
        rememberVectorPainter(vectorResource(Res.drawable.ic_menu))
    val top = listOf(vectorResource(Res.drawable.ic_undo), vectorResource(Res.drawable.ic_redo))
    val end = listOf(Res.drawable.ic_layers, Res.drawable.ic_settings, Res.drawable.ic_x).map { vectorResource(it) }
    val actions = if (mode == WorkspaceMode.STUDIO) {
        studioButtons.values.map { vectorResource(it.icon) }
    } else emptyList()
    PaintingLayoutPreview(
        mode, config, leftHand, (top + actions + end).map { rememberVectorPainter(it) }, tools, modifier,
    )
}

@Composable
internal fun FloatingRailOptions(config: FloatingUiConfig, edit: (FloatingUiConfig) -> Unit) {
    RailPosition(stringResource(Res.string.panel_top), config.topBarPosition) {
        edit(config.copy(topBarPosition = it))
    }
    RailPosition(stringResource(Res.string.panel_tools), config.toolRailPosition) {
        edit(config.copy(toolRailPosition = it))
    }
    RailPosition(stringResource(Res.string.panel_sliders), config.sliderRailPosition) {
        edit(config.copy(sliderRailPosition = it))
    }
    StudioIntegerSlider(stringResource(Res.string.style_margin), config.marginDp.toFloat(), 8f..48f, " dp") {
        edit(config.copy(marginDp = it.roundToInt()))
    }
    StudioIntegerSlider(stringResource(Res.string.style_zoom), config.scale * 100, 70f..140f, "%") {
        edit(config.copy(scale = it / 100f))
    }
    RevoTextButton({ edit(FloatingUiConfig()) }) { Text(stringResource(Res.string.style_restore)) }
}

@Composable
private fun RailPosition(title: String, position: PanelPosition, change: (PanelPosition) -> Unit) {
    Text(title, color = RevoTheme.colors.text, fontSize = 13.sp)
    val edges = listOf(Res.string.style_top, Res.string.style_bottom, Res.string.style_left, Res.string.style_right)
    val axis = if (position.edge.isHorizontal) {
        listOf(Res.string.style_left, Res.string.style_middle, Res.string.style_right)
    } else {
        listOf(Res.string.style_top, Res.string.style_middle, Res.string.style_bottom)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RevoSegmentedBar(
            edges.map { stringResource(it) }, position.edge.ordinal,
            { change(position.copy(edge = PanelEdge.entries[it])) }, Modifier.weight(4f),
        )
        RevoSegmentedBar(
            axis.map { stringResource(it) }, position.alignment.ordinal,
            { change(position.copy(alignment = PanelAlignment.entries[it])) }, Modifier.weight(3f),
        )
    }
}
