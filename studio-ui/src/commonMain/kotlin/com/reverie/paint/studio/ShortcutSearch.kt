// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

enum class ShortcutStatus(val label: StringResource) {
    ALL(Res.string.shortcut_all_states),
    BOUND(Res.string.shortcut_bound),
    EMPTY(Res.string.shortcut_unbound_only),
    MODIFIED(Res.string.shortcut_modified_only),
    NEW(Res.string.shortcut_new_items),
    CONFLICT(Res.string.shortcut_key_conflicts);

    fun accepts(keys: List<String>, modified: Boolean, added: Boolean = false, conflict: Boolean = false) = when (this) {
        ALL -> true
        BOUND -> keys.isNotEmpty()
        EMPTY -> keys.isEmpty()
        MODIFIED -> modified
        NEW -> added
        CONFLICT -> conflict
    }
}

@Composable
fun ShortcutSearch(
    query: String, exact: Boolean, onChange: (String) -> Unit, onLookup: () -> Unit, inputGuard: Modifier = Modifier,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) {
            RevoSearchBar(
                query = query, onQueryChange = onChange, placeholder = stringResource(Res.string.shortcut_search_hint),
                clearDescription = stringResource(Res.string.clear), modifier = inputGuard,
            )
        }
        RevoChip(stringResource(Res.string.shortcut_reverse_key), onLookup, selected = exact)
    }
}

@Composable
fun ShortcutFilterBar(
    status: ShortcutStatus,
    setStatus: (ShortcutStatus) -> Unit,
    options: List<ShortcutStatus>,
    undo: (() -> Unit)?,
    extra: @Composable RowScope.() -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (undo != null) RevoChip(stringResource(Res.string.shortcut_undo_changes), undo)
        Box {
            RevoChip(stringResource(status.label) + " ▾", { open = true }, selected = status != ShortcutStatus.ALL)
            RevoDropdownMenu(open, { open = false }) {
                options.forEach { item ->
                    RevoDropdownMenuItem(
                        stringResource(item.label), { setStatus(item); open = false }, selected = status == item,
                    )
                }
            }
        }
        extra()
    }
}

@Composable
fun ShortcutLookupDialog(dismiss: () -> Unit, lookup: (String) -> Unit, resolve: (KeyEvent) -> String?) {
    val focus = remember { FocusRequester() }
    RevoDialogSurface(onDismissRequest = dismiss) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(Modifier.onPreviewKeyEvent { event ->
            if (event.key == Key.Escape) dismiss() else resolve(event)?.let(lookup)
            true
        }.focusRequester(focus).focusable().padding(16.dp)) {
            Text(stringResource(Res.string.shortcut_reverse_help), color = RevoTheme.colors.text, fontSize = 14.sp)
            RevoTextButton(onClick = dismiss) { Text(stringResource(Res.string.common_cancel)) }
        }
    }
}
