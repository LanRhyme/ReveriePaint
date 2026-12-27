// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.model.workspace.topBarActions
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import top.reverienook.revo.ui.*

@Composable
internal fun StudioStyleOptions(style: StudioLayoutStyle, update: (StudioLayoutStyle) -> Unit) {
    WorkspaceModeChoices(
        wide = true, selected = style.mode, onSelect = { update(style.selectMode(it)) },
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
    if (style.mode != WorkspaceMode.STUDIO) {
        toggle(stringResource(Res.string.layout_panel_pinning), style.panelPinning) {
            update(style.copy(panelPinning = it))
        }
    }
    if (style.mode == WorkspaceMode.ATTACHED) {
        toggle(stringResource(Res.string.layout_left), style.leftHand) { update(style.copy(leftHand = it)) }
    }
    if (style.mode == WorkspaceMode.FLOATING) {
        var editing by remember { mutableStateOf(false) }
        RevoSettingNavigation(
            title = stringResource(Res.string.panel_dock_dialog_title),
            summary = stringResource(Res.string.panel_dock_dialog_tip), onClick = { editing = true },
        )
        if (editing) {
            StudioFloatingLayout(style.floating, { update(style.copy(floating = it)) }, { editing = false })
        }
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
    val actions = mode.topBarActions(config).take(16).mapNotNull { topBarButtons[it] }.map { vectorResource(it.icon) }
    PaintingLayoutPreview(
        mode, config, leftHand, (top + actions + end).map { rememberVectorPainter(it) }, tools, modifier,
    )
}
