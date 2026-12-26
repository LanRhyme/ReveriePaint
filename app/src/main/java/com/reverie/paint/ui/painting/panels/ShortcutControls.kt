/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import com.reverie.paint.ui.components.SliderReadout
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.*
import com.reverie.paint.ui.components.*
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

internal enum class ShortcutStatus(val label: Int) {
    ALL(R.string.shortcut_all_states),
    BOUND(R.string.shortcut_bound),
    EMPTY(R.string.shortcut_unbound_only),
    MODIFIED(R.string.shortcut_modified_only),
    NEW(R.string.shortcut_new_items),
    CONFLICT(R.string.shortcut_key_conflicts);

    fun accepts(
        def: ShortcutDefinition, keys: List<String>, conflicts: Set<String>, bindings: Map<String, List<String>>,
    ) = when (this) {
        ALL -> true
        BOUND -> keys.isNotEmpty()
        EMPTY -> keys.isEmpty()
        MODIFIED -> isShortcutCustomized(bindings, def)
        NEW -> def.added
        CONFLICT -> def.id in conflicts
    }
}

internal enum class FilterGroup(val label: Int) {
    ALL(R.string.shortcut_all_actions),
    NEW(R.string.shortcut_new_items),
    ITEMS(R.string.shortcut_filter_items),
    ACTIONS(R.string.shortcut_filter_actions),
    GROUPS(R.string.shortcut_filter_groups);

    fun accepts(def: ShortcutDefinition) = when (this) {
        ALL -> true
        NEW -> def.added
        ITEMS -> def.section != ShortcutSection.FILTER_CONTROLS && def.section != ShortcutSection.FILTER_GROUPS
        ACTIONS -> def.section == ShortcutSection.FILTER_CONTROLS
        GROUPS -> def.section == ShortcutSection.FILTER_GROUPS
    }
}

@Composable
private fun Segments(labels: List<Int>, index: Int, onSelect: (Int) -> Unit) {
    val colors = RevoTheme.colors
    RevoSegmentedBar(labels.size, index, onSelect, Modifier.fillMaxWidth().height(36.dp)) { i, selected ->
        Text(stringResource(labels[i]), color = if (selected) colors.onAccent else colors.text,
            fontSize = 12.sp, maxLines = 1, modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
internal fun ShortcutTabs(modifiers: Boolean, onChange: (Boolean) -> Unit) {
    Segments(listOf(R.string.shortcut_bind_tab, R.string.shortcut_mod_tab), if (modifiers) 1 else 0) {
        onChange(it == 1)
    }
}

@Composable
internal fun ShortcutFilters(
    vm: PaintViewModel, status: ShortcutStatus, setStatus: (ShortcutStatus) -> Unit,
    group: FilterGroup, setGroup: (FilterGroup) -> Unit, filters: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        vm.shortcutInput.undo?.let { old ->
            RevoChip(stringResource(R.string.shortcut_undo_changes), {
                vm.commitBindings(old)
                vm.shortcutInput.undo = null
            })
        }
        Box {
            RevoChip(stringResource(status.label) + " ▾", { open = true }, selected = status != ShortcutStatus.ALL)
            RevoDropdownMenu(open, { open = false }) {
                ShortcutStatus.entries.forEach { item ->
                    RevoDropdownMenuItem(stringResource(item.label), { setStatus(item); open = false },
                        selected = status == item)
                }
            }
        }
        if (filters) FilterGroup.entries.forEach { item ->
            RevoChip(stringResource(item.label), { setGroup(item) }, selected = item == group)
        }
    }
}

@Composable
internal fun ShortcutModifierPage(vm: PaintViewModel) {
    val colors = RevoTheme.colors
    val scopes = listOf("global", "brush", "eraser")
    var selected by remember { mutableIntStateOf(0) }
    val scope = scopes[selected]
    val input = vm.shortcutInput
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(stringResource(R.string.shortcut_drag_title), color = colors.text, fontSize = 14.sp)
        Segments(listOf(R.string.shortcut_drag_global, R.string.tool_brush, R.string.tool_eraser), selected) {
            selected = it
        }
        Text(stringResource(R.string.shortcut_mod_explain), color = colors.subText, fontSize = 11.sp)
        DragKey.entries.forEach { key ->
            val slot = key.slot(scope)
            val overridden = findShortcutDefinitionForKey(vm.shortcutBindings, key.key) != null
            val current = input.overrides[slot] ?: key.default.takeIf { selected == 0 }
            var open by remember(slot) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(key.key, color = colors.text, fontSize = 13.sp)
                    if (selected != 0) Text(stringResource(key.resolve(input.overrides, "global").label),
                        color = colors.subText, fontSize = 10.sp)
                }
                Box {
                    RevoChip(stringResource(current?.label ?: R.string.shortcut_drag_inherit) + " ▾", { open = true })
                    RevoDropdownMenu(open, { open = false }) {
                        if (selected != 0) {
                            RevoDropdownMenuItem(stringResource(R.string.shortcut_drag_inherit), {
                                input.overrides -= slot
                                vm.saveShortcutInput()
                                open = false
                            }, selected = current == null)
                        }
                        DragAction.entries.forEach { item ->
                            RevoDropdownMenuItem(stringResource(item.label), {
                                input.overrides += slot to item
                                vm.saveShortcutInput()
                                open = false
                            }, selected = current == item, enabled = !overridden || item == DragAction.OFF)
                        }
                    }
                }
            }
            if (overridden) Text(stringResource(R.string.shortcut_drag_conflict, key.key),
                color = colors.error, fontSize = 11.sp)
        }
        ShortcutGlobalOptions(vm.shortcutAutoRepeatEnabled, { vm.updateShortcutAutoRepeat(it) },
            vm.shortcutHoldTemporaryTools, { vm.updateShortcutHoldTemporaryTools(it) })
        if (vm.shortcutHoldTemporaryTools) {
            SliderReadout(
                stringResource(R.string.shortcut_threshold, input.threshold),
                input.threshold.toFloat(), 120f..600f, "ms", 0,
            ) {
                input.threshold = it.toInt()
                vm.saveShortcutInput()
            }
            RevoSlider(value = input.threshold.toFloat(), onValueChange = { input.threshold = it.toInt() },
                modifier = Modifier.height(20.dp), valueRange = 120f..600f,
                onValueChangeFinished = { vm.saveShortcutInput() })
        }
        RevoTextButton(onClick = {
            input.overrides = input.overrides.filterKeys { !it.startsWith("$scope:") }
            vm.saveShortcutInput()
        }) { Text(stringResource(R.string.settings_shortcut_reset)) }
    }
}

@Composable
internal fun ShortcutSource(vm: PaintViewModel, query: String, onModifiers: () -> Unit) {
    val colors = RevoTheme.colors
    val key = DragKey.forKey(query)
    if (key != null) {
        val used = findShortcutDefinitionForKey(vm.shortcutBindings, query) != null
        val text = if (used) stringResource(R.string.shortcut_drag_conflict, query)
            else stringResource(R.string.shortcut_mod_tab) + " · " +
                stringResource(key.resolve(vm.shortcutInput.overrides, vm.currentToolId).label)
        RevoTextButton(onClick = onModifiers) { Text(text) }
    }
    if (query in listOf("VolumeUp", "VolumeDown") && vm.physicalButtons.volume(query == "VolumeUp").enabled) {
        Text(stringResource(R.string.shortcut_key_source), color = colors.accent, fontSize = 12.sp)
    }
}

@Composable
internal fun ShortcutLookup(vm: PaintViewModel, dismiss: () -> Unit, lookup: (String) -> Unit) {
    val colors = RevoTheme.colors
    val focus = remember { FocusRequester() }
    DisposableEffect(vm) {
        vm.isShortcutRecordingActive = true
        onDispose { vm.isShortcutRecordingActive = false }
    }
    RevoDialogSurface(onDismissRequest = dismiss) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(Modifier.onPreviewKeyEvent { event ->
            val e = event.nativeKeyEvent
            if (event.key == Key.Escape) dismiss()
            else if (event.type == KeyEventType.KeyDown) {
                keyEventToString(event).takeIf { it.isNotBlank() }?.let(lookup)
            } else if (event.key == Key.AltLeft || event.key == Key.AltRight) {
                lookup(if (e.isCtrlPressed) "Ctrl + Alt" else "Alt")
            }
            true
        }.focusRequester(focus).focusable()) {
            Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.shortcut_reverse_help), color = colors.text, fontSize = 14.sp)
                RevoTextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) }
            }
        }
    }
}
