// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.QuickSliderInput
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingTransformHint(operation: TransformOperation?, centered: Boolean) {
    val label = when (operation ?: return) {
        TransformOperation.MOVE -> Res.string.common_move
        TransformOperation.PIVOT -> Res.string.transform_reference
        TransformOperation.SCALE -> Res.string.transform_scale
        TransformOperation.UNIFORM -> Res.string.transform_uniform
        TransformOperation.ROTATE -> Res.string.transform_rotate
        TransformOperation.ROTATE_STEP -> Res.string.transform_rotate_step
        TransformOperation.SHEAR -> Res.string.transform_shear
        TransformOperation.DISTORT -> Res.string.transform_mode_distort
        TransformOperation.PERSPECTIVE -> Res.string.transform_mode_perspective
        TransformOperation.COPY_RESTRICTED -> Res.string.transform_copy_restricted
    }
    val title = stringResource(label)
    Text(
        if (centered) stringResource(Res.string.transform_centered, title) else title,
        modifier = Modifier.background(
            RevoTheme.colors.panel, RoundedCornerShape(RevoTheme.corners.md),
        ).padding(horizontal = 12.dp, vertical = 6.dp),
        color = RevoTheme.colors.text,
        fontSize = 13.sp,
    )
}

@Composable
fun PaintingTransformValues(
    initial: TransformPose,
    initiallyLocked: Boolean,
    positionLimit: Float,
    dismiss: () -> Unit,
    canApply: (TransformPose) -> Boolean = { true },
    apply: (TransformPose, Boolean) -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    var locked by remember(initial) { mutableStateOf(initiallyLocked) }
    val colors = RevoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(Res.string.transform_values), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(stringResource(Res.string.transform_values_hint), color = colors.subText, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.transform_lock_ratio), Modifier.weight(1f), fontSize = 14.sp)
            RevoSwitch(checked = locked, onCheckedChange = { locked = it })
        }
        for (field in TransformValue.entries) {
            val label = when (field) {
                TransformValue.X -> Res.string.transform_position_x
                TransformValue.Y -> Res.string.transform_position_y
                TransformValue.WIDTH -> Res.string.create_width
                TransformValue.HEIGHT -> Res.string.create_height
                TransformValue.ROTATION -> Res.string.transform_rotate
                TransformValue.SHEAR_X -> Res.string.transform_shear_x
                TransformValue.SHEAR_Y -> Res.string.transform_shear_y
            }
            val range = when (field) {
                TransformValue.WIDTH, TransformValue.HEIGHT -> 0.01f..maxOf(MAX_TRANSFORM_SIZE, draft.value(field))
                TransformValue.X, TransformValue.Y -> -positionLimit..positionLimit
                TransformValue.ROTATION -> -360f..360f
                TransformValue.SHEAR_X, TransformValue.SHEAR_Y -> -MAX_SHEAR_DEGREES..MAX_SHEAR_DEGREES
            }
            val unit = when (field) {
                TransformValue.SHEAR_X, TransformValue.SHEAR_Y, TransformValue.ROTATION -> "°"
                else -> "px"
            }
            val input = remember(field, range) { QuickSliderInput.slider(range.start, range.endInclusive, unit, 2) }
            val text = input.text(draft.value(field).toDouble())
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), Modifier.weight(1f), fontSize = 14.sp)
                PaintNumberField(
                    NumberInputSpec(text, input.range, input.decimals, unit),
                    display = "$text $unit", filled = true,
                ) { value -> draft = draft.withValue(field, value.toFloat(), locked) }
            }
        }
        RevoTextButton(onClick = { draft = draft.copy(shape = draft.shape.copy(pivot = null)) }) {
            Text(stringResource(Res.string.transform_recenter))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            RevoTextButton(onClick = dismiss) { Text(stringResource(Res.string.common_cancel)) }
            RevoTextButton(
                onClick = { apply(draft, locked) },
                enabled = canApply(draft),
                primary = true,
            ) { Text(stringResource(Res.string.common_apply)) }
        }
    }
}
