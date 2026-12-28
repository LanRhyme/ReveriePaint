// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.DragAction
import com.reverie.paint.model.DragKey
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val dragScopes = listOf("global", "brush", "eraser")

internal fun DragKey.activeInAnyScope(drags: Map<String, DragAction>) =
    dragScopes.any { resolve(drags, it) != DragAction.OFF }

private val DragAction.title get() = when (this) {
    DragAction.PAN -> Res.string.tool_pan
    DragAction.ROTATE -> Res.string.shortcut_drag_rotate
    DragAction.PICK -> Res.string.tool_picker
    DragAction.SIZE -> Res.string.shortcut_drag_size
    DragAction.ZOOM -> Res.string.tool_zoom
    DragAction.PALETTE -> Res.string.shortcut_drag_palette
    DragAction.ERASE -> Res.string.tool_eraser
    DragAction.OFF -> Res.string.shortcut_drag_off
}

@Composable
fun ShortcutDragSource(
    query: String,
    tool: String,
    drags: Map<String, DragAction>,
    overridden: (DragKey) -> Boolean,
    onModifiers: () -> Unit,
) {
    val key = DragKey.forKey(query) ?: return
    val text = if (overridden(key)) stringResource(Res.string.shortcut_drag_conflict, query)
    else stringResource(Res.string.shortcut_mod_tab) + " · " + stringResource(key.resolve(drags, tool).title)
    RevoTextButton(onClick = onModifiers) { Text(text) }
}

/** Android persists each edit immediately. A desktop dialog owns a draft until Apply. */
@Composable
fun ShortcutDragOptions(
    drags: Map<String, DragAction>,
    overridden: (DragKey) -> Boolean,
    onChange: (Map<String, DragAction>) -> Unit,
    modifier: Modifier = Modifier,
    globalOptions: @Composable () -> Unit,
) {
    val colors = RevoTheme.colors
    val labels = listOf(Res.string.shortcut_drag_global, Res.string.tool_brush, Res.string.tool_eraser)
    var selected by remember { mutableIntStateOf(0) }
    val scope = dragScopes[selected]
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(stringResource(Res.string.shortcut_drag_title), color = colors.text, fontSize = 14.sp)
        RevoSegmentedBar(labels.size, selected, { selected = it }, Modifier.fillMaxWidth().height(36.dp)) { i, active ->
            Text(
                stringResource(labels[i]), color = if (active) colors.onAccent else colors.text,
                fontSize = 12.sp, maxLines = 1, modifier = Modifier.align(Alignment.Center),
            )
        }
        Text(stringResource(Res.string.shortcut_mod_explain), color = colors.subText, fontSize = 11.sp)
        for (key in DragKey.entries) {
            val slot = key.slot(scope)
            val current = drags[slot] ?: key.default.takeIf { selected == 0 }
            val conflict = overridden(key)
            var open by remember(slot) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(key.key, color = colors.text, fontSize = 13.sp)
                    if (selected != 0) {
                        Text(
                            stringResource(key.resolve(drags, "global").title),
                            color = colors.subText, fontSize = 10.sp,
                        )
                    }
                }
                Box {
                    val label = stringResource(current?.title ?: Res.string.shortcut_drag_inherit)
                    RevoChip("$label ▾", { open = true })
                    RevoDropdownMenu(open, { open = false }) {
                        if (selected != 0) {
                            RevoDropdownMenuItem(stringResource(Res.string.shortcut_drag_inherit), {
                                onChange(drags - slot)
                                open = false
                            }, selected = current == null)
                        }
                        for (action in DragAction.entries) {
                            RevoDropdownMenuItem(stringResource(action.title), {
                                onChange(drags + (slot to action))
                                open = false
                            }, selected = current == action, enabled = !conflict || action == DragAction.OFF)
                        }
                    }
                }
            }
            if (conflict) {
                Text(stringResource(Res.string.shortcut_drag_conflict, key.key), color = colors.error, fontSize = 11.sp)
            }
        }
        globalOptions()
        RevoTextButton({ onChange(drags.filterKeys { !it.startsWith("$scope:") }) }) {
            Text(stringResource(Res.string.settings_shortcut_reset))
        }
    }
}
