// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

enum class StudioBrushPackKind { Sampled, Round, Tip, Preset, Pixel }

/** [ordinal] is the one-based position in this pack and can repeat across packs. */
@Immutable
data class StudioBrushPackChoice(
    val name: String,
    val pack: String,
    val ordinal: Int,
    /** Plain image tips have no preset diameter. Their mask width is a different measurement. */
    val diameter: Int?,
    val kind: StudioBrushPackKind,
)

/** Keep original indices even if two selected files contain identical brush descriptions. */
internal class StudioBrushPackSelection(private val choices: List<StudioBrushPackChoice>, capacity: Int) {
    private val limit = capacity.coerceAtLeast(0)
    var query by mutableStateOf("")
    var selected by mutableStateOf<Set<Int>>(emptySet())
        private set
    val remaining get() = limit - selected.size
    val matches by derivedStateOf {
        val term = query.trim()
        choices.indices.filter { index ->
            val choice = choices[index]
            term.isEmpty() || choice.name.contains(term, true) || choice.pack.contains(term, true)
        }
    }
    val next by derivedStateOf {
        matches.asSequence().filterNot { it in selected }.take(remaining).toList()
    }

    fun toggle(index: Int) {
        if (index in selected) selected -= index
        else if (remaining > 0 && index in choices.indices) selected += index
    }

    fun selectMatches() {
        selected += next
    }

    fun clear() {
        selected = emptySet()
    }

    fun result(): Set<Int> = selected.sorted().toSet()
}

/** Select part of a pack within the available capacity. [onImport] receives zero-based indices in [choices]. */
@Composable
fun StudioBrushPackPicker(
    choices: List<StudioBrushPackChoice>,
    capacity: Int,
    onImport: (Set<Int>) -> Unit,
    onDismiss: () -> Unit,
    title: StringResource = Res.string.abr_picker_title,
) {
    val picker = remember(choices, capacity, title) { StudioBrushPackSelection(choices, capacity) }
    val search = remember { FocusRequester() }
    fun submit() {
        if (picker.selected.isNotEmpty()) onImport(picker.result())
    }
    val shortcuts = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val ctrl = event.isCtrlPressed || event.isMetaPressed
        when {
            event.key == Key.Escape -> if (picker.query.isEmpty()) onDismiss() else picker.query = ""
            ctrl && event.key == Key.F -> search.requestFocus()
            ctrl && (event.key == Key.Enter || event.key == Key.NumPadEnter) -> submit()
            else -> return@onPreviewKeyEvent false
        }
        true
    }
    RevoDialogSurface(onDismiss, shortcuts.heightIn(max = 600.dp), maxWidth = 528.dp) {
        LaunchedEffect(picker) { search.requestFocus() }
        Text(
            stringResource(title), color = RevoTheme.colors.text,
            fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
        )
        Text(
            stringResource(Res.string.abr_picker_status, picker.selected.size, picker.remaining, choices.size),
            Modifier.padding(top = 4.dp, bottom = 10.dp), color = RevoTheme.colors.subText, fontSize = 13.sp,
        )
        RevoSearchBar(
            query = picker.query, onQueryChange = { picker.query = it },
            placeholder = stringResource(Res.string.abr_picker_search),
            clearDescription = stringResource(Res.string.settings_search_clear),
            modifier = Modifier.focusRequester(search),
        )
        // Both actions disable themselves. Keep shortcuts and Tab navigation active when their focus target goes away.
        BrushPackSelectionActions(picker) { search.requestFocus() }
        RevoDivider()
        val scroll = rememberLazyListState()
        LaunchedEffect(picker, picker.query) { scroll.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll) {
            if (picker.matches.isEmpty()) {
                item {
                    Text(
                        stringResource(Res.string.abr_picker_empty), Modifier.padding(vertical = 14.dp),
                        color = RevoTheme.colors.subText, fontSize = 14.sp,
                    )
                }
            }
            items(picker.matches, key = { it }) { index ->
                val checked = index in picker.selected
                BrushPackChoiceRow(choices[index], checked, checked || picker.remaining > 0) { picker.toggle(index) }
            }
        }
        RevoDivider()
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RevoTextButton(onDismiss) { Text(stringResource(Res.string.common_cancel)) }
            RevoTextButton(::submit, primary = true, enabled = picker.selected.isNotEmpty()) {
                Text(stringResource(Res.string.common_import))
            }
        }
    }
}

@Composable
private fun BrushPackSelectionActions(picker: StudioBrushPackSelection, focusSearch: () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val count = picker.next.size
        RevoTextButton({ picker.selectMatches(); focusSearch() }, enabled = count > 0) {
            val action = when {
                count > 0 && count == picker.matches.size && picker.query.isBlank() ->
                    stringResource(Res.string.brush_batch_select_all)
                count == 0 || count == picker.matches.size -> stringResource(Res.string.abr_picker_matches)
                picker.selected.isEmpty() -> stringResource(Res.string.abr_picker_first, count)
                else -> stringResource(Res.string.abr_picker_more, count)
            }
            Text(action, fontSize = 13.sp)
        }
        RevoTextButton({ picker.clear(); focusSearch() }, enabled = picker.selected.isNotEmpty()) {
            Text(stringResource(Res.string.abr_picker_clear), fontSize = 13.sp)
        }
    }
}

@Composable
private fun BrushPackChoiceRow(choice: StudioBrushPackChoice, checked: Boolean, enabled: Boolean, toggle: () -> Unit) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.card)
    Row(
        Modifier.fillMaxWidth().clip(shape).revoHover(enabled, shape)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox) { toggle() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RevoCheckbox(checked, null, enabled = enabled)
        Column(Modifier.weight(1f).alpha(if (enabled) 1f else .55f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    choice.name, Modifier.weight(1f), color = colors.text, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(Res.string.abr_picker_ordinal, choice.ordinal),
                    color = colors.subText, fontSize = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    choice.pack, Modifier.weight(1f), color = colors.subText, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(choice.tipDescription(), color = colors.subText, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun StudioBrushPackChoice.tipDescription(): String {
    val label = when (kind) {
        StudioBrushPackKind.Sampled -> Res.string.abr_picker_sampled
        StudioBrushPackKind.Round -> Res.string.abr_picker_round
        StudioBrushPackKind.Tip -> Res.string.stamp_bundle_plain
        StudioBrushPackKind.Preset -> Res.string.stamp_bundle_preset
        StudioBrushPackKind.Pixel -> Res.string.stamp_bundle_pixel
    }
    val text = stringResource(label)
    return if (diameter == null) text else stringResource(Res.string.abr_picker_tip, diameter, text)
}
