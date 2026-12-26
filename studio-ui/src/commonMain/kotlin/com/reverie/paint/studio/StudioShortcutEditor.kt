// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.MAX_SHORTCUT_KEYS_PER_ACTION
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private data class Target(val action: StudioAction, val slot: Int)

@Composable
fun ShortcutsDialog(state: StudioState, dismiss: () -> Unit) {
    RevoDialogSurface(dismiss, maxWidth = 570.dp) {
        ShortcutEditor(state.shortcuts, dismiss) {
            state.shortcuts = it
            dismiss()
        }
    }
}

@Composable
internal fun ColumnScope.ShortcutEditor(
    initial: StudioShortcuts, dismiss: () -> Unit, apply: (StudioShortcuts) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var target by remember { mutableStateOf<Target?>(null) }
    var section by remember { mutableIntStateOf(0) }
    val colors = RevoTheme.colors
    val current = target
    val toolsList = rememberLazyListState()
    val commandsList = rememberLazyListState()
    val actions = remember(section) {
        if (section == 0) StudioTool.entries + InkAction.entries else Command.entries
    }
    Text(stringResource(Res.string.shortcuts), color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(12.dp))
    if (current != null) {
        RecordBinding(current, draft, { target = null }) {
            draft = it
            target = null
        }
        return
    }
    RevoSegmentedBar(
        listOf(Res.string.panel_tools, Res.string.keys_actions, Res.string.keys_gestures).map { stringResource(it) },
        section, { section = it },
    )
    Spacer(Modifier.height(10.dp))
    if (section == 2) {
        Gestures()
    } else {
        Text(stringResource(Res.string.keys_hint), color = colors.subText, fontSize = 12.sp)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 340.dp).padding(vertical = 6.dp),
            state = if (section == 0) toolsList else commandsList,
        ) {
            items(actions, key = { it.bindingId }) { action ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(action.title), color = colors.text, fontSize = 13.sp,
                        modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    repeat(MAX_SHORTCUT_KEYS_PER_ACTION) { slot ->
                        val key = draft.keys(action).getOrNull(slot)
                        val empty = if (slot == 0) Res.string.keys_empty else Res.string.keys_alternate
                        RevoTextButton(
                            { target = Target(action, slot) },
                            modifier = Modifier.width(116.dp), primary = key != null,
                        ) {
                            Text(key ?: stringResource(empty), fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RevoTextButton({ draft = StudioShortcuts.Default }) { Text(stringResource(Res.string.keys_restore)) }
        Spacer(Modifier.weight(1f))
        RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
        RevoButton({ apply(draft) }) { Text(stringResource(Res.string.keys_apply)) }
    }
}

@Composable
private fun RecordBinding(
    target: Target, draft: StudioShortcuts, cancel: () -> Unit, accept: (StudioShortcuts) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val colors = RevoTheme.colors
    var conflict by remember { mutableStateOf<String?>(null) }
    var unsupported by remember { mutableStateOf(false) }
    val action = target.action
    Column(
        Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            if (event.key == Key.Escape) {
                cancel()
                return@onPreviewKeyEvent true
            }
            if (event.key == Key.Tab) return@onPreviewKeyEvent false
            if (event.key == Key.CtrlLeft || event.key == Key.CtrlRight ||
                event.key == Key.ShiftLeft || event.key == Key.ShiftRight
            ) return@onPreviewKeyEvent true
            val key = event.studioChord()
            val owner = key?.let(draft::owner)
            unsupported = key == null
            conflict = null
            if (key != null) {
                if (owner != null && owner != action) conflict = key
                else accept(draft.assign(action, target.slot, key))
            }
            true
        }.focusRequester(focus).focusable(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(action.title), color = colors.text, fontSize = 16.sp)
        Text(stringResource(Res.string.keys_listen), color = colors.subText, fontSize = 13.sp)
        if (unsupported) Text(stringResource(Res.string.keys_unsupported), color = colors.error, fontSize = 13.sp)
        val key = conflict
        val owner = key?.let(draft::owner)
        if (key != null && owner != null) {
            Text(
                stringResource(Res.string.keys_conflict, key, stringResource(owner.title)),
                color = colors.error, fontSize = 13.sp,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (target.slot in draft.keys(action).indices) {
                RevoTextButton({ accept(draft.assign(action, target.slot, null)) }) {
                    Text(stringResource(Res.string.keys_clear))
                }
            }
            Spacer(Modifier.weight(1f))
            RevoTextButton(cancel) { Text(stringResource(Res.string.cancel)) }
            if (key != null) {
                RevoButton({ accept(draft.assign(action, target.slot, key, transfer = true)) }) {
                    Text(stringResource(Res.string.keys_move))
                }
            }
        }
    }
    LaunchedEffect(target) { focus.requestFocus() }
}

@Composable
private fun Gestures() {
    val colors = RevoTheme.colors
    val drag = stringResource(Res.string.drag)
    val rows = listOf(
        Res.string.use_space to "Space + $drag",
        Res.string.sample_shortcut to "Alt + $drag",
        Res.string.free_drag to "Shift + $drag",
        Res.string.use_scroll to stringResource(Res.string.wheel),
    )
    Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
        for ((label, shortcut) in rows) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), color = colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(shortcut, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.accentHi)
            }
        }
    }
}
