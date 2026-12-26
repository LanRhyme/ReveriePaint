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
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

data class CanvasArea(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun valid(maxWidth: Int = 8192, maxHeight: Int = 8192) =
        width in 1..maxWidth && height in 1..maxHeight && x in 0..maxWidth - width &&
            y in 0..maxHeight - height && width.toLong() * height <= 16_777_216L
}

@Composable
private fun Heading(label: String) {
    Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = RevoTheme.colors.text)
}

@Composable
fun CanvasDialog(
    crop: StudioDocument?,
    dismiss: () -> Unit,
    confirm: (CanvasArea, Boolean) -> Unit,
) {
    var width by remember { mutableStateOf((crop?.width ?: 1600).toString()) }
    var height by remember { mutableStateOf((crop?.height ?: 1100).toString()) }
    var x by remember { mutableStateOf("0") }
    var y by remember { mutableStateOf("0") }
    var transparent by remember { mutableStateOf(false) }
    val area = CanvasArea(x.toIntOrNull() ?: -1, y.toIntOrNull() ?: -1,
        width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
    val valid = if (crop == null) area.valid() else area.valid(crop.width, crop.height)
    fun number(value: String) = value.take(4).filter { it in '0'..'9' }
    RevoDialogSurface(dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Heading(stringResource(if (crop == null) Res.string.file_new else Res.string.canvas_crop))
            if (crop != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val left = stringResource(Res.string.crop_left)
                    val top = stringResource(Res.string.crop_top)
                    RevoTextInput(x, { x = number(it) }, left, Modifier.weight(1f), label = left)
                    RevoTextInput(y, { y = number(it) }, top, Modifier.weight(1f), label = top)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((w, h) in listOf(1024 to 1024, 1920 to 1080, 2480 to 3508)) {
                        RevoTextButton({
                            width = w.toString()
                            height = h.toString()
                        }) { Text("$w × $h", fontSize = 12.sp) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val w = stringResource(Res.string.width)
                val h = stringResource(Res.string.height)
                RevoTextInput(width, { width = number(it) }, w, Modifier.weight(1f), label = "$w (px)")
                ActionIcon(Icons.Rounded.SwapHoriz, stringResource(Res.string.swap_dimensions)) {
                    val swap = width
                    width = height
                    height = swap
                }
                RevoTextInput(height, { height = number(it) }, h, Modifier.weight(1f), label = "$h (px)")
            }
            if (crop == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RevoCheckbox(transparent, { transparent = it })
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(Res.string.transparent), color = RevoTheme.colors.text)
                }
            }
            Text(
                if (crop == null) stringResource(Res.string.new_dimensions) else "${crop.width} × ${crop.height} px",
                color = RevoTheme.colors.subText, fontSize = 12.sp,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton({ confirm(area, transparent) }, enabled = valid) {
                    Text(stringResource(if (crop == null) Res.string.create else Res.string.confirm))
                }
            }
        }
    }
}

@Composable
fun SavePrompt(title: String, dismiss: () -> Unit, discard: () -> Unit, save: () -> Unit) {
    RevoDialogSurface(dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Heading(stringResource(Res.string.save_changes))
            Text(title, color = RevoTheme.colors.text, fontWeight = FontWeight.Medium)
            Text(stringResource(Res.string.save_prompt), color = RevoTheme.colors.subText)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RevoTextButton(discard) { Text(stringResource(Res.string.discard)) }
                Spacer(Modifier.weight(1f))
                RevoTextButton(dismiss) { Text(stringResource(Res.string.cancel)) }
                RevoButton(save) { Text(stringResource(Res.string.file_save)) }
            }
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
