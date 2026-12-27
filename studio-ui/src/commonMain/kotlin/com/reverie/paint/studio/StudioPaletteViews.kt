// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Both color panels share the selection and history. The manager is hosted once above the dock. */
@Composable
fun StudioPaletteSwatches(state: StudioState, columns: Int = 8, compact: Boolean = false) {
    val palettes = state.palettes
    val count = columns.coerceIn(1, 16)
    val actions = @Composable {
        if (palettes.users.isNotEmpty()) PaletteChooser(state, iconOnly = true)
        ActionIcon(Icons.Rounded.Settings, stringResource(Res.string.palettes_title), !state.busy) {
            palettes.managing = true
        }
    }
    if (!compact && count == 8) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PaletteChooser(state) }
            ActionIcon(Icons.Rounded.Settings, stringResource(Res.string.palettes_title), !state.busy) {
                palettes.managing = true
            }
        }
        val canAdd = palettes.current != null && palettes.colors.size < StudioPalettes.MAX_COLORS
        val select = { hex: String -> if (!state.busy) state.selectColor(paletteColor(hex)) }
        PaintingSwatchGrid(
            palettes.colors, state.color.paletteHex(), ::paletteColor, select,
            onEmptySlotClick = if (canAdd && !state.busy) ({ palettes.add(state.color) }) else null,
        )
        if (palettes.recent.isNotEmpty()) {
            Text(stringResource(Res.string.palettes_recent), color = RevoTheme.colors.subText, fontSize = 12.sp)
            PaintingSwatchGrid(palettes.recent, state.color.paletteHex(), ::paletteColor, select)
        }
        return
    }
    // Leave the original palette in view. Below the minimum grid width the controls follow it.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val beside = maxWidth >= (count * 19 + 42).dp
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Swatches(state, palettes.colors, count) }
                if (beside) Column(Modifier.padding(start = 4.dp)) { actions() }
            }
            if (!beside) Row(Modifier.horizontalScroll(rememberScrollState())) { actions() }
            if (palettes.recent.isNotEmpty()) {
                Text(stringResource(Res.string.palettes_recent), color = RevoTheme.colors.subText, fontSize = 12.sp)
                Swatches(state, palettes.recent, count)
            }
        }
    }
}

@Composable
private fun PaletteChooser(state: StudioState, iconOnly: Boolean = false) {
    val palettes = state.palettes
    val builtIn = stringResource(Res.string.palettes_default)
    val name = palettes.current?.name ?: builtIn
    val choose = stringResource(Res.string.palettes_choose)
    var open by remember(state) { mutableStateOf(false) }
    Box {
        if (iconOnly) {
            ActionIcon(Icons.Rounded.Palette, "$choose  ($name)", !state.busy) { open = true }
        } else {
            RevoTextButton(
                { open = true }, Modifier.fillMaxWidth().semantics { contentDescription = choose },
                enabled = !state.busy,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(16.dp))
                }
            }
        }
        RevoDropdownMenu(open, { open = false }) {
            RevoDropdownMenuItem(
                builtIn, { palettes.select(null); open = false }, selected = palettes.selectedId == null,
            )
            for (item in palettes.users) {
                RevoDropdownMenuItem(
                    item.name, { palettes.select(item.id); open = false }, selected = palettes.selectedId == item.id,
                )
            }
        }
    }
}

@Composable
private fun Swatches(
    state: StudioState,
    values: List<String>,
    columns: Int,
    selected: Int = values.indexOf(state.color.paletteHex()),
    onSelect: (Int) -> Unit = {},
) {
    if (values.isEmpty()) {
        Text(stringResource(Res.string.palettes_empty), color = RevoTheme.colors.subText, fontSize = 12.sp)
        return
    }
    val colors = remember(values) { values.map(::paletteColor) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val count = ((maxWidth.value - 5f) / 19f).toInt().coerceIn(1, columns.coerceIn(1, 16))
        RevoColorGrid(
            colors, selected, { state.selectColor(colors[it]); onSelect(it) }, columns = count,
            description = { values[it] }, enabled = !state.busy,
        )
    }
}

private enum class PalettePage { Main, Create, Rename, Delete, Clear }

@Composable
fun StudioPaletteDialog(
    state: StudioState,
    onImport: () -> Unit,
    onExport: (name: String, colors: List<String>) -> Unit,
    onExtract: () -> Unit,
) {
    val palettes = state.palettes
    val name = palettes.current?.name ?: stringResource(Res.string.palettes_default)
    var page by remember(palettes.selectedId) { mutableStateOf(PalettePage.Main) }
    fun close() { palettes.managing = false }
    fun back() { page = PalettePage.Main }
    when (page) {
        PalettePage.Main -> RevoDialogSurface(::close, maxWidth = 478.dp) {
            PaletteManager(
                state, name, { page = it }, ::close,
                { close(); onImport() }, { close(); onExport(name, palettes.colors) }, { close(); onExtract() },
            )
        }
        PalettePage.Create, PalettePage.Rename -> {
            val create = page == PalettePage.Create
            val title = stringResource(if (create) Res.string.palettes_new else Res.string.palettes_rename)
            NameDialog(state, title, if (create) "" else name, ::back, { StudioPalettes.validName(it) }) {
                val accepted = if (create) palettes.create(it, listOf(state.color.paletteHex()))
                else palettes.rename(it)
                if (accepted) back()
            }
        }
        PalettePage.Delete, PalettePage.Clear -> {
            val delete = page == PalettePage.Delete
            val title = stringResource(if (delete) Res.string.palettes_delete else Res.string.palettes_clear)
            val message = if (delete) stringResource(Res.string.palettes_delete_question, name)
            else stringResource(Res.string.palettes_clear_question)
            RevoConfirmDialog(
                title, message, title, stringResource(Res.string.cancel),
                onConfirm = {
                    if (delete) palettes.delete() else palettes.clearRecent()
                    back()
                },
                onDismissRequest = ::back, isDestructive = true,
            )
        }
    }
}

@Composable
private fun ColumnScope.PaletteManager(
    state: StudioState,
    name: String,
    navigate: (PalettePage) -> Unit,
    close: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onExtract: () -> Unit,
) {
    val palettes = state.palettes
    val editable = palettes.current != null
    val full = palettes.users.size >= StudioPalettes.MAX_PALETTES
    val colors = RevoTheme.colors
    val suffix = " " + stringResource(Res.string.palettes_copy_suffix)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(Res.string.palettes_title), Modifier.weight(1f), color = colors.text,
            fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        ActionIcon(Icons.Rounded.Close, stringResource(Res.string.layout_close), onClick = close)
    }
    val spacing = Arrangement.spacedBy(6.dp)
    Column(
        Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PaletteChooser(state)
        FlowRow(horizontalArrangement = spacing, verticalArrangement = spacing) {
            RevoTextButton({ navigate(PalettePage.Create) }, enabled = !full) {
                Text(stringResource(Res.string.palettes_new), fontSize = 12.sp)
            }
            RevoTextButton({
                val base = name.take(StudioPalettes.MAX_NAME_LENGTH - suffix.length)
                    .dropLastWhile { it.isHighSurrogate() }
                palettes.duplicate(base.trimEnd() + suffix)
            }, enabled = !full) { Text(stringResource(Res.string.palettes_copy), fontSize = 12.sp) }
            if (editable) {
                ActionIcon(Icons.Rounded.Edit, stringResource(Res.string.palettes_rename)) {
                    navigate(PalettePage.Rename)
                }
                ActionIcon(Icons.Rounded.DeleteOutline, stringResource(Res.string.palettes_delete)) {
                    navigate(PalettePage.Delete)
                }
            }
        }
        if (full) Text(stringResource(Res.string.palettes_full), color = colors.warning, fontSize = 12.sp)
        PaletteEntries(state)
        if (palettes.recent.isNotEmpty()) {
            RevoDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.palettes_recent), Modifier.weight(1f),
                    color = colors.subText, fontSize = 13.sp,
                )
                ActionIcon(Icons.Rounded.ClearAll, stringResource(Res.string.palettes_clear)) {
                    navigate(PalettePage.Clear)
                }
            }
            Swatches(state, palettes.recent, 8)
        }
        RevoDivider()
        FlowRow(horizontalArrangement = spacing, verticalArrangement = spacing) {
            RevoTextButton(onImport, enabled = !full) {
                Text(stringResource(Res.string.palettes_import), fontSize = 12.sp)
            }
            RevoTextButton(onExport, enabled = palettes.colors.isNotEmpty()) {
                Text(stringResource(Res.string.palettes_export), fontSize = 12.sp)
            }
            RevoTextButton(onExtract, enabled = !full) {
                Text(stringResource(Res.string.palettes_extract), fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun PaletteEntries(state: StudioState) {
    val palettes = state.palettes
    val values = palettes.colors
    val current = state.color.paletteHex()
    var index by remember(palettes.selectedId) { mutableIntStateOf(-1) }
    val selected = if (values.getOrNull(index) == current) index else values.indexOf(current)
    key(palettes.selectedId) {
        Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
            Swatches(state, values, 10, selected) { index = it }
        }
    }
    if (palettes.current == null) {
        Text(stringResource(Res.string.palettes_read_only), color = RevoTheme.colors.subText, fontSize = 12.sp)
        return
    }
    val full = values.size >= StudioPalettes.MAX_COLORS
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(current, Modifier.weight(1f), color = RevoTheme.colors.text, fontSize = 13.sp)
        ActionIcon(Icons.Rounded.Add, stringResource(Res.string.palettes_add), enabled = !full) {
            if (palettes.add(state.color)) index = palettes.colors.lastIndex
        }
        ActionIcon(Icons.Rounded.Remove, stringResource(Res.string.palettes_remove), selected >= 0) {
            if (palettes.remove(selected)) index = -1
        }
    }
    if (full) Text(stringResource(Res.string.palettes_colors_full), color = RevoTheme.colors.warning, fontSize = 12.sp)
}
