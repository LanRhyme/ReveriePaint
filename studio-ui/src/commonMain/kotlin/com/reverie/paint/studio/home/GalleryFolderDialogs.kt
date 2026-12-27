// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio.home

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun GalleryCreateDialog(
    colors: HomePalette,
    folderName: String,
    onFolderNameChange: (String) -> Unit,
    onCreate: (String) -> GalleryFolderError?,
    onDismiss: () -> Unit,
    properties: DialogProperties = DialogProperties(),
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }
    var error by remember(folderName) { mutableStateOf<GalleryFolderError?>(null) }
    val submit = {
        if (folderName.isNotBlank()) {
            error = onCreate(folderName.trim())
            if (error == null) {
                onDismiss()
                onFolderNameChange("")
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = properties,
    ) {
        Box(
            modifier = Modifier
                .width(328.dp)
                .imePadding()
                .revoDialogSurface(
                    containerColor = colors.panel,
                )
                .padding(22.dp),
        ) {
            Column {
                Text(
                    text = stringResource(Res.string.home_dialog_new_folder_title),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = folderName,
                    onValueChange = onFolderNameChange,
                    singleLine = true,
                    shape = RoundedCornerShape(RevoTheme.corners.md),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    placeholder = {
                        Text(stringResource(Res.string.home_dialog_folder_name_hint), color = colors.subText)
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.text,
                        unfocusedTextColor = colors.text,
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedContainerColor = colors.panelHi,
                        unfocusedContainerColor = colors.panelHi,
                        cursorColor = colors.accent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )
                error?.let {
                    val message = when (it) {
                        GalleryFolderError.Exists -> Res.string.home_rename_error_folder_exists
                        GalleryFolderError.Invalid -> Res.string.gallery_invalid_album
                        else -> Res.string.gallery_create_failed
                    }
                    Text(stringResource(message), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                    Spacer(Modifier.width(8.dp))
                    RevoTextButton(onClick = submit, primary = true, enabled = folderName.isNotBlank()) {
                        Text(stringResource(Res.string.common_create), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun GalleryMoveDialog(
    colors: HomePalette,
    choices: List<Pair<String, Int>>?,
    hasRootOption: Boolean,
    onMove: (String) -> Unit,
    onDismiss: () -> Unit,
    onNewFolder: (() -> Unit)? = null,
) {
    val folderChoices = choices.orEmpty()
    val totalRows = (if (hasRootOption) 1 else 0) + folderChoices.size

    Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .width(328.dp)
                .revoDialogSurface(
                    containerColor = colors.panel,
                )
                .padding(22.dp),
        ) {
            Column {
                Text(
                    text = stringResource(Res.string.home_dialog_move_title),
                    color = colors.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(14.dp))
                if (choices == null) {
                    Text(stringResource(Res.string.common_loading), color = colors.subText)
                } else if (totalRows == 0) {
                    Text(
                        text = stringResource(Res.string.home_dialog_move_empty_folders),
                        color = colors.subText,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        var rowIdx = 0
                        if (hasRootOption) {
                            val rowShape = moveRowShape(rowIdx++, totalRows)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(colors.panelHi)
                                    .clickable {
                                        onMove("")
                                    }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_folder_symlink),
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = stringResource(Res.string.home_dialog_move_to_root),
                                    color = colors.accent,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        folderChoices.forEach { (folderName, count) ->
                            val rowShape = moveRowShape(rowIdx++, totalRows)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(colors.panelHi)
                                    .clickable {
                                        onMove(folderName)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_folder),
                                    contentDescription = null,
                                    tint = colors.icon,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = folderName,
                                    color = colors.text,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.panel.copy(alpha = 0.7f))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = "$count",
                                        color = colors.subText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (onNewFolder != null) {
                        RevoTextButton(onClick = onNewFolder) { Text(stringResource(Res.string.gallery_new_stack)) }
                    }
                    RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                }
            }
        }
    }
}

@Composable
private fun moveRowShape(index: Int, size: Int): Shape {
    val top = if (index == 0) RevoTheme.corners.md else RevoTheme.corners.xs
    val bottom = if (index == size - 1) RevoTheme.corners.md else RevoTheme.corners.xs
    return RoundedCornerShape(top, top, bottom, bottom)
}
