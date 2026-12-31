// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

/** Batch choices are local to the dialog. Several tips can have the same display name. */
internal class StampBundleSelection(ids: List<String>, currentId: String?) {
    private val all = ids.toSet()
    val current = currentId?.takeIf { it in all }
    var selected by mutableStateOf(setOfNotNull(current))
        private set
    val allSelected get() = selected.isNotEmpty() && selected.size == all.size

    fun selectCurrent() {
        if (current != null) selected = setOf(current)
    }

    fun selectAll(select: Boolean) {
        selected = if (select) all else emptySet()
    }

    fun toggle(id: String) {
        if (id in selected) selected -= id
        else if (id in all) selected += id
    }
}

@Composable
internal fun StampBundleMenu(
    state: StudioState, importBundle: (() -> Unit)?, chooseExport: (() -> Unit)?, chooseRemoval: (() -> Unit)?,
) {
    if (importBundle == null && chooseExport == null && chooseRemoval == null) return
    val count = state.stamps.items.size
    val canImport = importBundle != null && !state.busy && count < StudioStamps.MAX_STAMPS
    val canExport = chooseExport != null && !state.busy && count > 0
    val canRemove = chooseRemoval != null && !state.busy && count > 0
    val enabled = canImport || canExport || canRemove
    var open by remember(canImport, canExport, canRemove) { mutableStateOf(false) }
    Box {
        ActionIcon(
            Icons.Rounded.FolderZip, stringResource(Res.string.stamp_bundle_menu),
            enabled = enabled, placement = RevoTooltipPlacement.Below,
        ) { open = enabled }
        RevoDropdownMenu(open, { open = false }, minWidth = 200.dp) {
            val focus = remember { FocusRequester() }
            if (open) LaunchedEffect(canImport) { focus.requestFocus() }
            if (importBundle != null) {
                RevoDropdownMenuItem(
                    stringResource(Res.string.stamp_bundle_import), { open = false; importBundle() },
                    modifier = if (canImport) Modifier.focusRequester(focus) else Modifier, enabled = canImport,
                )
            }
            if (chooseExport != null) {
                RevoDropdownMenuItem(
                    stringResource(Res.string.stamp_bundle_export), { open = false; chooseExport() },
                    modifier = if (!canImport && canExport) Modifier.focusRequester(focus) else Modifier,
                    enabled = canExport,
                )
            }
            if (chooseRemoval != null) {
                RevoDropdownMenuItem(
                    stringResource(Res.string.stamp_remove_menu), { open = false; chooseRemoval() },
                    modifier = if (!canImport && !canExport && canRemove) Modifier.focusRequester(focus) else Modifier,
                    enabled = canRemove,
                )
            }
        }
    }
    Spacer(Modifier.width(6.dp))
}

@Composable
internal fun StudioStampBatch(
    state: StudioState, dismiss: () -> Unit, removing: Boolean, complete: (List<StudioStamp>) -> Unit,
) {
    val library = state.stamps
    val entries = library.items
    val selection = remember(entries, library.selectedId, removing) {
        StampBundleSelection(entries.map { it.id }, library.selectedId).apply {
            if (removing) selectAll(false)
        }
    }
    var confirming by remember(selection) { mutableStateOf(false) }
    if (confirming) {
        val count = selection.selected.size
        RevoConfirmDialog(
            stringResource(Res.string.stamps_delete), stringResource(Res.string.stamp_remove_question, count),
            stringResource(Res.string.common_delete), stringResource(Res.string.common_cancel),
            onConfirm = {
                if (!state.busy && entries === library.items && count > 0) {
                    complete(entries.filter { it.id in selection.selected })
                }
            },
            onDismissRequest = { confirming = false }, isDestructive = true,
        )
        return
    }
    val focus = remember { FocusRequester() }
    fun submit() {
        if (state.busy || selection.selected.isEmpty() || entries !== library.items) return
        // Preserve the library order and pass the per-tip settings through unchanged.
        if (removing) confirming = true else complete(entries.filter { it.id in selection.selected })
    }
    val shortcuts = Modifier.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when {
            event.key == Key.Escape -> dismiss()
            !event.isCtrlPressed && !event.isMetaPressed -> return@onPreviewKeyEvent false
            event.key == Key.A && !state.busy -> selection.selectAll(true)
            event.key == Key.Enter || event.key == Key.NumPadEnter -> submit()
            else -> return@onPreviewKeyEvent false
        }
        true
    }
    RevoDialogSurface(dismiss, shortcuts.heightIn(max = 560.dp), maxWidth = 492.dp) {
        LaunchedEffect(state.busy) { if (!state.busy) focus.requestFocus() }
        val title = if (removing) Res.string.stamp_remove_selection else Res.string.stamp_bundle_selection
        Text(
            stringResource(title, selection.selected.size, entries.size),
            color = RevoTheme.colors.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(
                { selection.selectAll(!selection.allSelected) },
                Modifier.weight(1f, fill = false).focusRequester(focus), enabled = !state.busy,
            ) {
                val label = if (selection.allSelected) Res.string.brush_batch_deselect_all
                else Res.string.brush_batch_select_all
                Text(stringResource(label), fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            if (selection.current != null) {
                RevoTextButton(selection::selectCurrent, Modifier.weight(1f, fill = false), enabled = !state.busy) {
                    Text(
                        stringResource(Res.string.stamp_bundle_current),
                        fontSize = 13.sp, textAlign = TextAlign.Center,
                    )
                }
            }
        }
        RevoDivider()
        val list = rememberLazyListState()
        Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            LazyColumn(Modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(end = 16.dp)) {
                item {
                    Text(
                        stringResource(if (removing) Res.string.stamp_remove_hint else Res.string.stamp_bundle_hint),
                        Modifier.padding(vertical = 8.dp),
                        color = RevoTheme.colors.subText, fontSize = 12.sp,
                    )
                }
                items(entries, key = { it.id }) { stamp ->
                    StampBundleRow(stamp, stamp.id in selection.selected, !state.busy) { selection.toggle(stamp.id) }
                }
            }
            RevoTopRightScrollIndicator(listState = list, endPadding = 0.dp)
        }
        RevoDivider()
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RevoTextButton(dismiss) { Text(stringResource(Res.string.common_cancel)) }
            RevoTextButton(::submit, primary = true, enabled = selection.selected.isNotEmpty() && !state.busy) {
                Text(stringResource(if (removing) Res.string.common_delete else Res.string.common_export))
            }
        }
    }
}

@Composable
private fun StampBundleRow(stamp: StudioStamp, checked: Boolean, enabled: Boolean, toggle: () -> Unit) {
    val shape = RevoSmoothCornerShape(RevoTheme.corners.card)
    RevoTooltip(stamp.name) {
        Row(
            Modifier.fillMaxWidth().clip(shape).revoHover(enabled, shape)
                .toggleable(checked, enabled = enabled, role = Role.Checkbox) { toggle() }
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RevoCheckbox(checked, null, enabled = enabled)
            StampPreview(stamp, Modifier.size(34.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stamp.name, color = RevoTheme.colors.text, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                val kind = if (stamp.preset == null) Res.string.stamp_bundle_plain else Res.string.stamp_bundle_preset
                val size = stringResource(Res.string.create_pixels, stamp.width, stamp.height)
                Text(
                    stringResource(kind) + " · " + size, color = RevoTheme.colors.subText, fontSize = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
