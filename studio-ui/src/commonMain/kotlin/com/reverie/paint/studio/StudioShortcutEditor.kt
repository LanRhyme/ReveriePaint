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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ShortcutBehavior
import com.reverie.paint.model.shortcutKeysOverlap
import com.reverie.paint.model.shortcutMatchesQuery
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private data class Target(val action: StudioAction, val slot: Int)

@Composable
fun ShortcutsDialog(state: StudioState, dismiss: () -> Unit) {
    RevoDialogSurface(dismiss, maxWidth = 570.dp) {
        ShortcutEditor(state.shortcuts, dismiss, state.shortcutBehavior, { state.shortcutBehavior = it }) {
            state.shortcuts = it
            dismiss()
        }
    }
}

@Composable
internal fun ColumnScope.ShortcutEditor(
    initial: StudioShortcuts,
    dismiss: () -> Unit,
    behavior: ShortcutBehavior = ShortcutBehavior(),
    onBehavior: (ShortcutBehavior) -> Unit = {},
    apply: (StudioShortcuts) -> Unit,
) {
    var options by remember(behavior) { mutableStateOf(behavior) }
    var draft by remember(initial) { mutableStateOf(initial) }
    var undo by remember(initial) { mutableStateOf<StudioShortcuts?>(null) }
    var preview by remember { mutableStateOf<StudioShortcuts?>(null) }
    var target by remember { mutableStateOf<Target?>(null) }
    var section by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var exact by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(ShortcutStatus.ALL) }
    var lookup by remember { mutableStateOf(false) }
    var presets by remember { mutableStateOf(false) }
    var exchange by remember { mutableStateOf(false) }
    val colors = RevoTheme.colors

    fun search(value: String, strict: Boolean = false) {
        query = value
        exact = strict
        section = 0
        status = ShortcutStatus.ALL
    }
    fun update(next: StudioShortcuts) {
        if (next.changedFrom(draft) != 0) {
            undo = draft
            draft = next
        }
    }

    Text(stringResource(Res.string.shortcuts), color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    target?.let { selected ->
        RecordBinding(selected, draft, { target = null }) {
            update(it)
            target = null
        }
        return
    }
    ShortcutSearch(query, exact, { search(it) }, { lookup = true })
    Spacer(Modifier.height(6.dp))
    RevoSegmentedBar(
        listOf(
            Res.string.shortcut_all_actions, Res.string.panel_tools, Res.string.keys_actions, Res.string.shortcut_mod_tab,
        ).map { stringResource(it) },
        section, { selected -> search(""); section = selected },
    )
    Spacer(Modifier.height(8.dp))
    if (section == 3) {
        Gestures(options) { options = it }
    } else {
        val all = StudioShortcuts.actions
        val labels = all.map { stringResource(it.title) }
        val actions = remember(section, query, exact, status, draft, labels) {
            all.filterIndexed { i, action ->
                val keys = draft.keys(action)
                (section == 0 || (section == 2) == (action is Command)) &&
                    status.accepts(keys, keys != action.defaults) &&
                    if (exact) keys.any { shortcutKeysOverlap(query, it) }
                    else shortcutMatchesQuery(action.bindingId, labels[i], keys, query)
            }
        }
        val list = key(query, section, exact, status) { rememberLazyListState() }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 420.dp),
            state = list, verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                ShortcutSchemeRow(draft.preset, { presets = true }, { exchange = true })
                ShortcutFilterBar(
                    status, { status = it },
                    listOf(ShortcutStatus.ALL, ShortcutStatus.BOUND, ShortcutStatus.EMPTY, ShortcutStatus.MODIFIED),
                    undo?.let { previous -> { draft = previous; undo = null } },
                ) {
                    Text(
                        stringResource(Res.string.shortcut_total_count, actions.size) + " · " +
                            stringResource(
                                Res.string.shortcut_custom_count, draft.changedFrom(StudioShortcuts.Default),
                            ),
                        fontSize = 11.sp, color = colors.subText,
                    )
                }
                val message = if (actions.isEmpty()) Res.string.shortcut_search_empty else Res.string.keys_hint
                Text(stringResource(message), color = colors.subText, fontSize = 12.sp)
            }
            items(actions, key = { it.bindingId }) { action ->
                val keys = draft.keys(action)
                ShortcutRow(
                    stringResource(action.title), keys, keys != action.defaults, hasConflict = false,
                    onRecord = { target = Target(action, 0) }, onReset = { preview = draft.reset(action) },
                    onSlot = { target = Target(action, it) },
                )
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RevoTextButton({ preview = StudioShortcuts.Default }) { Text(stringResource(Res.string.keys_restore)) }
        Spacer(Modifier.weight(1f))
        RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
        RevoButton({ onBehavior(options); apply(draft) }) { Text(stringResource(Res.string.keys_apply)) }
    }
    if (lookup) {
        ShortcutLookupDialog({ lookup = false }, { key -> search(key, true); lookup = false }) { event ->
            if (event.type == KeyEventType.KeyDown) event.studioChord() else null
        }
    }
    if (presets) {
        ShortcutPresetDialog(draft.preset, { presets = false }) { selected ->
            preview = StudioShortcuts.preset(selected)
            presets = false
        }
    }
    if (exchange) {
        ShortcutSchemeDialog(
            draft.encode(),
            onImport = { text ->
                preview = draft.merge(text)
                preview != null
            },
            onDismiss = { exchange = false },
        )
    }
    preview?.let { next ->
        RevoConfirmDialog(
            title = stringResource(Res.string.shortcut_scheme_title),
            message = stringResource(Res.string.shortcut_changed_count, next.changedFrom(draft)),
            onConfirm = { update(next); preview = null },
            onDismissRequest = { preview = null },
            confirmText = stringResource(Res.string.common_confirm),
            cancelText = stringResource(Res.string.common_cancel),
        )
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
private fun ColumnScope.Gestures(behavior: ShortcutBehavior, onChange: (ShortcutBehavior) -> Unit) {
    val colors = RevoTheme.colors
    val drag = stringResource(Res.string.drag)
    val rows = listOf(
        Res.string.use_space to "Space + $drag",
        Res.string.sample_shortcut to "Alt + $drag",
        Res.string.shortcut_drag_size to "Ctrl + Alt + $drag",
        Res.string.shortcut_section_view_zoom to "Ctrl + Space + $drag",
        Res.string.free_drag to "Shift + $drag",
        Res.string.use_scroll to stringResource(Res.string.wheel),
    )
    Column(
        Modifier.weight(1f, fill = false).heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ShortcutGlobalOptions(behavior, onChange)
        for ((label, shortcut) in rows) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), color = colors.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(shortcut, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.accentHi)
            }
        }
    }
}
