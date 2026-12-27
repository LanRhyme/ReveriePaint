// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.create

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun SaveCanvasPresetDialog(
    width: Int, height: Int, dpi: Int, infinite: Boolean,
    onDismiss: () -> Unit, maxNameLength: Int = Int.MAX_VALUE, onSave: (CanvasPresetItem) -> Unit,
) {
    val colors = RevoTheme.colors
    val default = stringResource(Res.string.create_preset_default_title_format, width, height)
    var text by remember { mutableStateOf(default) }
    val name = text.trim().ifBlank { default }
    val description = stringResource(Res.string.create_custom_preset_desc_format, name)
    RevoDialogSurface(onDismiss, containerColor = colors.panel, maxWidth = 380.dp) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                stringResource(Res.string.create_preset_save_title),
                color = colors.text, fontSize = 18.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(10.dp))
            Text(stringResource(Res.string.create_preset_name_hint), color = colors.subText, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            RevoTextInput(text, { text = it }, "${width}×$height")
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                    Text(stringResource(Res.string.common_cancel))
                }
                Spacer(Modifier.width(8.dp))
                RevoTextButton(
                    onClick = {
                        onSave(CanvasPresetItem(
                            name = name, width = width, height = height, defaultPpi = dpi,
                            description = description, isCustom = true, isInfinite = infinite,
                        ))
                    },
                    enabled = name.length <= maxNameLength,
                    primary = true,
                ) {
                    Text(stringResource(Res.string.common_save), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun DeleteCanvasPresetDialog(item: CanvasPresetItem, onDismiss: () -> Unit, onDelete: () -> Unit) {
    RevoConfirmDialog(
        title = stringResource(Res.string.create_preset_delete_title),
        message = stringResource(Res.string.create_preset_delete_confirm, item.name),
        confirmText = stringResource(Res.string.common_delete),
        cancelText = stringResource(Res.string.common_cancel),
        isDestructive = true,
        icon = { Icon(painterResource(Res.drawable.ic_alert_triangle), null, Modifier.size(20.dp)) },
        onDismissRequest = onDismiss,
        onConfirm = onDelete,
    )
}
