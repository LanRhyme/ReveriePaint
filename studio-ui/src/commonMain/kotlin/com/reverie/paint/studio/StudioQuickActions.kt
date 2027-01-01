// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.workspace.DockItem
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoColorDot
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

private val shortcuts = listOf(
    Command.Undo to Icons.AutoMirrored.Rounded.Undo,
    Command.Redo to Icons.AutoMirrored.Rounded.Redo,
    Command.Save to Icons.Rounded.Save,
    Command.AddLayer to Icons.Rounded.Add,
    Command.Duplicate to Icons.Rounded.LibraryAdd,
    Command.SelectAll to Icons.Rounded.SelectAll,
    Command.Deselect to Icons.Rounded.Deselect,
    Command.Copy to Icons.Rounded.ContentCopy,
    Command.Cut to Icons.Rounded.ContentCut,
    Command.Paste to Icons.Rounded.ContentPaste,
    Command.ZoomOut to Icons.Rounded.ZoomOut,
    Command.ZoomIn to Icons.Rounded.ZoomIn,
    Command.Fit to Icons.Rounded.FitScreen,
    Command.RotateLeft to Icons.AutoMirrored.Rounded.RotateLeft,
    Command.RotateRight to Icons.AutoMirrored.Rounded.RotateRight,
    Command.Mirror to Icons.Rounded.Flip,
    Command.FlipVertical to Icons.Rounded.FlipCameraAndroid,
    Command.LockView to Icons.Rounded.Lock,
)

@Composable
fun StudioQuickActions(state: StudioState, onCommand: (Command) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val labels = maxWidth >= 312.dp && maxHeight >= 260.dp
        DockQuickGrid(shortcuts.size, if (labels) 142.dp else 36.dp) { index ->
            val (command, icon) = shortcuts[index]
            val title = stringResource(command.title)
            val enabled = state.available(command)
            val selected = when (command) {
                Command.Mirror -> state.viewport.mirrored
                Command.FlipVertical -> state.viewport.flippedY
                Command.LockView -> state.viewport.locked
                else -> null
            }
            if (labels) {
                RevoTextButton(
                    { onCommand(command) }, Modifier.fillMaxWidth(), primary = selected == true, enabled = enabled,
                ) {
                    Icon(icon, null, Modifier.size(16.dp))
                    Text(title, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                val hotkey = state.shortcuts.primary(command)
                val hint = if (hotkey.isEmpty()) title else "$title  ($hotkey)"
                ActionIcon(icon, hint, enabled, selected = selected) {
                    onCommand(command)
                }
            }
        }
    }
}

/** Prefer an existing editor. When a hidden editor is locked out, keep its popup out of the layout. */
@Composable
internal fun QuickEditor(
    state: StudioState,
    item: DockItem,
    icon: ImageVector,
    title: String,
    swatch: Color? = null,
    selected: Boolean? = null,
    railSwatch: Boolean = false,
    body: @Composable () -> Unit,
) {
    QuickEditor(state, item, title, trigger = { open ->
        if (swatch == null) ActionIcon(icon, title, enabled = !state.busy, selected = selected, onClick = open)
        else if (railSwatch) {
            PaintingRailSwatch(
                swatch, Modifier.size(32.dp).colorDropSource(state).clickable(onClickLabel = title, onClick = open),
            )
        } else RevoColorDot(swatch, title, open, size = 32.dp)
    }, body = body)
}

@Composable
internal fun QuickEditor(
    state: StudioState,
    item: DockItem,
    title: String,
    trigger: @Composable (() -> Unit) -> Unit,
    body: @Composable () -> Unit,
) {
    var popup by remember { mutableStateOf(false) }
    val open: () -> Unit = {
        val layout = state.workspace
        if (state.studio && layout.locked && item !in layout.items) popup = true
        else state.openEditor(item)
    }
    trigger(open)
    if (popup) {
        RevoDialogSurface({ popup = false }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 15.sp)
                ActionIcon(Icons.Rounded.Close, stringResource(Res.string.layout_close)) { popup = false }
            }
            Box(Modifier.fillMaxWidth().height(420.dp)) { body() }
        }
    }
}
