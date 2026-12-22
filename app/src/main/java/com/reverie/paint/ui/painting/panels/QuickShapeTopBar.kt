/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.cancelQuickShape
import com.reverie.paint.core.commitQuickShape
import com.reverie.paint.core.rotateQuickShapeBy
import com.reverie.paint.core.scaleQuickShapeBy
import com.reverie.paint.core.snapQuickShapeToAngle
import com.reverie.paint.core.updateQuickShapeCurvedContourEnabled
import com.reverie.paint.core.updateQuickShapePreview
import com.reverie.paint.model.QuickShapeConversions
import com.reverie.paint.model.QuickShapeEditHint
import com.reverie.paint.model.QuickShapeGeometry
import com.reverie.paint.model.QuickShapeHold
import com.reverie.paint.model.QuickShapeType
import com.reverie.paint.model.quickShapeEditCapabilities
import com.reverie.paint.ui.painting.PaintingIconButton
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.glassBorder

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickShapeTopBar(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    reshapeHeld: Boolean = false,
    onReshapePointer: (PointerId?) -> Unit = {},
) {
    val type = remember(vm) { derivedStateOf { vm.activeQuickShape?.type } }.value ?: return
    val reshapeCallback by rememberUpdatedState(onReshapePointer)
    DisposableEffect(vm) { onDispose { reshapeCallback(null) } }

    val capabilities = quickShapeEditCapabilities(
        type = type,
        boxHandles = vm.quickShapeBoxHandlesEnabled,
        conversions = vm.quickShapeConversionsEnabled,
        contour = vm.quickShapeContourEnabled,
    )

    val nameRes = if (type == QuickShapeType.NONE) R.string.common_none else type.labelRes()

    val hintRes = when (capabilities.hint) {
        QuickShapeEditHint.LINE -> R.string.quick_shape_hint_line
        QuickShapeEditHint.TRIANGLE -> R.string.quick_shape_hint_triangle
        QuickShapeEditHint.CIRCLE -> R.string.quick_shape_hint_circle
        QuickShapeEditHint.ELLIPSE -> R.string.quick_shape_hint_ellipse
        QuickShapeEditHint.CONTOUR -> R.string.quick_shape_hint_contour
        QuickShapeEditHint.QUAD -> R.string.quick_shape_hint_quad
        QuickShapeEditHint.CURVE -> R.string.quick_shape_curve_edit_hint
        QuickShapeEditHint.ARC -> R.string.quick_shape_arc_edit_hint
        QuickShapeEditHint.BOX -> R.string.quick_shape_box_edit_hint
        QuickShapeEditHint.GENERIC -> R.string.quick_shape_hint_generic
    }

    val actionEnabled = !vm.quickShapeCommitting && !reshapeHeld

    var expanded by remember { mutableStateOf(false) }
    val corners = RoundedCornerShape(Theme.corners.panel)
    Column(
        modifier = modifier
            .widthIn(max = 370.dp)
            .background(Morandi.panel, corners)
            .glassBorder(corners)
            .padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaintingIconButton(
                icon = R.drawable.ic_undo,
                description = stringResource(R.string.quick_shape_keep_freehand),
                onClick = vm::cancelQuickShape,
                enabled = actionEnabled,
            )
            Text(
                text = stringResource(nameRes), color = Morandi.text, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 4.dp),
            )
            val conversion = when (type) {
                QuickShapeType.TRIANGLE -> R.string.quick_shape_equilateral
                QuickShapeType.CIRCLE -> R.string.quick_shape_to_ellipse
                QuickShapeType.ELLIPSE -> R.string.quick_shape_to_circle
                QuickShapeType.RECTANGLE, QuickShapeType.QUADRILATERAL -> R.string.quick_shape_to_square
                else -> null
            }
            if (conversion != null) {
                RevoTextButton(
                    enabled = actionEnabled,
                    onClick = {
                        val shape = vm.activeQuickShape ?: return@RevoTextButton
                        vm.activeQuickShape = if (shape.type == QuickShapeType.CIRCLE) {
                            shape.copy(type = QuickShapeType.ELLIPSE)
                        } else QuickShapeHold.regularize(shape)
                        vm.updateQuickShapePreview()
                    },
                ) {
                    Text(stringResource(conversion), fontSize = 11.sp)
                }
            }
            PaintingIconButton(
                icon = R.drawable.ic_sliders,
                description = stringResource(R.string.selection_props),
                selected = expanded,
                enabled = actionEnabled,
                onClick = { expanded = !expanded },
            )
            PaintingIconButton(
                icon = R.drawable.ic_check,
                description = stringResource(R.string.common_done),
                enabled = actionEnabled,
                onClick = { vm.commitQuickShape() },
                tint = Morandi.accent,
            )
        }
        if (!expanded) return@Column
        Text(
            text = stringResource(hintRes), color = Morandi.subText, fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
        )
        if (capabilities.showConversions) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                for (target in QuickShapeConversions.Target.entries) {
                    if (target == QuickShapeConversions.Target.SQUARE && type != QuickShapeType.CONTOUR) continue
                    val label = when (target) {
                        QuickShapeConversions.Target.PARALLELOGRAM -> R.string.quick_shape_to_parallelogram
                        QuickShapeConversions.Target.RECTANGLE -> R.string.quick_shape_to_rectangle
                        QuickShapeConversions.Target.SQUARE -> R.string.quick_shape_to_square
                    }
                    QuickShapeChip(stringResource(label), actionEnabled) {
                        vm.activeQuickShape = QuickShapeConversions.convert(vm.activeQuickShape ?: return@QuickShapeChip, target)
                        vm.updateQuickShapePreview()
                    }
                }
            }
        }

        // 朝向吸附大类（水平 / 垂直 / 45°）
        if (capabilities.showSnap) {
            Spacer(Modifier.height(5.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                QuickShapeChip(
                    label = stringResource(R.string.quick_shape_snap_horizontal),
                    enabled = actionEnabled,
                    onClick = { vm.snapQuickShapeToAngle(0f) },
                )
                QuickShapeChip(
                    label = stringResource(R.string.quick_shape_snap_vertical),
                    enabled = actionEnabled,
                    onClick = { vm.snapQuickShapeToAngle(90f) },
                )
                QuickShapeChip(
                    label = stringResource(R.string.quick_shape_snap_diagonal),
                    enabled = actionEnabled,
                    onClick = { vm.snapQuickShapeToAngle(45f) },
                )
            }
        }

        // 几何微调大类（旋转 ↺ 15° / ↻ 15°，缩放 － / ＋）
        val hasTransformTweak = capabilities.showRotate || capabilities.showScale
        if (hasTransformTweak) {
            Spacer(Modifier.height(5.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (capabilities.showRotate) {
                    QuickShapeChip(
                        label = stringResource(R.string.quick_shape_rotate_ccw),
                        enabled = actionEnabled,
                        onClick = { vm.rotateQuickShapeBy(-15f) },
                    )
                    QuickShapeChip(
                        label = stringResource(R.string.quick_shape_rotate_cw),
                        enabled = actionEnabled,
                        onClick = { vm.rotateQuickShapeBy(15f) },
                    )
                }
                if (capabilities.showScale) {
                    QuickShapeChip(
                        label = stringResource(R.string.quick_shape_scale_down),
                        enabled = actionEnabled,
                        onClick = { vm.scaleQuickShapeBy(0.8f) },
                    )
                    QuickShapeChip(
                        label = stringResource(R.string.quick_shape_scale_up),
                        enabled = actionEnabled,
                        onClick = { vm.scaleQuickShapeBy(1.25f) },
                    )
                }
            }
        }

        // 轮廓编辑大类（仅 QUAD/CONTOUR 显示，矩形排除）
        if (capabilities.showContourMode) {
            Spacer(Modifier.height(5.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val curved = remember(vm) { derivedStateOf { vm.activeQuickShape?.contourCurved == true } }.value
                QuickShapeChip(
                    label = stringResource(R.string.quick_shape_contour_straight),
                    enabled = actionEnabled,
                    selected = !curved,
                    onClick = {
                        val shape = vm.activeQuickShape ?: return@QuickShapeChip
                        vm.updateQuickShapeCurvedContourEnabled(false)
                        vm.activeQuickShape = QuickShapeGeometry.setContourCurved(shape, false)
                        vm.updateQuickShapePreview()
                    },
                )
                QuickShapeChip(
                    label = stringResource(R.string.quick_shape_contour_curved),
                    enabled = actionEnabled,
                    selected = curved,
                    onClick = {
                        val shape = vm.activeQuickShape ?: return@QuickShapeChip
                        vm.updateQuickShapeCurvedContourEnabled(true)
                        vm.activeQuickShape = QuickShapeGeometry.setContourCurved(shape, true)
                        vm.updateQuickShapePreview()
                    },
                )
            }
        }

        if (capabilities.showHoldReshape) {
            Spacer(Modifier.height(6.dp))
            QuickShapeHoldChip(
                label = stringResource(R.string.quick_shape_hold_contour),
                held = reshapeHeld, enabled = !vm.quickShapeCommitting, onPointer = reshapeCallback,
            )
        }
    }
}

@Composable
private fun QuickShapeChip(
    label: String,
    enabled: Boolean,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    RevoTextButton(onClick = onClick, primary = selected, enabled = enabled) { Text(label, fontSize = 11.sp) }
}

@Composable
private fun QuickShapeHoldChip(
    label: String,
    held: Boolean,
    enabled: Boolean,
    onPointer: (PointerId?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Theme.corners.sm)
    val bg = if (held) Morandi.accent else Morandi.panelHi
    val fg = if (held) Morandi.onAccent else Morandi.text
    Box(
        modifier = modifier
            .semantics { contentDescription = label }
            .height(32.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(shape)
            .background(bg)
            // 追踪第二指按压与抬起状态，配合控制点拖拽实现双指变形
            .pointerInput(enabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    if (enabled) onPointer(down.id)
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.firstOrNull { it.id == down.id }
                            pointer?.consume()
                        } while (pointer != null && pointer.pressed)
                    } finally {
                        onPointer(null)
                    }
                }
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.sp,
            fontWeight = if (held) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
