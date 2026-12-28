// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun StudioBrushLibrary.GroupMenu(
    id: String, groups: List<String>, title: String, active: String? = null, edit: (() -> Unit)? = null,
) {
    val catalog = library.catalog
    val index = groups.indexOf(id)
    val pinned = id in BrushGroupIds.PINNED
    fun dismiss() { menu = null }
    PaintingBrushCategoryMenu(
        expanded = true,
        categoryName = title,
        isBuiltIn = id !in catalog.folders,
        isSpecialPinned = pinned,
        canMoveUp = !pinned && index > BrushGroupIds.PINNED.size,
        canMoveDown = !pinned && index in 0 until groups.lastIndex,
        onDismiss = ::dismiss,
        onMoveUp = { library.catalog = catalog.reorderGroup(groups, id, index - 1) },
        onMoveDown = { library.catalog = catalog.reorderGroup(groups, id, index + 1) },
        onBatchManage = { manage(id) },
        onExportGroup = library.exportBrushes?.let { { exportGroup(id, title) } },
        onRename = { prompt = BrushPrompt.Folder(id) },
        onDelete = { prompt = BrushPrompt.RemoveFolder(id) },
    ) {
        if (active != null) {
            RevoDropdownMenuItem(
                text = stringResource(Res.string.brush_studio_more_ops),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_brush), null, Modifier.size(18.dp)) },
                onClick = { dismiss(); prompt = BrushPrompt.Actions(active) },
            )
            val star = active in library.favorites
            RevoDropdownMenuItem(
                text = stringResource(if (star) Res.string.brush_fav_remove else Res.string.brush_fav_add),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_star), null, Modifier.size(18.dp)) },
                onClick = { dismiss(); favorites(setOf(active)) },
            )
        }
        if (edit != null) {
            RevoDropdownMenuItem(
                text = stringResource(Res.string.preset_edit),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_sliders), null, Modifier.size(18.dp)) },
                onClick = { dismiss(); edit() },
            )
        }
    }
}

@Composable
internal fun StudioBrushLibrary.Dialogs(
    state: StudioState, all: List<String>, visible: List<String>, labels: Map<String, String>,
) {
    val action = prompt ?: return
    val catalog = library.catalog
    fun dismiss() { prompt = null }
    when (action) {
        is BrushPrompt.Actions -> {
            val id = action.id
            val index = visible.indexOf(id)
            val reorder = state.activeCategory != BrushGroupIds.RECENT && index >= 0
            PaintingBrushPresetMenu(
                presetName = catalog.displayName(id),
                translatedName = library.translations[id],
                isBuiltIn = id !in catalog.copies,
                isFavorite = id in library.favorites,
                isModified = state.presetModified(id),
                onDismiss = ::dismiss,
                onToggleFavorite = { favorites(setOf(id)) },
                onReset = { prompt = BrushPrompt.Reset(id) },
                onShare = library.exportBrushes?.let { { export(listOf(id), catalog.displayName(id)) } },
                onUp = if (reorder && index > 0) {
                    { library.catalog = catalog.reorder(all, visible, id, index - 1) }
                } else null,
                onDown = if (reorder && index < visible.lastIndex) {
                    { library.catalog = catalog.reorder(all, visible, id, index + 1) }
                } else null,
                onMoveGroup = { prompt = BrushPrompt.Move(setOf(id)) },
                onDuplicate = if (catalog.copies.size < BrushCatalog.MAX_COPIES) {
                    { prompt = BrushPrompt.Name(id, duplicate = true) }
                } else null,
                onRename = { prompt = BrushPrompt.Name(id) },
                onDelete = { prompt = BrushPrompt.Delete(setOf(id)) },
            )
        }
        is BrushPrompt.Export -> {
            val brushes = action.transfer.brushes
            if (brushes.isEmpty()) {
                RevoConfirmDialog(
                    title = stringResource(Res.string.brush_export_group_action),
                    message = stringResource(Res.string.brush_group_empty_export),
                    cancelText = stringResource(Res.string.common_cancel),
                    confirmText = stringResource(Res.string.common_confirm),
                    onDismissRequest = ::dismiss, onConfirm = ::dismiss,
                )
                return
            }
            var details by remember(action) { mutableStateOf(BrushBundleDetails(action.title)) }
            val title = stringResource(Res.string.common_export)
            PaintingBrushExportDialog(
                details, brushes.size, action.single, state.busy, onChange = { details = it }, dismiss = ::dismiss,
                save = {
                    dismiss()
                    library.exportBrushes?.invoke(title, details, action.transfer)
                },
            )
        }
        is BrushPrompt.Move -> {
            val single = action.ids.singleOrNull()
            PaintingBrushMoveDialog(
                presetName = single?.let(catalog::displayName)
                    ?: stringResource(Res.string.brush_batch_selected_count, action.ids.size),
                groups = labels.keys.filterNot { it in BrushGroupIds.PINNED },
                onDismiss = ::dismiss,
                onMove = { move(action.ids, it); dismiss() },
                title = if (batch) stringResource(Res.string.brush_batch_move_dialog_title) else null,
                label = { labels.getValue(it) },
            )
        }
        is BrushPrompt.RemoveFolder -> {
            val id = action.id
            val members = all.filter { catalog.group(it) == id }
            val copies = members.count { it in catalog.copies }
            var remove by remember(id) { mutableStateOf(true) }
            PaintingBrushDeleteGroup(
                labels.getValue(id), copies, members.size - copies, remove, { remove = it }, ::dismiss,
            ) {
                deleteFolder(id, remove)
                dismiss()
            }
        }
        is BrushPrompt.Delete, is BrushPrompt.Reset -> Confirm(action, ::dismiss)
        is BrushPrompt.Folder, is BrushPrompt.Name -> NameDialog(action, labels, ::dismiss)
    }
}

@Composable
private fun StudioBrushLibrary.Confirm(action: BrushPrompt, dismiss: () -> Unit) {
    val reset = (action as? BrushPrompt.Reset)?.id
    val ids = (action as? BrushPrompt.Delete)?.ids.orEmpty()
    val count = ids.count { it in library.catalog.copies }
    val label = library.catalog.displayName(reset ?: ids.first())
    val title = when {
        reset != null -> Res.string.brush_reset_action
        batch -> Res.string.brush_batch_delete_dialog_title
        else -> Res.string.brush_studio_delete_dialog_title
    }
    val message = when {
        reset != null -> stringResource(Res.string.brush_reset_dialog_msg, label)
        !batch -> stringResource(Res.string.brush_studio_delete_dialog_msg, label)
        else -> {
            val base = stringResource(Res.string.brush_batch_delete_dialog_msg, count)
            if (count == ids.size) base else
                base + "\n" + stringResource(Res.string.brush_batch_delete_builtin_skipped, ids.size - count)
        }
    }
    RevoConfirmDialog(
        icon = { Icon(painterResource(Res.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) },
        title = stringResource(title), message = message,
        cancelText = stringResource(Res.string.common_cancel),
        confirmText = stringResource(if (reset != null) Res.string.common_reset else Res.string.common_delete),
        isDestructive = true, onDismissRequest = dismiss,
        onConfirm = {
            if (reset != null) this.reset(reset) else delete(ids)
            dismiss()
        },
    )
}

@Composable
private fun StudioBrushLibrary.NameDialog(action: BrushPrompt, labels: Map<String, String>, dismiss: () -> Unit) {
    val catalog = library.catalog
    val folder = action is BrushPrompt.Folder
    val brush = action as? BrushPrompt.Name
    val id = (action as? BrushPrompt.Folder)?.id ?: brush?.id
    val duplicate = brush?.duplicate == true
    val initial = when {
        id == null -> ""
        folder -> catalog.folders[id].orEmpty()
        duplicate -> catalog.displayName(id).take(65) + " " + stringResource(Res.string.brush_studio_duplicate_short)
        else -> catalog.displayName(id)
    }
    var value by remember(action) { mutableStateOf(initial) }
    val name = value.trim()
    val exists = if (folder) {
        name in BrushGroupIds.BUILT_IN || labels.any { (key, title) -> key != id && title.equals(name, true) }
    } else !validBrushName(name, id?.takeUnless { duplicate })
    val renaming = id != null && !duplicate
    val creator = stringResource(
        if (duplicate) Res.string.brush_author_krita_copy else Res.string.brush_author_original,
    )
    val title = when {
        folder && renaming -> Res.string.brush_group_rename_title
        folder -> Res.string.brush_new_group_title
        duplicate -> Res.string.brush_studio_duplicate_brush
        renaming -> Res.string.brush_studio_rename_dialog_title
        else -> Res.string.brush_new_dialog_title
    }
    val hint = when {
        folder && renaming -> Res.string.brush_group_rename_hint
        folder -> Res.string.brush_new_group_hint
        renaming -> Res.string.brush_studio_rename_dialog_hint
        else -> Res.string.brush_new_dialog_hint
    }
    RevoDialogSurface(onDismissRequest = dismiss, maxWidth = 360.dp) {
        PaintingBrushNameFields(
            stringResource(title), stringResource(hint), value,
            onNameChange = { if (it.length <= BrushCatalog.MAX_NAME && it.none(Char::isISOControl)) value = it },
            confirmLabel = stringResource(if (renaming) Res.string.common_save else Res.string.common_create),
            onConfirm = {
                val success = when {
                    folder -> this@NameDialog.folder(name, id)
                    id != null && !duplicate -> rename(id, name)
                    else -> create(name, id, creator)
                }
                if (success) dismiss()
            },
            onDismiss = dismiss,
            enabled = BrushCatalog.validName(name) && !exists && (!renaming || name != initial),
            note = if (!folder && id == null) stringResource(Res.string.brush_new_base_template) else null,
            error = if (name.isNotEmpty() && exists) {
                stringResource(if (folder) Res.string.brush_group_already_exists else Res.string.brush_copy_exists)
            } else null,
        )
    }
}
