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
