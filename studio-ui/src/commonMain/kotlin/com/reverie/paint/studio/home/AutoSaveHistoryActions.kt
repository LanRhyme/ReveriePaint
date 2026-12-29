// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoConfirmDialog

@Composable
fun AutoSaveHistoryActions(
    colors: HomePalette,
    triggerShape: Shape,
    maxSnapshots: Int,
    onSelectCount: (Int) -> Unit,
    hasSnapshots: Boolean,
    onClear: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AutoSaveCapacityDropdown(colors, triggerShape, maxSnapshots, onSelectCount)
        if (hasSnapshots) {
            Row(
                modifier = Modifier
                    .clip(triggerShape)
                    .background(colors.panelHi)
                    .clickable { onClear() }
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = colors.subText,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text(
                    text = stringResource(Res.string.auto_save_clear_all),
                    color = colors.subText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
fun AutoSaveClearConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    RevoConfirmDialog(
        title = stringResource(Res.string.auto_save_clear_confirm_title),
        message = stringResource(Res.string.auto_save_clear_confirm_desc),
        confirmText = stringResource(Res.string.auto_save_clear_all),
        cancelText = stringResource(Res.string.common_cancel),
        isDestructive = true,
        onConfirm = onConfirm,
        onDismissRequest = onDismiss,
        icon = { GalleryMenuIcon(Res.drawable.ic_alert_triangle) },
    )
}
