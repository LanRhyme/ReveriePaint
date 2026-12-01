/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.ui.unit.sp

import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.components.ReSlider
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.reverie.paint.ui.components.noRippleClickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import com.reverie.paint.ui.theme.glassBorder
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.core.*
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.min

/**
 * Painting page: full-bleed canvas with touch painting + gestures,
 * overlaid by the top bar, left tool rail and popup panels.
 *
 * 画世界 Pro style: left tool rail with vertical sliders, top operation
 * bar, dark grid workspace with a centered white canvas.
 */
@Composable
internal fun ExitSaveDialog(
    vm: PaintViewModel,
    onDiscard: () -> Unit,
    onSaveAndExit: () -> Unit,
    onDismiss: () -> Unit,
) {
        val context = androidx.compose.ui.platform.LocalContext.current
        androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
            Box(
                modifier = Modifier
                    .width(320.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Morandi.panel)
                    .glassBorder(RoundedCornerShape(16.dp))
                    .padding(20.dp)
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.painting_dialog_save_project_title),
                        color = Morandi.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.painting_dialog_save_project_msg, vm.docName),
                        color = Morandi.subText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = Morandi.subText, fontSize = 13.sp)
                        Spacer(Modifier.width(4.dp))
                        ReTextButton(stringResource(R.string.painting_dialog_dont_save), onDiscard, textColor = Color(0xFFFF5252), fontSize = 13.sp)
                        Spacer(Modifier.width(4.dp))
                        ReTextButton(stringResource(R.string.painting_dialog_save_and_exit), onSaveAndExit, textColor = Morandi.accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
}

@Composable
internal fun DiscardConfirmDialog(
    onDiscard: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val holdProgress = remember { androidx.compose.animation.core.Animatable(0f) }
    val errorColor = Color(0xFFFF5252)

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(320.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .background(Morandi.panel)
                    .glassBorder(RoundedCornerShape(16.dp))
                    .padding(20.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(errorColor.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_trash),
                                contentDescription = null,
                                tint = errorColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.painting_dialog_discard_title),
                                color = Morandi.text,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.painting_dialog_discard_subtitle),
                                color = Morandi.subText,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.painting_dialog_discard_desc),
                        color = Morandi.subText,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )

                    Spacer(Modifier.height(20.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val btnShape = RoundedCornerShape(18.dp)
                        // 左侧：与 ReTextButton 一致的胶囊样式，长按 0.6s 填充触发
                        Box(
                            modifier = Modifier
                                .clip(btnShape)
                                .background(Morandi.panelHi.copy(alpha = 0.55f))
                                .glassBorder(btnShape)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onPress = {
                                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                            val job = scope.launch {
                                                holdProgress.snapTo(0f)
                                                holdProgress.animateTo(
                                                    targetValue = 1f,
                                                    animationSpec = tween(
                                                        durationMillis = 600,
                                                        easing = androidx.compose.animation.core.LinearEasing,
                                                    ),
                                                )
                                                haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                                onDiscard()
                                            }
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                if (job.isActive) {
                                                    job.cancel()
                                                    scope.launch {
                                                        holdProgress.animateTo(0f, tween(140))
                                                    }
                                                }
                                            }
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (holdProgress.value > 0f) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .align(Alignment.CenterStart),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth(holdProgress.value.coerceIn(0f, 1f))
                                            .background(errorColor),
                                    )
                                }
                            }
                            val fgColor = androidx.compose.ui.graphics.lerp(
                                errorColor,
                                Color.White,
                                (holdProgress.value * 1.6f).coerceIn(0f, 1f),
                            )
                            Text(
                                text = stringResource(R.string.painting_dialog_hold_to_discard),
                                color = fgColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            )
                        }

                        Spacer(Modifier.width(8.dp))

                        // 右侧：继续编辑（与第一个弹窗主按钮同款 ReTextButton）
                        ReTextButton(
                            text = stringResource(R.string.painting_dialog_continue_editing),
                            onClick = onDismiss,
                            textColor = Morandi.accent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ExternalImageImportDialog(
    uri: android.net.Uri,
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(20.dp),
            color = Morandi.panel,
            border = androidx.compose.foundation.BorderStroke(1.dp, Morandi.border),
            modifier = Modifier.width(360.dp),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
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
                            .background(Morandi.accent.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_image),
                            contentDescription = null,
                            tint = Morandi.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.painting_dialog_import_image_title),
                        color = Morandi.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.painting_dialog_import_image_desc),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(20.dp))

                // 选项一：插入为新图层
                ReTextButton(
                    text = stringResource(R.string.painting_dialog_import_as_layer),
                    onClick = {
                        onDismiss()
                        vm.importImageUriToNewLayer(uri, context)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    icon = R.drawable.ic_layers,
                    containerColor = Morandi.accent,
                    contentColor = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )

                Spacer(Modifier.height(10.dp))

                // 选项二：载入为参考图
                ReTextButton(
                    text = stringResource(R.string.painting_dialog_import_as_reference),
                    onClick = {
                        onDismiss()
                        vm.importReferenceImageFromUri(uri)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    icon = R.drawable.ic_eye,
                    containerColor = Morandi.panelHi,
                    contentColor = Morandi.text,
                    fontSize = 14.sp,
                )

                Spacer(Modifier.height(10.dp))

                // 选项三：导入为新工程
                ReTextButton(
                    text = stringResource(R.string.painting_dialog_import_as_project),
                    onClick = {
                        onDismiss()
                        vm.importDocuments(listOf(uri), context)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    icon = R.drawable.ic_import,
                    containerColor = Morandi.panelHi,
                    contentColor = Morandi.text,
                    fontSize = 14.sp,
                )

                Spacer(Modifier.height(12.dp))

                // 取消
                ReTextButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = Color.Transparent,
                    contentColor = Morandi.subText,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
internal fun ToolbarSqueezedDialog(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(20.dp),
            color = Morandi.panel,
            border = androidx.compose.foundation.BorderStroke(1.dp, Morandi.border),
            modifier = Modifier.width(360.dp),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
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
                            .background(Morandi.accent.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_help_circle),
                            contentDescription = null,
                            tint = Morandi.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.toolbar_squeezed_title),
                        color = Morandi.text,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.toolbar_squeezed_desc),
                    color = Morandi.subText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(20.dp))

                // Slider 1: UI Scale (0.70x ~ 1.30x)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.toolbar_squeezed_ui_scale),
                            color = Morandi.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "${(vm.paintingUiScale * 100).toInt()}%",
                            color = Morandi.subText,
                            fontSize = 13.sp,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    ReSlider(
                        value = ((vm.paintingUiScale - 0.70f) / 0.60f).coerceIn(0f, 1f),
                        onValue = { fraction ->
                            val newScale = 0.70f + fraction * 0.60f
                            vm.updatePaintingUiScale(newScale)
                        },
                        height = 24,
                    )
                }

                Spacer(Modifier.height(16.dp))

                // Slider 2: Quick Slider Height (100dp ~ 260dp)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.toolbar_squeezed_slider_length),
                            color = Morandi.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "${vm.quickSliderHeightDp} dp",
                            color = Morandi.subText,
                            fontSize = 13.sp,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    ReSlider(
                        value = ((vm.quickSliderHeightDp - 100f) / 160f).coerceIn(0f, 1f),
                        onValue = { fraction ->
                            val newHeight = (100f + fraction * 160f).roundToInt()
                            vm.updateQuickSliderHeight(newHeight)
                        },
                        height = 24,
                    )
                }

                Spacer(Modifier.height(24.dp))

                // Confirm button
                ReTextButton(
                    text = stringResource(R.string.common_confirm),
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = Morandi.accent,
                    contentColor = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )

                Spacer(Modifier.height(8.dp))

                // Don't show again button
                ReTextButton(
                    text = stringResource(R.string.toolbar_squeezed_dismiss_forever),
                    onClick = {
                        vm.dismissToolbarSqueezedWarning(forever = true)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = Color.Transparent,
                    contentColor = Morandi.subText,
                    fontSize = 13.sp,
                )
            }
        }
    }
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
            .background(Color.Black.copy(alpha = 0.5f))
            .noRippleClickable { /* block clicks */ },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(280.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Morandi.panel)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.brush_importing_title),
                color = Morandi.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(14.dp))
            val current = progress.first
            val total = maxOf(1, progress.second)
            val fraction = (current.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            androidx.compose.material3.LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = Morandi.accent,
                trackColor = Morandi.panelHi,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.brush_importing_progress, current, total),
                color = Morandi.subText,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
internal fun LowStorageDialog(
    message: String,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .width(320.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Morandi.panel)
                .glassBorder(RoundedCornerShape(16.dp))
                .padding(20.dp),
        ) {
            Column {
                Text(
                    text = stringResource(R.string.dialog_storage_insufficient_title),
                    color = Morandi.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = message.ifEmpty { stringResource(R.string.dialog_storage_insufficient_desc) },
                    color = Morandi.subText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.common_confirm),
                        onClick = onDismiss,
                        textColor = Morandi.accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LowMemoryDialog(
    message: String,
    onReleaseAndSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Box(
            modifier = Modifier
                .width(320.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Morandi.panel)
                .glassBorder(RoundedCornerShape(16.dp))
                .padding(20.dp),
        ) {
            Column {
                Text(
                    text = stringResource(R.string.dialog_low_memory_title),
                    color = Morandi.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = message.ifEmpty { stringResource(R.string.dialog_low_memory_desc) },
                    color = Morandi.subText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ReTextButton(
                        text = stringResource(R.string.telemetry_notice_ok),
                        onClick = onDismiss,
                        textColor = Morandi.subText,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.width(8.dp))
                    ReTextButton(
                        text = stringResource(R.string.dialog_low_memory_save_action),
                        onClick = onReleaseAndSave,
                        textColor = Morandi.accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}





/** Text input dialog for the text tool (MVP). */
@Composable
fun TextInputDialog(
    onConfirm: (String, Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    var fontSize by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(48f) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.text_input_dialog_title), color = com.reverie.paint.ui.theme.Morandi.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.text_input_placeholder), color = com.reverie.paint.ui.theme.Morandi.subText) },
                    colors =
                        androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = com.reverie.paint.ui.theme.Morandi.accent,
                            unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                            focusedContainerColor = com.reverie.paint.ui.theme.Morandi.panelHi,
                            unfocusedContainerColor = com.reverie.paint.ui.theme.Morandi.panelHi,
                            cursorColor = com.reverie.paint.ui.theme.Morandi.accent,
                        ),
                )
                Row(
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(stringResource(R.string.text_font_size), color = com.reverie.paint.ui.theme.Morandi.text, fontSize = 12.sp, modifier = Modifier.width(40.dp))
                    ReSlider(
                        value = ((fontSize - 8f) / 192f).coerceIn(0f, 1f),
                        onValue = { frac -> fontSize = 8f + frac * 192f },
                        modifier = Modifier.weight(1f),
                    )
                    Text("${fontSize.roundToInt()}", color = com.reverie.paint.ui.theme.Morandi.text, fontSize = 12.sp, modifier = Modifier.width(36.dp))
                }
            }
        },
        confirmButton = {
            ReTextButton(stringResource(R.string.common_confirm), { onConfirm(text, fontSize.toDouble()) }, textColor = com.reverie.paint.ui.theme.Morandi.accentHi)
        },
        dismissButton = {
            ReTextButton(stringResource(R.string.common_cancel), onDismiss, textColor = com.reverie.paint.ui.theme.Morandi.subText)
        },
        containerColor = com.reverie.paint.ui.theme.Morandi.panelHi,
    )
}
