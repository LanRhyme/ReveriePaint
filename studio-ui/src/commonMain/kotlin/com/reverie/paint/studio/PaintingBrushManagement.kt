// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingBrushCategoryMenu(
    expanded: Boolean,
    categoryName: String,
    isBuiltIn: Boolean,
    isSpecialPinned: Boolean = false,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onDismiss: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onExportGroup: (() -> Unit)? = null,
    onBatchManage: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    actions: @Composable () -> Unit = {},
) {
    RevoDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        minWidth = 188.dp,
        header = {
            Text(
                text = stringResource(Res.string.brush_group_header, categoryName),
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
                text = stringResource(Res.string.brush_group_move_up),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_arrow_up), null, Modifier.size(18.dp)) },
                onClick = {
                    onDismiss()
                    onMoveUp()
                },
            )
        }
        if (canMoveDown) {
            RevoDropdownMenuItem(
                text = stringResource(Res.string.brush_group_move_down),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_arrow_down), null, Modifier.size(18.dp)) },
                onClick = {
                    onDismiss()
                    onMoveDown()
                },
            )
        }
        if (onExportGroup != null) RevoDropdownMenuItem(
            text = stringResource(Res.string.brush_export_group_action),
            leadingIcon = { Icon(painterResource(Res.drawable.ic_export), null, Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onExportGroup()
            },
        )
        RevoDropdownMenuItem(
            text = stringResource(Res.string.brush_batch_manage),
            leadingIcon = { Icon(painterResource(Res.drawable.ic_circle_check), null, Modifier.size(18.dp)) },
            onClick = {
                onDismiss()
                onBatchManage()
            },
        )
        actions()
        if (!isBuiltIn) {
            RevoDropdownMenuItem(
                text = stringResource(Res.string.brush_group_rename),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_rename), null, Modifier.size(18.dp)) },
                onClick = {
                    onDismiss()
                    onRename()
                },
            )
            RevoDropdownMenuItem(
                text = stringResource(Res.string.brush_group_delete),
                leadingIcon = { Icon(painterResource(Res.drawable.ic_trash), null, Modifier.size(18.dp)) },
                isDestructive = true,
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        } else if (!isSpecialPinned) {
            Text(
                text = stringResource(Res.string.brush_group_builtin_tag),
                color = RevoTheme.colors.subText.copy(alpha = 0.65f),
                fontSize = 11.5.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
fun PaintingBrushNameFields(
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
                Text(stringResource(Res.string.common_cancel))
            }
            RevoTextButton(onClick = onConfirm, primary = true, enabled = enabled) {
                Text(confirmLabel)
            }
        }
    }
}

/** Long-press menu: move up/down, duplicate, rename, delete or move to a group. */
@Composable
fun PaintingBrushPresetMenu(
    presetName: String,
    isBuiltIn: Boolean,
    isFavorite: Boolean,
    isModified: Boolean = false,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShare: (() -> Unit)? = null,
    onReset: () -> Unit,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    onMoveGroup: () -> Unit,
    onDuplicate: (() -> Unit)?,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    translatedName: String? = null,
) {
    val colors = RevoTheme.colors
    val favRemoveText = stringResource(Res.string.brush_fav_remove)
    val favAddText = stringResource(Res.string.brush_fav_add)
    val duplicateText = stringResource(Res.string.brush_studio_duplicate_brush)
    val shareText = stringResource(Res.string.brush_share_action)
    val resetText = stringResource(Res.string.brush_reset_action)
    val renameText = stringResource(Res.string.common_rename)
    val moveUpText = stringResource(Res.string.brush_move_up)
    val moveDownText = stringResource(Res.string.brush_move_down)
    val moveToGroupText = stringResource(Res.string.brush_move_to_group)
    val deleteBrushText = stringResource(Res.string.brush_delete_brush_item)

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
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            val menuItems = mutableListOf(
                (if (isFavorite) favRemoveText else favAddText) to onToggleFavorite,
            )
            if (onDuplicate != null) menuItems.add(duplicateText to onDuplicate)
            if (onShare != null) menuItems.add(shareText to onShare)
            if (isModified) {
                menuItems.add(resetText to onReset)
            }
            if (!isBuiltIn) {
                menuItems.add(renameText to onRename)
            }
            if (onUp != null) menuItems.add(moveUpText to onUp)
            if (onDown != null) menuItems.add(moveDownText to onDown)
            menuItems.add(moveToGroupText to onMoveGroup)
            if (!isBuiltIn) {
                menuItems.add(deleteBrushText to onDelete)
            }
            menuItems.forEach { (label, act) ->
                val isDelete = label == deleteBrushText
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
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
                Text(stringResource(Res.string.common_cancel))
            }
        }
    }
}

/** Dialog to move a preset into a group. */
@Composable
fun PaintingBrushMoveDialog(
    presetName: String,
    groups: List<String>,
    onDismiss: () -> Unit,
    onMove: (String) -> Unit,
    title: String? = null,
    label: @Composable (String) -> String,
) {
    val colors = RevoTheme.colors
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 360.dp,
    ) {
        Text(
            title ?: stringResource(Res.string.brush_move_to_group_title),
            color = colors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(presetName, color = colors.subText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        LazyColumn(Modifier.heightIn(max = 280.dp)) {
            items(groups) { g ->
                val groupDisplayName = label(g)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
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
                Text(stringResource(Res.string.common_cancel))
            }
        }
    }
}
