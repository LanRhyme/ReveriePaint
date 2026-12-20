/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.*
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme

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
    ReDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        minWidth = 188.dp,
        header = {
            Text(
                text = stringResource(R.string.brush_group_header, displayCatName),
                color = Morandi.subText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
        },
    ) {
        if (canMoveUp) {
            ReDropdownMenuItem(
                text = stringResource(R.string.brush_group_move_up),
                icon = R.drawable.ic_arrow_up,
                onClick = {
                    onDismiss()
                    onMoveUp()
                },
            )
        }
        if (canMoveDown) {
            ReDropdownMenuItem(
                text = stringResource(R.string.brush_group_move_down),
                icon = R.drawable.ic_arrow_down,
                onClick = {
                    onDismiss()
                    onMoveDown()
                },
            )
        }
        ReDropdownMenuItem(
            text = stringResource(R.string.brush_export_group_action),
            icon = R.drawable.ic_export,
            onClick = {
                onDismiss()
                onExportGroup()
            },
        )
        ReDropdownMenuItem(
            text = stringResource(R.string.brush_batch_manage),
            icon = R.drawable.ic_circle_check,
            onClick = {
                onDismiss()
                onBatchManage()
            },
        )
        if (!isBuiltIn) {
            ReDropdownMenuItem(
                text = stringResource(R.string.brush_group_rename),
                icon = R.drawable.ic_rename,
                onClick = {
                    onDismiss()
                    onRename()
                },
            )
            ReDropdownMenuItem(
                text = stringResource(R.string.brush_group_delete),
                icon = R.drawable.ic_trash,
                isDestructive = true,
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        } else if (!isSpecialPinned) {
            Text(
                text = stringResource(R.string.brush_group_builtin_tag),
                color = Morandi.subText.copy(alpha = 0.65f),
                fontSize = 11.5.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun BrushDialogInputField(
    value: String,
    onValueChange: (String) -> Unit,
) {
    val fieldShape = Theme.cornerShape(10.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        cursorBrush = SolidColor(Morandi.accent),
        textStyle = TextStyle(color = Morandi.text, fontSize = 14.sp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(fieldShape)
            .background(Morandi.panel)
            .border(0.75.dp, Morandi.hairline, fieldShape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
    )
}

/** Dialog to rename a custom brush category. */
@Composable
internal fun RenameBrushGroupDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    val trimmed = name.trim()
    ReDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 360.dp),
    ) {
        Text(
            stringResource(R.string.brush_group_rename_title),
            color = Morandi.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.brush_group_rename_hint), color = Morandi.subText, fontSize = 12.5.sp)
        Spacer(Modifier.height(10.dp))
        BrushDialogInputField(value = name, onValueChange = { name = it })
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                stringResource(R.string.common_confirm),
                onClick = { onRename(trimmed) },
                primary = true,
                enabled = trimmed.isNotBlank() && trimmed != initialName,
            )
        }
    }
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

    ReConfirmDialog(
        title = stringResource(if (deleting) R.string.brush_studio_delete_dialog_title else R.string.brush_reset_action),
        message = stringResource(
            if (deleting) R.string.brush_studio_delete_dialog_msg else R.string.brush_reset_dialog_msg,
            name,
        ),
        confirmText = stringResource(if (deleting) R.string.common_delete else R.string.common_reset),
        isDestructive = true,
        onDismiss = { if (!running) onDismiss() },
        onConfirm = {
            if (running) return@ReConfirmDialog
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

    ReDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 340.dp),
    ) {
        Text(
            presetName,
            color = Morandi.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        if (translatedName != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                translatedName,
                color = Morandi.subText,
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
                        color = if (isDelete) Morandi.error else Morandi.text,
                        fontSize = 13.5.sp,
                        fontWeight = if (isDelete) FontWeight.SemiBold else FontWeight.Medium,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
        }
    }
}

/** Dialog to create a new custom brush preset. */
@Composable
internal fun NewBrushPresetDialog(
    groups: List<String>,
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val selectedGroup = remember(groups) {
        groups.firstOrNull() ?: BrushGroupIds.CUSTOM
    }
    ReDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 360.dp),
    ) {
        Text(
            stringResource(R.string.brush_new_dialog_title),
            color = Morandi.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.brush_new_dialog_hint), color = Morandi.subText, fontSize = 12.5.sp)
        Spacer(Modifier.height(10.dp))
        BrushDialogInputField(value = name, onValueChange = { name = it })
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.brush_new_base_template),
            color = Morandi.subText.copy(alpha = 0.75f),
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                stringResource(R.string.common_create),
                onClick = { onCreate(name.trim(), selectedGroup) },
                primary = true,
                enabled = name.isNotBlank(),
            )
        }
    }
}

/** Dialog to rename a brush preset. */
@Composable
internal fun RenameBrushPresetDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    ReDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 360.dp),
    ) {
        Text(
            stringResource(R.string.brush_studio_rename_dialog_title),
            color = Morandi.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.brush_studio_rename_dialog_hint), color = Morandi.subText, fontSize = 12.5.sp)
        Spacer(Modifier.height(10.dp))
        BrushDialogInputField(value = name, onValueChange = { name = it })
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                stringResource(R.string.common_save),
                onClick = { onRename(name.trim()) },
                primary = true,
                enabled = name.isNotBlank(),
            )
        }
    }
}

/** Dialog to create a new user brush group. */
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
    ReDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 360.dp),
    ) {
        Text(
            stringResource(R.string.brush_new_group_title),
            color = Morandi.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.brush_new_group_hint), color = Morandi.subText, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        BrushDialogInputField(value = name, onValueChange = { name = it })
        if (alreadyExists) {
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.brush_group_already_exists), color = Morandi.error, fontSize = 11.5.sp)
        }
        Spacer(Modifier.height(20.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
            Spacer(Modifier.width(8.dp))
            ReTextButton(
                stringResource(R.string.common_create),
                onClick = { onCreate(trimmed) },
                primary = true,
                enabled = name.isNotBlank() && !alreadyExists,
            )
        }
    }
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
    ReDialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 360.dp),
    ) {
        Text(
            title ?: stringResource(R.string.brush_move_to_group_title),
            color = Morandi.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(presetName, color = Morandi.subText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    Text(groupDisplayName, color = Morandi.text, fontSize = 14.sp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText)
        }
    }
}

/** Second-level page: brush property sliders for the active preset. */
