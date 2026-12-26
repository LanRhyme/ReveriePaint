// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoTheme

/** Floating split groups get one additional title bar for moving all child panels together. */
@Composable
internal fun DockWindowHeader(
    input: DockInteraction,
    node: Split,
    bounds: DockRect,
    window: DockWindow?,
    label: (DockItem) -> String,
) = with(input) {
    val colors = RevoTheme.colors
    Row(
        Modifier.dockAt(bounds.copy(h = minOf(HANDLE_HEIGHT, bounds.h)), geometry.level(window))
            .clipToBounds().background(colors.panelHi).panel(window),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!workspace.locked) DockGrip(input, node, bounds, label)
        Box(Modifier.weight(1f).fillMaxHeight().movable(node, bounds), contentAlignment = Alignment.CenterStart) {
            Text(
                node.items.joinToString(" · ", transform = label), Modifier.padding(horizontal = 6.dp),
                color = colors.subText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun DockTabs(
    input: DockInteraction,
    cell: Placement,
    tabs: Tabs,
    label: (DockItem) -> String,
) = with(input) {
    val colors = RevoTheme.colors
    val bounds = cell.bounds
    val header = bounds.copy(h = minOf(HANDLE_HEIGHT, bounds.h))
    DockTabRow(
        tabs = tabs,
        locked = workspace.locked,
        title = { label(it) },
        grip = {
            if (!workspace.locked || DockItem.CANVAS in tabs.items) DockGrip(input, tabs, bounds, label)
            else Spacer(Modifier.width(TAB_GRIP.dp))
        },
        tabInput = { modifier, item ->
            modifier.movable(item.single(), bounds)
                .selectable(item == tabs.active, role = Role.Tab) { edit(workspace.focus(item)) }
        },
        hideDescription = stringResource(Res.string.dock_hide),
        onHide = { edit(workspace.hide(tabs.active)) },
        modifier = Modifier.dockAt(header, geometry.level(cell.window)).clipToBounds().background(colors.panelHi)
            .panel(cell.window).selectableGroup(),
    )
}

@Composable
internal fun DockRail(
    input: DockInteraction,
    cell: Placement,
    flow: RailFlow,
    label: (DockItem) -> String,
    body: @Composable () -> Unit,
) = with(input) {
    val (node, bounds, window) = cell
    val base = Modifier.dockAt(bounds, geometry.level(window)).clipToBounds()
        .background(RevoTheme.colors.panel).panel(window)
    if (flow.vertical) {
        Column(base, horizontalAlignment = Alignment.CenterHorizontally) {
            if (!workspace.locked) DockGrip(input, node, bounds, label, vertical = true)
            Box(Modifier.weight(1f).fillMaxWidth()) { body() }
        }
    } else {
        Row(base, verticalAlignment = Alignment.CenterVertically) {
            if (!workspace.locked) DockGrip(input, node, bounds, label)
            Box(Modifier.weight(1f).fillMaxHeight()) { body() }
        }
    }
}

@Composable
private fun DockGrip(
    input: DockInteraction,
    node: DockNode,
    bounds: DockRect,
    label: (DockItem) -> String,
    vertical: Boolean = false,
) = with(input) {
    var expanded by remember { mutableStateOf(false) }
    val locked = workspace.locked
    Box {
        RevoIconButton(
            description = stringResource(if (locked) Res.string.unlock_layout else Res.string.layout_menu),
            onClick = { if (locked) edit(workspace.copy(locked = false)) else expanded = true },
            modifier = Modifier.movable(node, bounds),
            size = TAB_GRIP.dp, iconSize = 17.dp, tint = RevoTheme.colors.subText,
        ) { tint, size ->
            Icon(
                if (locked) Icons.Rounded.Lock else Icons.Rounded.DragIndicator,
                null, Modifier.size(size).rotate(if (vertical) 90f else 0f), tint,
            )
        }
        if (locked) return@Box
        RevoDropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            fun apply(next: Workspace) {
                expanded = false
                edit(next)
            }
            if (workspace.windows.none { it.root == node }) {
                RevoDropdownMenuItem(stringResource(Res.string.dock_float), {
                    val floating = bounds.copy(
                        x = bounds.x + 32f, y = bounds.y + 32f,
                        w = minOf(bounds.w, geometry.width * .8f),
                        h = minOf(bounds.h, geometry.height * .85f),
                    ).fit(node, geometry.floatingArea)
                    apply(workspace.move(node, null, floating))
                })
            } else if (node is Rail || node.isBrushStrip) {
                RevoDropdownMenuItem(stringResource(Res.string.dock_rotate), {
                    apply(if (node is Rail) workspace.rotate(node) else workspace.rotateBrushStrip())
                })
            }
            if (node is Rail || node.isBrushStrip) {
                RevoDropdownMenuItem(stringResource(Res.string.dock_hide), {
                    apply(workspace.hide(node.items.single()))
                })
            }
            workspace.hidden.forEach { slot ->
                RevoDropdownMenuItem(stringResource(Res.string.dock_restore, label(slot.item)), {
                    apply(workspace.focus(slot.item))
                })
            }
            RevoDropdownMenuItem(stringResource(Res.string.lock_layout), { apply(workspace.copy(locked = true)) })
        }
    }
}
