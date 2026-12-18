/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.ShapeFillMode
import com.reverie.paint.model.ShapeNode
import com.reverie.paint.model.ShapeType
import com.reverie.paint.model.ShapePivot
import com.reverie.paint.ui.components.ReDropdownMenu
import com.reverie.paint.ui.components.ReDropdownMenuItem
import com.reverie.paint.ui.components.ReTextButton
import com.reverie.paint.ui.theme.Morandi
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

@Composable
private fun getShapeTypeOptions(): List<ToolDropdownItemData<ShapeType>> {
    @Composable
    fun option(type: ShapeType, iconRes: Int) =
        ToolDropdownItemData(type, iconRes, stringResource(type.labelRes()))
    return listOf(
        option(ShapeType.LINE, R.drawable.ic_minus),
        option(ShapeType.RECT, R.drawable.ic_rect),
        option(ShapeType.ROUNDED_RECT, R.drawable.ic_rect),
        option(ShapeType.ELLIPSE, R.drawable.ic_ellipse),
        option(ShapeType.REGULAR_POLYGON, R.drawable.ic_triangle),
        option(ShapeType.STAR, R.drawable.ic_star),
        option(ShapeType.POLYLINE, R.drawable.ic_line),
        option(ShapeType.POLYGON, R.drawable.ic_polyline),
        option(ShapeType.BEZIER, R.drawable.ic_shape_bezier),
    )
}

@Composable
private fun getShapeFillOptions(): List<ToolDropdownItemData<ShapeFillMode>> {
    @Composable
    fun option(mode: ShapeFillMode, iconRes: Int) =
        ToolDropdownItemData(mode, iconRes, stringResource(mode.labelRes()))
    return listOf(
        option(ShapeFillMode.STROKE, R.drawable.ic_shape_stroke),
        option(ShapeFillMode.FILL, R.drawable.ic_shape_fill),
    )
}

/**
 * 形状工具浮窗属性面板
 */
@Composable
fun ShapeToolPanel(
    vm: PaintViewModel,
    hazeState: HazeState? = null,
) {
    val state = vm.shapeState
    val currentType = state.type
    val fillMode = state.fillMode
    val strokeWidth = state.strokeWidth
    var propsOpen by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    val hasStrokeSlider = fillMode != ShapeFillMode.FILL || currentType == ShapeType.LINE || currentType == ShapeType.POLYLINE
    val hasShapeSliders = currentType == ShapeType.ROUNDED_RECT ||
        currentType == ShapeType.REGULAR_POLYGON ||
        currentType == ShapeType.STAR
    val hasProps = hasStrokeSlider || hasShapeSliders

    val shapeTypeOptions = getShapeTypeOptions()
    val shapeFillOptions = getShapeFillOptions()

    ToolFloatPanel(modifier = Modifier, vm = vm, hazeState = hazeState) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.horizontalScroll(scrollState),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 1. 形状类型下拉
                ToolBubbleDropdown(
                    items = shapeTypeOptions,
                    selected = currentType,
                    onSelect = { newType ->
                        val oldType = state.type
                        state.type = newType
                        if (newType == ShapeType.POLYGON) {
                            state.closed = true
                        }
                        if (state.active) {
                            val wasMulti = oldType == ShapeType.POLYLINE || oldType == ShapeType.POLYGON || oldType == ShapeType.BEZIER
                            val isMulti = newType == ShapeType.POLYLINE || newType == ShapeType.POLYGON || newType == ShapeType.BEZIER
                            if (!wasMulti && isMulti) {
                                state.nodes.clear()
                                state.nodes.add(ShapeNode(Point2D(state.p1.x, state.p1.y)))
                                state.nodes.add(ShapeNode(Point2D(state.p2.x, state.p2.y)))
                                state.selectedNodeIndex = 1
                            } else if (wasMulti && !isMulti) {
                                if (state.nodes.isNotEmpty()) {
                                    state.p1 = androidx.compose.ui.geometry.Offset(state.nodes.first().pos.x, state.nodes.first().pos.y)
                                    state.p2 = if (state.nodes.size >= 2) androidx.compose.ui.geometry.Offset(state.nodes.last().pos.x, state.nodes.last().pos.y) else state.p1
                                }
                            }
                        }
                    },
                )

                // 2. 样式填充模式下拉 (线段类图元除外)
                if (currentType != ShapeType.LINE && currentType != ShapeType.POLYLINE) {
                    ToolBubbleDropdown(
                        items = shapeFillOptions,
                        selected = if (fillMode == ShapeFillMode.FILL) ShapeFillMode.FILL else ShapeFillMode.STROKE,
                        onSelect = { newFill ->
                            state.fillMode = newFill
                            vm.updateShapeFillMode(newFill.id)
                        },
                    )
                }

                // 3. 各形状专属开关与约束
                val box = currentType == ShapeType.RECT || currentType == ShapeType.ROUNDED_RECT ||
                    currentType == ShapeType.ELLIPSE
                val hasNodes = currentType == ShapeType.POLYLINE || currentType == ShapeType.POLYGON ||
                    currentType == ShapeType.BEZIER
                if (box) {
                    val circle = currentType == ShapeType.ELLIPSE
                    ToolActionButton(
                        iconRes = R.drawable.ic_link,
                        label = stringResource(if (circle) R.string.shape_perfect_circle else R.string.shape_keep_aspect),
                        modifier = Modifier.semantics { selected = state.keepAspect },
                        active = state.keepAspect,
                        onClick = {
                            state.keepAspect = !state.keepAspect
                            vm.updateShapeKeepAspect(state.keepAspect)
                        },
                    )
                }
                if (hasNodes) {
                    if (state.nodes.isNotEmpty()) {
                        ToolActionButton(
                            iconRes = R.drawable.ic_undo,
                            label = stringResource(R.string.selection_undo_point),
                            onClick = { vm.undoShapeNode() },
                        )
                    }
                    if (currentType != ShapeType.POLYGON) {
                        ToolActionButton(
                            iconRes = R.drawable.ic_select_polygon,
                            label = stringResource(R.string.shape_close),
                            modifier = Modifier.semantics { selected = state.closed },
                            active = state.closed,
                            onClick = { state.closed = !state.closed },
                        )
                    }
                    Text(
                        androidx.compose.ui.res.pluralStringResource(R.plurals.shape_node_count, state.nodes.size, state.nodes.size),
                        color = Morandi.subText,
                        fontSize = 12.sp,
                    )
                } else {
                    ToolActionButton(
                        iconRes = R.drawable.ic_focus_view,
                        label = stringResource(R.string.shape_from_center_short),
                        description = stringResource(R.string.shape_from_center),
                        modifier = Modifier.semantics { selected = state.fromCenter },
                        active = state.fromCenter,
                        onClick = {
                            state.fromCenter = !state.fromCenter
                            vm.saveToolOptions()
                        },
                    )
                }
                if (box) ShapePivotMenu(vm)

                // 4. 属性展开按钮 (仅在有可调节滑块属性时显示)
                if (hasProps) {
                    ToolActionButton(
                        iconRes = R.drawable.ic_sliders,
                        label = if (propsOpen) stringResource(R.string.selection_collapse) else stringResource(R.string.selection_props),
                        active = propsOpen,
                        onClick = { propsOpen = !propsOpen },
                    )
                }

                // 5. 动作操作: 确认完成 (✔) 与 取消 (✕)
                if (state.active) {
                    ToolActionButton(
                        iconRes = R.drawable.ic_copy,
                        label = stringResource(R.string.shape_duplicate),
                        enabled = if (hasNodes) state.nodes.size >= 2 else state.p1 != state.p2,
                        onClick = { vm.commitActiveShape(duplicate = true) },
                    )
                    ToolActionButton(
                        iconRes = R.drawable.ic_check,
                        label = stringResource(R.string.confirm),
                        primary = true,
                        onClick = { vm.commitActiveShape() },
                    )
                    ToolActionButton(
                        iconRes = R.drawable.ic_x,
                        label = stringResource(R.string.cancel),
                        danger = true,
                        onClick = { vm.cancelActiveShape() },
                    )
                }
            }

            // 纵向属性面板展开区
            if (propsOpen && hasProps) {
                val maxDrawerW = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 44)
                    .coerceAtLeast(220).dp
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .widthIn(min = minOf(260.dp, maxDrawerW), max = minOf(340.dp, maxDrawerW))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    if (hasStrokeSlider) {
                        ToolFloatSlider(
                            label = stringResource(R.string.shape_stroke_width),
                            valueText = "${strokeWidth.roundToInt()}px",
                            range = 1f..100f,
                            value = strokeWidth,
                            onValue = { w ->
                                state.strokeWidth = w
                                vm.updateShapeStrokeWidth(w.toDouble())
                            },
                            labelWidth = 56.dp,
                        )
                    }
                    when (currentType) {
                        ShapeType.ROUNDED_RECT -> {
                            ToolFloatSlider(
                                label = stringResource(R.string.shape_corner_radius),
                                valueText = "${state.cornerRadius.roundToInt()}px",
                                range = 0f..120f,
                                value = state.cornerRadius,
                                onValue = { state.cornerRadius = it },
                                labelWidth = 56.dp,
                            )
                        }
                        ShapeType.REGULAR_POLYGON -> {
                            ToolFloatSlider(
                                label = stringResource(R.string.shape_polygon_sides),
                                valueText = "${state.polygonSides}",
                                range = 3f..16f,
                                value = state.polygonSides.toFloat(),
                                onValue = { state.polygonSides = it.roundToInt() },
                                labelWidth = 56.dp,
                            )
                        }
                        ShapeType.STAR -> {
                            ToolFloatSlider(
                                label = stringResource(R.string.shape_star_points),
                                valueText = "${state.starPoints}",
                                range = 3f..12f,
                                value = state.starPoints.toFloat(),
                                onValue = { state.starPoints = it.roundToInt() },
                                labelWidth = 56.dp,
                            )
                            ToolFloatSlider(
                                label = stringResource(R.string.shape_star_inner_ratio),
                                valueText = "${(state.starInnerRatio * 100).roundToInt()}%",
                                range = 0.1f..0.9f,
                                value = state.starInnerRatio,
                                onValue = { state.starInnerRatio = it },
                                labelWidth = 56.dp,
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun ShapePivotMenu(vm: PaintViewModel) {
    val state = vm.shapeState
    var open by remember { mutableStateOf(false) }
    fun select(pivot: ShapePivot) {
        state.pivot = pivot
        state.centeredCopy = false
        vm.saveToolOptions()
        open = false
    }
    Box {
        ToolDropdownTriggerButton(
            iconRes = R.drawable.ic_grid,
            label = stringResource(R.string.shape_pivot),
            expanded = open,
            active = state.effectivePivot != ShapePivot.AUTO,
            onClick = { open = !open },
        )
        ReDropdownMenu(expanded = open, onDismissRequest = { open = false }, minWidth = 264.dp) {
            ReDropdownMenuItem(
                text = stringResource(R.string.shape_pivot_auto),
                selected = state.pivot == ShapePivot.AUTO && !state.centeredCopy,
                onClick = { select(ShapePivot.AUTO) },
            )
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ShapePivot.entries.drop(1).chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (pivot in row) {
                            ReTextButton(
                                text = stringResource(pivot.labelRes()),
                                modifier = Modifier.weight(1f),
                                primary = state.effectivePivot == pivot,
                                fontSize = 12.sp,
                                onClick = { select(pivot) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun ShapePivot.labelRes() = when (this) {
    ShapePivot.AUTO -> R.string.shape_pivot_auto
    ShapePivot.TOP_LEFT -> R.string.shape_pivot_top_left
    ShapePivot.TOP -> R.string.shape_pivot_top
    ShapePivot.TOP_RIGHT -> R.string.shape_pivot_top_right
    ShapePivot.LEFT -> R.string.shape_pivot_left
    ShapePivot.CENTER -> R.string.shape_pivot_center
    ShapePivot.RIGHT -> R.string.shape_pivot_right
    ShapePivot.BOTTOM_LEFT -> R.string.shape_pivot_bottom_left
    ShapePivot.BOTTOM -> R.string.shape_pivot_bottom
    ShapePivot.BOTTOM_RIGHT -> R.string.shape_pivot_bottom_right
}
