// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingLayerHierarchy(
    inGroup: Boolean, hasTargets: Boolean, enabled: Boolean, moveOut: () -> Unit, moveIn: () -> Unit,
) {
    if (inGroup) {
        PaintingLayerAction(
            painterResource(Res.drawable.ic_folder_out), stringResource(Res.string.layer_op_move_out_group),
            enabled, moveOut,
        )
    }
    if (hasTargets) {
        PaintingLayerAction(
            painterResource(Res.drawable.ic_folder_in), stringResource(Res.string.layer_op_move_into_group),
            enabled, moveIn,
        )
    }
}

@Composable
fun <T> PaintingMoveToGroupDialog(
    availableGroups: List<T>,
    index: (T) -> Int,
    name: @Composable (T) -> String,
    onSelectGroup: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 360.dp,
    ) {
        Text(
            stringResource(Res.string.layer_move_into_group_title),
            color = RevoTheme.colors.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 280.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            if (availableGroups.isEmpty()) {
                Text(
                    stringResource(Res.string.layer_no_other_groups),
                    color = RevoTheme.colors.subText,
                    fontSize = 13.sp,
                )
            } else {
                availableGroups.forEach { grp ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                            .clickable { onSelectGroup(index(grp)) }
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            painterResource(Res.drawable.ic_folder),
                            contentDescription = null,
                            tint = RevoTheme.colors.icon,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(name(grp), color = RevoTheme.colors.text, fontSize = 14.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            RevoTextButton(onClick = onDismiss, contentColor = RevoTheme.colors.subText) {
                Text(stringResource(Res.string.cancel))
            }
        }
    }
}

@Composable
internal fun PaintingGroupMaskHint() {
    Text(
        stringResource(Res.string.layer_group_mask_hint),
        modifier = Modifier.padding(start = 44.dp, end = 14.dp, bottom = 8.dp),
        color = RevoTheme.colors.subText, fontSize = 12.sp,
    )
}

@Composable
internal fun PaintingGroupPassThrough(checked: Boolean, enabled: Boolean, maskEnabled: Boolean, toggle: () -> Unit) {
    PaintingLayerToggle(
        painterResource(Res.drawable.ic_sliders), stringResource(Res.string.layer_op_pass_through),
        checked, enabled, toggle,
    )
    if (checked) {
        Text(
            stringResource(
                if (maskEnabled) Res.string.layer_pass_through_mask_hint else Res.string.layer_pass_through_hint,
            ),
            modifier = Modifier.padding(start = 44.dp, end = 14.dp, bottom = 8.dp),
            color = RevoTheme.colors.subText, fontSize = 12.sp,
        )
    }
}

/** A group is merged in isolation. Its children are never merged down into the next sibling. */
@Composable
fun PaintingGroupOperations(
    locked: Boolean,
    canDuplicate: Boolean,
    canRename: Boolean,
    canDelete: Boolean,
    canMerge: Boolean,
    canLock: Boolean,
    duplicate: () -> Unit,
    rename: () -> Unit,
    delete: () -> Unit,
    merge: () -> Unit,
    toggleLock: () -> Unit,
    mask: @Composable () -> Unit = {},
    extra: @Composable () -> Unit = {},
) {
    PaintingLayerAction(
        painterResource(Res.drawable.ic_copy), stringResource(Res.string.layer_op_duplicate_group),
        canDuplicate, duplicate,
    )
    PaintingLayerAction(
        painterResource(Res.drawable.ic_rename), stringResource(Res.string.layer_op_rename), canRename, rename,
    )
    mask()
    PaintingLayerAction(
        painterResource(Res.drawable.ic_trash), stringResource(Res.string.layer_op_delete_group), canDelete, delete,
    )
    PaintingLayerAction(
        painterResource(Res.drawable.ic_merge_down), stringResource(Res.string.layer_op_merge_group), canMerge, merge,
    )
    extra()
    PaintingLayerToggle(
        painterResource(Res.drawable.ic_lock), stringResource(Res.string.layer_op_lock_group),
        locked, canLock, toggleLock,
    )
}
