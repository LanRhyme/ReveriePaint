// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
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
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoTextButton

@Composable
fun AutoSaveRestoreConfirmDialog(
    displayName: String,
    hasUnsavedChanges: Boolean,
    colors: HomePalette,
    onDismiss: () -> Unit,
    onRestoreReplace: () -> Unit,
    onRestoreAsCopy: () -> Unit,
) {
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        containerColor = colors.panel,
    ) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(Res.string.auto_save_restore_confirm_title),
                    color = colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = if (hasUnsavedChanges) {
                    stringResource(Res.string.auto_save_restore_confirm_msg)
                } else {
                    stringResource(Res.string.auto_save_restore_confirm_msg_clean, displayName)
                },
                color = colors.subText,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )

            Spacer(Modifier.height(20.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RevoTextButton(onClick = onRestoreReplace, primary = true, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.auto_save_restore_replace))
                }

                RevoTextButton(onClick = onRestoreAsCopy, primary = false, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.auto_save_restore_as_copy))
                }

                RevoTextButton(onClick = onDismiss, primary = false, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    }
}
