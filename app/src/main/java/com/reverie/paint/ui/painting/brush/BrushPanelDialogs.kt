/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.*
import com.reverie.paint.ui.painting.PaintingMenuIcon
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoConfirmDialog
import com.reverie.paint.ui.components.PaintInputDialog
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTextInput
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun CategoryDropdownMenu(
    expanded: Boolean,
    categoryName: String,
    isBuiltIn: Boolean,
    isSpecialPinned: Boolean = false,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onDismiss: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onExportGroup: () -> Unit,
    onBatchManage: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val displayCatName = brushCategoryDisplayName(categoryName)
    RevoDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        minWidth = 188.dp,
        header = {
            Text(
                text = stringResource(R.string.brush_group_header, displayCatName),
                color = RevoTheme.colors.subText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
        },
    ) {
        if (canMoveUp) {
            RevoDropdownMenuItem(
                text = stringResource(R.string.brush_group_move_up),
                leadingIcon = { PaintingMenuIcon(R.drawable.ic_arrow_up) },
                onClick = {
                    onDismiss()
                    onMoveUp()
                },
            )
        }
        if (canMoveDown) {
            RevoDropdownMenuItem(
                text = stringResource(R.string.brush_group_move_down),
                leadingIcon = { PaintingMenuIcon(R.drawable.ic_arrow_down) },
                onClick = {
                    onDismiss()
                    onMoveDown()
                },
            )
        }
        RevoDropdownMenuItem(
            text = stringResource(R.string.brush_export_group_action),
            leadingIcon = { PaintingMenuIcon(R.drawable.ic_export) },
            onClick = {
                onDismiss()
                onExportGroup()
            },
        )
        RevoDropdownMenuItem(
            text = stringResource(R.string.brush_batch_manage),
            leadingIcon = { PaintingMenuIcon(R.drawable.ic_circle_check) },
            onClick = {
                onDismiss()
                onBatchManage()
            },
        )
        if (!isBuiltIn) {
            RevoDropdownMenuItem(
                text = stringResource(R.string.brush_group_rename),
                leadingIcon = { PaintingMenuIcon(R.drawable.ic_rename) },
                onClick = {
                    onDismiss()
                    onRename()
                },
            )
            RevoDropdownMenuItem(
                text = stringResource(R.string.brush_group_delete),
                leadingIcon = { PaintingMenuIcon(R.drawable.ic_trash) },
                isDestructive = true,
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        } else if (!isSpecialPinned) {
            Text(
                text = stringResource(R.string.brush_group_builtin_tag),
                color = RevoTheme.colors.subText.copy(alpha = 0.65f),
                fontSize = 11.5.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun BrushNameDialog(
    title: String,
    hint: String,
    name: String,
    onNameChange: (String) -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    enabled: Boolean = name.isNotBlank(),
    note: String? = null,
    error: String? = null,
) {
    val colors = RevoTheme.colors
    PaintInputDialog(onDismissRequest = onDismiss, maxWidth = 360.dp, containerColor = colors.panel) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(hint, color = colors.subText, fontSize = 12.5.sp)
            Spacer(Modifier.height(10.dp))
            RevoTextInput(value = name, onValueChange = onNameChange, placeholder = "")
            if (error != null || note != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = error ?: note.orEmpty(),
                    color = if (error != null) colors.error else colors.subText,
                    fontSize = 11.5.sp,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                    Text(stringResource(R.string.common_cancel))
                }
                RevoTextButton(onClick = onConfirm, primary = true, enabled = enabled) {
                    Text(confirmLabel)
                }
            }
        }
    }
}

@Composable
internal fun RenameBrushGroupDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    val trimmed = name.trim()
    BrushNameDialog(
        title = stringResource(R.string.brush_group_rename_title),
        hint = stringResource(R.string.brush_group_rename_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_confirm),
        onConfirm = { onRename(trimmed) },
        onDismiss = onDismiss,
        enabled = trimmed.isNotBlank() && trimmed != initialName,
    )
}

internal sealed class BrushPresetAction(val preset: BrushPresetInfo) {
    class Reset(preset: BrushPresetInfo) : BrushPresetAction(preset)
    class Delete(preset: BrushPresetInfo) : BrushPresetAction(preset)
}

@Composable
internal fun BrushPresetActionDialog(vm: PaintViewModel, action: BrushPresetAction, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var running by remember(action) { mutableStateOf(false) }
    val deleting = action is BrushPresetAction.Delete
    val name = action.preset.name
    val success = if (deleting) {
        stringResource(R.string.brush_studio_toast_deleted)
    } else {
        stringResource(R.string.brush_reset_toast, name)
    }
    val failure = stringResource(if (deleting) R.string.brush_delete_failed else R.string.brush_reset_failed, name)

    RevoConfirmDialog(
        icon = {
            Icon(painterResource(R.drawable.ic_alert_triangle), null, Modifier.size(20.dp))
        },
        title = stringResource(if (deleting) R.string.brush_studio_delete_dialog_title else R.string.brush_reset_action),
        message = stringResource(
            if (deleting) R.string.brush_studio_delete_dialog_msg else R.string.brush_reset_dialog_msg,
            name,
        ),
        cancelText = stringResource(R.string.common_cancel),
        confirmText = stringResource(if (deleting) R.string.common_delete else R.string.common_reset),
        isDestructive = true,
        onDismissRequest = { if (!running) onDismiss() },
        onConfirm = {
            if (running) return@RevoConfirmDialog
            running = true
            val complete: (Boolean) -> Unit = { ok ->
                onDismiss()
                Toast.makeText(context, if (ok) success else failure, Toast.LENGTH_SHORT).show()
            }
            val target = vm.brushPresets.firstOrNull { it.id == action.preset.id }
            when {
                target == null -> complete(false)
                deleting -> if (!vm.deleteBrushPreset(target.index, complete)) complete(false)
                else -> vm.resetBrushPresetToDefault(target.id, complete)
            }
        },
    )
}

/** Long-press menu: move up/down, duplicate, rename, delete or move to a group. */
@Composable
internal fun ReorderBrushMenu(
    presetName: String,
    isBuiltIn: Boolean,
    isFavorite: Boolean,
    isModified: Boolean = false,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShare: () -> Unit,
    onReset: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onMoveGroup: () -> Unit,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = RevoTheme.colors
    val favRemoveText = stringResource(R.string.brush_fav_remove)
    val favAddText = stringResource(R.string.brush_fav_add)
    val duplicateText = stringResource(R.string.brush_studio_duplicate_brush)
    val shareText = stringResource(R.string.brush_share_action)
    val resetText = stringResource(R.string.brush_reset_action)
    val renameText = stringResource(R.string.common_rename)
    val moveUpText = stringResource(R.string.brush_move_up)
    val moveDownText = stringResource(R.string.brush_move_down)
    val moveToGroupText = stringResource(R.string.brush_move_to_group)
    val deleteBrushText = stringResource(R.string.brush_delete_brush_item)

    val context = LocalContext.current
    val translatedName = BrushPresetTranslations.getTranslatedDisplayName(context, presetName)

    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 340.dp,
    ) {
        Text(
            presetName,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        if (translatedName != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                translatedName,
                color = colors.subText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth()) {
            val menuItems = mutableListOf(
                (if (isFavorite) favRemoveText else favAddText) to onToggleFavorite,
                duplicateText to onDuplicate,
                shareText to onShare,
            )
            if (isModified) {
                menuItems.add(resetText to onReset)
            }
            if (!isBuiltIn) {
                menuItems.add(renameText to onRename)
            }
            menuItems.add(moveUpText to onUp)
            menuItems.add(moveDownText to onDown)
            menuItems.add(moveToGroupText to onMoveGroup)
            if (!isBuiltIn) {
                menuItems.add(deleteBrushText to onDelete)
            }
            menuItems.forEach { (label, act) ->
                val isDelete = label == deleteBrushText
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(10.dp))
                        .clickable {
                            onDismiss()
                            act()
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        label,
                        color = if (isDelete) colors.error else colors.text,
                        fontSize = 13.5.sp,
                        fontWeight = if (isDelete) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
}

@Composable
internal fun NewBrushPresetDialog(
    groups: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
) {
    val selectedGroup = groups.firstOrNull() ?: BrushGroupIds.CUSTOM
    var name by remember { mutableStateOf("") }
    BrushNameDialog(
        title = stringResource(R.string.brush_new_dialog_title),
        hint = stringResource(R.string.brush_new_dialog_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_create),
        onConfirm = { onCreate(name.trim(), selectedGroup) },
        onDismiss = onDismiss,
        note = stringResource(R.string.brush_new_base_template),
    )
}

@Composable
internal fun StudioNewBrushDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    val defaultGroup = stringResource(R.string.brush_preset_custom_tag)
    var name by remember { mutableStateOf("") }
    BrushNameDialog(
        title = stringResource(R.string.brush_studio_new_dialog_title),
        hint = stringResource(R.string.brush_studio_new_dialog_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_create),
        onConfirm = { onCreate(name.trim(), defaultGroup) },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun RenameBrushPresetDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    BrushNameDialog(
        title = stringResource(R.string.brush_studio_rename_dialog_title),
        hint = stringResource(R.string.brush_studio_rename_dialog_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_save),
        onConfirm = { onRename(name.trim()) },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun NewBrushGroupDialog(
    existing: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val trimmed = name.trim()
    val canonical = canonicalBrushGroupId(trimmed)
    val alreadyExists = canonical.isNotEmpty() && (canonical in existing || canonical in BrushGroupIds.BUILT_IN)
    BrushNameDialog(
        title = stringResource(R.string.brush_new_group_title),
        hint = stringResource(R.string.brush_new_group_hint),
        name = name,
        onNameChange = { name = it },
        confirmLabel = stringResource(R.string.common_create),
        onConfirm = { onCreate(trimmed) },
        onDismiss = onDismiss,
        enabled = trimmed.isNotBlank() && !alreadyExists,
        error = if (alreadyExists) stringResource(R.string.brush_group_already_exists) else null,
    )
}

/** Dialog to move a preset into a group. */
@Composable
internal fun MoveBrushGroupDialog(
    presetName: String,
    groups: List<String>,
    onDismiss: () -> Unit,
    onMove: (String) -> Unit,
    title: String? = null,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 360.dp,
    ) {
        Text(
            title ?: stringResource(R.string.brush_move_to_group_title),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(presetName, color = colors.subText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.heightIn(max = 280.dp)) {
            items(groups) { g ->
                val groupDisplayName = brushCategoryDisplayName(g)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Theme.cornerShape(10.dp))
                        .clickable { onMove(g) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(groupDisplayName, color = colors.text, fontSize = 14.sp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
}

/** Second-level page: brush property sliders for the active preset. */
