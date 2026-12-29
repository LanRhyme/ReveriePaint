// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.SelectionShape
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class CanvasArea(
    val x: Int, val y: Int, val width: Int, val height: Int, val shape: SelectionShape = SelectionShape.Rectangle,
) {
    fun valid(maxWidth: Int = 8192, maxHeight: Int = 8192) =
        width in 1..maxWidth && height in 1..maxHeight && x in 0..maxWidth - width &&
            y in 0..maxHeight - height && width.toLong() * height <= 16_777_216L
}

@Composable
private fun Heading(label: String) {
    Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = RevoTheme.colors.text)
}

@Composable
fun CropDialog(
    document: StudioDocument,
    dismiss: () -> Unit,
    confirm: (CanvasArea) -> Unit,
) {
    var width by remember { mutableStateOf(document.width.toString()) }
    var height by remember { mutableStateOf(document.height.toString()) }
    var x by remember { mutableStateOf("0") }
    var y by remember { mutableStateOf("0") }
    fun pixels(text: String) = text.takeIf { it.length in 1..4 && it.all { c -> c in '0'..'9' } }?.toInt() ?: -1
    val area = CanvasArea(pixels(x), pixels(y), pixels(width), pixels(height))
    RevoDialogSurface(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Heading(stringResource(Res.string.canvas_crop))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val left = stringResource(Res.string.crop_left)
                val top = stringResource(Res.string.crop_top)
                RevoTextInput(x, { x = it }, left, Modifier.weight(1f), label = left)
                RevoTextInput(y, { y = it }, top, Modifier.weight(1f), label = top)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val w = stringResource(Res.string.width)
                val h = stringResource(Res.string.height)
                RevoTextInput(width, { width = it }, w, Modifier.weight(1f), label = "$w (px)")
                ActionIcon(Icons.Rounded.SwapHoriz, stringResource(Res.string.swap_dimensions)) {
                    val swap = width
                    width = height
                    height = swap
                }
                RevoTextInput(height, { height = it }, h, Modifier.weight(1f), label = "$h (px)")
            }
            Text(
                stringResource(Res.string.create_pixels, document.width, document.height),
                color = RevoTheme.colors.subText, fontSize = 12.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton({ confirm(area) }, enabled = area.valid(document.width, document.height)) {
                    Text(stringResource(Res.string.confirm))
                }
            }
        }
    }
}

@Composable
fun SavePrompt(title: String, dismiss: () -> Unit, discard: () -> Unit, save: () -> Unit) {
    var confirming by remember(title) { mutableStateOf(false) }
    if (confirming) {
        PaintingNotice(
            title = stringResource(Res.string.painting_dialog_discard_title),
            discardSubtitle = stringResource(Res.string.painting_dialog_discard_subtitle),
            discardIcon = painterResource(Res.drawable.ic_trash),
            message = stringResource(Res.string.painting_dialog_discard_desc),
            onDismiss = dismiss,
        ) {
            PaintingDiscardActions(
                holdLabel = stringResource(Res.string.painting_dialog_hold_to_discard),
                continueLabel = stringResource(Res.string.painting_dialog_continue_editing),
                onDiscard = discard,
                onDismiss = dismiss,
            )
        }
    } else {
        PaintingNotice(
            title = stringResource(Res.string.painting_dialog_save_project_title),
            message = stringResource(Res.string.painting_dialog_save_project_msg, title),
            onDismiss = dismiss,
            actionSpacing = 4.dp,
        ) {
            PaintingSaveActions(
                cancelLabel = stringResource(Res.string.common_cancel),
                discardLabel = stringResource(Res.string.painting_dialog_dont_save),
                saveLabel = stringResource(Res.string.painting_dialog_save_and_exit),
                onDismiss = dismiss,
                onDiscard = { confirming = true },
                onSaveAndExit = save,
            )
        }
    }
}

@Composable
fun StudioMessage(title: String, message: String?, dismiss: () -> Unit) {
    RevoDialogSurface(dismiss) {
        Heading(title)
        Spacer(Modifier.height(14.dp))
        if (!message.isNullOrBlank()) {
            Text(
                message, color = RevoTheme.colors.subText,
                modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
            )
        }
        RevoButton(dismiss, modifier = Modifier.align(Alignment.End)) { Text(stringResource(Res.string.confirm)) }
    }
}
