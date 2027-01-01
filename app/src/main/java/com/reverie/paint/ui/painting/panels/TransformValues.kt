/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.MAX_SHEAR_DEGREES
import com.reverie.paint.core.MAX_TRANSFORM_SIZE
import com.reverie.paint.core.TransformOperation
import com.reverie.paint.core.TransformState
import com.reverie.paint.core.TransformValue
import com.reverie.paint.core.editPose
import com.reverie.paint.core.pose
import com.reverie.paint.model.InfiniteTileWindow
import com.reverie.paint.model.QuickSliderInput
import com.reverie.paint.model.TransformMode
import com.reverie.paint.ui.components.NumberInputSpec
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.ui.components.PaintNumberField
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

@Composable
internal fun TransformGestureHint(state: TransformState) {
    val label = when (state.operation ?: return) {
        TransformOperation.MOVE -> R.string.common_move
        TransformOperation.PIVOT -> R.string.transform_reference
        TransformOperation.SCALE -> R.string.canvas_adjust_group_scale
        TransformOperation.UNIFORM -> R.string.transform_uniform
        TransformOperation.ROTATE -> R.string.transform_rotate
        TransformOperation.ROTATE_STEP -> R.string.transform_rotate_step
        TransformOperation.SHEAR -> R.string.transform_shear
        TransformOperation.DISTORT -> R.string.transform_mode_distort
        TransformOperation.PERSPECTIVE -> R.string.transform_mode_perspective
        TransformOperation.COPY_RESTRICTED -> R.string.transform_copy_restricted
    }
    val operation = stringResource(label)
    Text(
        if (state.centered) stringResource(R.string.transform_centered, operation) else operation,
        modifier = Modifier.background(
            RevoTheme.colors.panel, RoundedCornerShape(RevoTheme.corners.md),
        ).padding(horizontal = 12.dp, vertical = 6.dp),
        color = RevoTheme.colors.text,
        fontSize = 13.sp,
    )
}

@Composable
internal fun TransformValuesDialog(state: TransformState, dismiss: () -> Unit) {
    var draft by remember(state) { mutableStateOf(state.pose) }
    var locked by remember(state) { mutableStateOf(state.mode == TransformMode.STANDARD) }
    val colors = RevoTheme.colors
    PaintInputDialog(dismiss, maxWidth = 360.dp, scrollable = true) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.transform_values), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.transform_values_hint), color = colors.subText, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.transform_lock_ratio), Modifier.weight(1f), fontSize = 14.sp)
                RevoSwitch(checked = locked, onCheckedChange = { locked = it })
            }
            for (field in TransformValue.entries) {
                val label = when (field) {
                    TransformValue.X -> R.string.transform_position_x
                    TransformValue.Y -> R.string.transform_position_y
                    TransformValue.WIDTH -> R.string.create_width
                    TransformValue.HEIGHT -> R.string.create_height
                    TransformValue.ROTATION -> R.string.transform_rotate
                    TransformValue.SHEAR_X -> R.string.transform_shear_x
                    TransformValue.SHEAR_Y -> R.string.transform_shear_y
                }
                val range = when (field) {
                    TransformValue.WIDTH, TransformValue.HEIGHT -> 0.01f..maxOf(MAX_TRANSFORM_SIZE, draft.value(field))
                    TransformValue.X, TransformValue.Y -> {
                        val limit = InfiniteTileWindow.LIMIT.toFloat()
                        -limit..limit
                    }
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
                Text(stringResource(R.string.transform_recenter))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                RevoTextButton(onClick = dismiss) { Text(stringResource(R.string.common_cancel)) }
                RevoTextButton(
                    onClick = {
                        state.editPose { draft }
                        state.switchMode(if (locked) TransformMode.STANDARD else TransformMode.FREE)
                        dismiss()
                    },
                    primary = true,
                ) { Text(stringResource(R.string.common_apply)) }
            }
        }
    }
}
