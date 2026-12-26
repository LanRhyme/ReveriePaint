/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import com.reverie.paint.ui.components.SliderReadout
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.dismissToolbarSqueezedWarning
import com.reverie.paint.core.importDocuments
import com.reverie.paint.core.importImageUriToNewLayer
import com.reverie.paint.core.importReferenceImageFromUri
import com.reverie.paint.core.updatePaintingUiScale
import com.reverie.paint.core.updateQuickSliderHeight
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoDialogSurface
import top.reverienook.revo.ui.RevoHoldToConfirmButton
import top.reverienook.revo.ui.RevoLinearProgressIndicator
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** 保留绘画页 320dp 的紧凑对话框，长文案和大字号时按钮可换行 */
@Composable
private fun PaintingNotice(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    discardSubtitle: String? = null,
    actionSpacing: Dp = 8.dp,
    actions: @Composable FlowRowScope.() -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RoundedCornerShape(RevoTheme.corners.lg)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(320.dp)
                .clip(shape)
                .background(colors.panel)
                .glassBorder(shape)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            if (discardSubtitle == null) {
                Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(colors.error.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_trash), null, Modifier.size(20.dp), tint = colors.error)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(title, color = colors.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Text(discardSubtitle, color = colors.subText, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Text(message, color = colors.subText, fontSize = 13.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(20.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(actionSpacing, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = actions,
            )
        }
    }
}

@Composable
internal fun ExitSaveDialog(
    vm: PaintViewModel,
    onDiscard: () -> Unit,
    onSaveAndExit: () -> Unit,
    onDismiss: () -> Unit,
) {
    PaintingNotice(
        title = stringResource(R.string.painting_dialog_save_project_title),
        message = stringResource(R.string.painting_dialog_save_project_msg, vm.docName),
        onDismiss = onDismiss,
        actionSpacing = 4.dp,
    ) {
        RevoTextButton(onDismiss, contentColor = RevoTheme.colors.subText) {
            Text(stringResource(R.string.common_cancel), fontSize = 13.sp)
        }
        RevoTextButton(onDiscard, contentColor = RevoTheme.colors.error) {
            Text(stringResource(R.string.painting_dialog_dont_save), fontSize = 13.sp)
        }
        RevoTextButton(onSaveAndExit) {
            Text(stringResource(R.string.painting_dialog_save_and_exit), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun DiscardConfirmDialog(
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    PaintingNotice(
        title = stringResource(R.string.painting_dialog_discard_title),
        discardSubtitle = stringResource(R.string.painting_dialog_discard_subtitle),
        message = stringResource(R.string.painting_dialog_discard_desc),
        onDismiss = onDismiss,
    ) {
        RevoHoldToConfirmButton(
            text = stringResource(R.string.painting_dialog_hold_to_discard),
            onConfirm = onDiscard,
            holdMillis = 600,
        )
        RevoTextButton(onDismiss) {
            Text(
                stringResource(R.string.painting_dialog_continue_editing),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
internal fun LowStorageDialog(message: String, onDismiss: () -> Unit) {
    PaintingNotice(
        title = stringResource(R.string.dialog_storage_insufficient_title),
        message = message.ifEmpty { stringResource(R.string.dialog_storage_insufficient_desc) },
        onDismiss = onDismiss,
    ) {
        RevoTextButton(onDismiss) {
            Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun LowMemoryDialog(
    message: String,
    onReleaseAndSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    PaintingNotice(
        title = stringResource(R.string.dialog_low_memory_title),
        message = message.ifEmpty { stringResource(R.string.dialog_low_memory_desc) },
        onDismiss = onDismiss,
    ) {
        RevoTextButton(onDismiss, contentColor = RevoTheme.colors.subText) {
            Text(stringResource(R.string.telemetry_notice_ok), fontSize = 13.sp)
        }
        RevoTextButton(onReleaseAndSave) {
            Text(stringResource(R.string.dialog_low_memory_save_action), fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

@Composable
private fun PaintingOptionsDialog(
    @DrawableRes icon: Int,
    title: String,
    description: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    RevoDialogSurface(
        onDismissRequest = onDismiss,
        maxWidth = 360.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(RevoTheme.colors.accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(icon),
                        contentDescription = null,
                        tint = RevoTheme.colors.accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    text = title,
                    color = RevoTheme.colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = description,
                color = RevoTheme.colors.subText,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(20.dp))
            content()
        }
    }
}

@Composable
fun ExternalImageImportDialog(
    uri: android.net.Uri,
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = RevoTheme.colors
    PaintingOptionsDialog(
        icon = R.drawable.ic_image,
        title = stringResource(R.string.painting_dialog_import_image_title),
        description = stringResource(R.string.painting_dialog_import_image_desc),
        onDismiss = onDismiss,
    ) {
        RevoTextButton(
            onClick = {
                onDismiss()
                vm.importImageUriToNewLayer(uri, context)
            },
            modifier = Modifier.fillMaxWidth(),
            primary = true,
        ) {
            Icon(painterResource(R.drawable.ic_layers), null, Modifier.size(16.dp))
            Text(stringResource(R.string.painting_dialog_import_as_layer), fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        RevoTextButton(
            onClick = {
                onDismiss()
                vm.importReferenceImageFromUri(uri)
            },
            modifier = Modifier.fillMaxWidth(),
            contentColor = colors.text,
        ) {
            Icon(painterResource(R.drawable.ic_eye), null, Modifier.size(16.dp))
            Text(stringResource(R.string.painting_dialog_import_as_reference))
        }
        Spacer(Modifier.height(10.dp))
        RevoTextButton(
            onClick = {
                onDismiss()
                vm.importDocuments(listOf(uri), context)
            },
            modifier = Modifier.fillMaxWidth(),
            contentColor = colors.text,
        ) {
            Icon(painterResource(R.drawable.ic_import), null, Modifier.size(16.dp))
            Text(stringResource(R.string.painting_dialog_import_as_project))
        }
        Spacer(Modifier.height(12.dp))
        RevoTextButton(onDismiss, Modifier.fillMaxWidth(), contentColor = colors.subText) {
            Text(stringResource(R.string.common_cancel), fontSize = 13.sp)
        }
    }
}

@Composable
internal fun ToolbarSqueezedDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    PaintingOptionsDialog(
        icon = R.drawable.ic_help_circle,
        title = stringResource(R.string.toolbar_squeezed_title),
        description = stringResource(R.string.toolbar_squeezed_desc),
        onDismiss = onDismiss,
    ) {
        ToolbarSizeSlider(
            label = stringResource(R.string.toolbar_squeezed_ui_scale),
            valueText = "${(vm.paintingUiScale * 100).toInt()}%",
            value = vm.paintingUiScale,
            range = 0.70f..1.30f,
            onValueChange = { vm.updatePaintingUiScale(it) },
        )
        Spacer(Modifier.height(16.dp))
        ToolbarSizeSlider(
            label = stringResource(R.string.toolbar_squeezed_slider_length),
            valueText = "${vm.quickSliderHeightDp} dp",
            value = vm.quickSliderHeightDp.toFloat(),
            range = 100f..260f,
            onValueChange = { vm.updateQuickSliderHeight(it.roundToInt()) },
        )
        Spacer(Modifier.height(24.dp))
        RevoTextButton(onDismiss, Modifier.fillMaxWidth(), primary = true) {
            Text(stringResource(R.string.common_confirm), fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        RevoTextButton(
            onClick = { vm.dismissToolbarSqueezedWarning(forever = true) },
            modifier = Modifier.fillMaxWidth(),
            contentColor = RevoTheme.colors.subText,
        ) {
            Text(stringResource(R.string.toolbar_squeezed_dismiss_forever), fontSize = 13.sp)
        }
    }
}

@Composable
private fun ToolbarSizeSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = RevoTheme.colors.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        if (valueText.endsWith("%")) {
            SliderReadout(valueText, value * 100f, 70f..130f, "%", 0) { onValueChange(it / 100f) }
        } else {
            SliderReadout(valueText, value, range, "dp", 0, onConfirm = onValueChange)
        }
    }
    Spacer(Modifier.height(6.dp))
    RevoSlider(value, onValueChange, Modifier.height(24.dp), valueRange = range)
}

/**
 * Clean, borderless Morandi progress dialog shown while unpacking brush packs (.abr / .bundle).
 */
@Composable
internal fun BrushImportProgressDialog(
    progress: Pair<Int, Int>,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RevoTheme.colors.scrim.copy(alpha = 0.5f))
            .noRippleClickable { /* block clicks */ },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(280.dp)
                .clip(RoundedCornerShape(RevoTheme.corners.lg))
                .background(RevoTheme.colors.panel)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.brush_importing_title),
                color = RevoTheme.colors.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(14.dp))
            val current = progress.first
            val total = maxOf(1, progress.second)
            val fraction = (current.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            RevoLinearProgressIndicator(
                progress = fraction,
                modifier = Modifier.fillMaxWidth().height(6.dp),
                trackColor = RevoTheme.colors.panelHi,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.brush_importing_progress, current, total),
                color = RevoTheme.colors.subText,
                fontSize = 13.sp,
            )
        }
    }
}

/** Text input dialog for the text tool (MVP). */
@Composable
fun TextInputDialog(
    onConfirm: (String, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var fontSize by remember { mutableStateOf(48f) }
    PaintInputDialog(onDismissRequest = onDismiss, maxWidth = 380.dp, scrollable = true) {
        Text(
            text = stringResource(R.string.text_input_dialog_title),
            color = Morandi.text,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            androidx.compose.material3.OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.text_input_placeholder), color = Morandi.subText) },
                colors =
                    androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Morandi.accent,
                        unfocusedBorderColor = Morandi.hairline,
                        focusedContainerColor = Morandi.panel,
                        unfocusedContainerColor = Morandi.panel,
                        cursorColor = Morandi.accent,
                    ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(stringResource(R.string.text_font_size), color = Morandi.text, fontSize = 12.sp, modifier = Modifier.widthIn(min = 40.dp))
                RevoSlider(
                    value = ((fontSize - 8f) / 192f).coerceIn(0f, 1f),
                    onValueChange = { frac -> fontSize = 8f + frac * 192f },
                    modifier = Modifier.weight(1f).height(20.dp),
                )
                SliderReadout(
                    "${fontSize.roundToInt()}", fontSize, 8f..200f, modifier = Modifier.widthIn(min = 36.dp),
                ) { fontSize = it }
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(onClick = onDismiss, contentColor = Morandi.subText) {
                Text(stringResource(R.string.common_cancel))
            }
            Spacer(Modifier.size(8.dp))
            RevoTextButton(onClick = { onConfirm(text, fontSize.toDouble()) }, primary = true) {
                Text(stringResource(R.string.common_confirm))
            }
        }
    }
}
