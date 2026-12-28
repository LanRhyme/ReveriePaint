/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import com.reverie.paint.studio.ShortcutDragOptions
import com.reverie.paint.studio.ShortcutDragSource
import com.reverie.paint.studio.ShortcutFilterBar
import com.reverie.paint.studio.ShortcutGlobalOptions
import com.reverie.paint.studio.ShortcutLookupDialog
import com.reverie.paint.studio.ShortcutStatus
import com.reverie.paint.ui.components.SliderReadout
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.*
import top.reverienook.revo.ui.RevoChip
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoTheme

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
    val undo = vm.shortcutInput.undo?.let { old ->
        {
            vm.commitBindings(old)
            vm.shortcutInput.undo = null
        }
    }
    ShortcutFilterBar(status, setStatus, ShortcutStatus.entries, undo) {
        if (filters) FilterGroup.entries.forEach { item ->
            RevoChip(stringResource(item.label), { setGroup(item) }, selected = item == group)
        }
    }
}

@Composable
internal fun ShortcutModifierPage(vm: PaintViewModel) {
    val input = vm.shortcutInput
    ShortcutDragOptions(
        input.overrides,
        overridden = { findShortcutDefinitionForKey(vm.shortcutBindings, it.key) != null },
        onChange = {
            input.overrides = it
            vm.saveShortcutInput()
        },
    ) {
        val behavior = ShortcutBehavior(vm.shortcutAutoRepeatEnabled, vm.shortcutHoldTemporaryTools, input.threshold)
        ShortcutGlobalOptions(
            behavior,
            onChange = { next ->
                if (next.autoRepeat != behavior.autoRepeat) vm.updateShortcutAutoRepeat(next.autoRepeat)
                if (next.holdTemporary != behavior.holdTemporary) vm.updateShortcutHoldTemporaryTools(next.holdTemporary)
                if (next.threshold != behavior.threshold) input.threshold = next.threshold
            },
            onFinishThreshold = { vm.saveShortcutInput() },
        ) { title ->
            val range = ShortcutBehavior.holdRange
            SliderReadout(title, input.threshold.toFloat(), range.first.toFloat()..range.last.toFloat(), "ms", 0) {
                input.threshold = it.toInt()
                vm.saveShortcutInput()
            }
        }
    }
}

@Composable
internal fun ShortcutSource(vm: PaintViewModel, query: String, onModifiers: () -> Unit) {
    val colors = RevoTheme.colors
    ShortcutDragSource(
        query, vm.currentToolId, vm.shortcutInput.overrides,
        overridden = { findShortcutDefinitionForKey(vm.shortcutBindings, it.key) != null },
        onModifiers = onModifiers,
    )
    if (query in listOf("VolumeUp", "VolumeDown") && vm.physicalButtons.volume(query == "VolumeUp").enabled) {
        Text(stringResource(R.string.shortcut_key_source), color = colors.accent, fontSize = 12.sp)
    }
}

@Composable
internal fun ShortcutLookup(vm: PaintViewModel, dismiss: () -> Unit, lookup: (String) -> Unit) {
    DisposableEffect(vm) {
        vm.isShortcutRecordingActive = true
        onDispose { vm.isShortcutRecordingActive = false }
    }
    ShortcutLookupDialog(dismiss, lookup) { event ->
        when {
            event.type == KeyEventType.KeyDown -> keyEventToString(event).takeIf { it.isNotBlank() }
            event.key == Key.AltLeft || event.key == Key.AltRight ->
                if (event.nativeKeyEvent.isCtrlPressed) "Ctrl + Alt" else "Alt"
            else -> null
        }
    }
}
