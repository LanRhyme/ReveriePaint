/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.ShapeNode
import com.reverie.paint.model.ShapeType
import com.reverie.paint.model.ShapePivot
import com.reverie.paint.studio.PaintingShapePanel
import com.reverie.paint.studio.ShapeOptions
import com.reverie.paint.studio.hasNodes
import com.reverie.paint.ui.theme.Morandi
import dev.chrisbanes.haze.HazeState
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTextButton

@Composable
fun ShapeToolPanel(vm: PaintViewModel, hazeState: HazeState? = null) {
    val state = vm.shapeState
    val currentType = state.type
    val options = ShapeOptions(
        state.fillMode, state.strokeWidth, state.keepAspect, state.fromCenter,
        state.cornerRadius, state.polygonSides, state.starPoints, state.starInnerRatio,
    )
    ToolFloatPanel(vm = vm, hazeState = hazeState) {
        PaintingShapePanel(
            type = currentType, onType = { state.switchType(it) },
            options = options, onChange = { next ->
                if (options.fillMode != next.fillMode) vm.updateShapeFillMode(next.fillMode.id)
                if (options.strokeWidth != next.strokeWidth) vm.updateShapeStrokeWidth(next.strokeWidth.toDouble())
                if (options.keepAspect != next.keepAspect) vm.updateShapeKeepAspect(next.keepAspect)
                if (options.fromCenter != next.fromCenter) {
                    state.fromCenter = next.fromCenter
                    vm.saveToolOptions()
                }
                state.cornerRadius = next.cornerRadius
                state.polygonSides = next.polygonSides
                state.starPoints = next.starPoints
                state.starInnerRatio = next.starInnerRatio
            },
            pivot = { ShapePivotMenu(vm) },
            nodes = {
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
                    androidx.compose.ui.res.pluralStringResource(
                        R.plurals.shape_node_count, state.nodes.size, state.nodes.size,
                    ),
                    color = Morandi.subText,
                    fontSize = 12.sp,
                )
            },
            actions = {
                if (state.active) {
                    ToolActionButton(
                        iconRes = R.drawable.ic_copy,
                        label = stringResource(R.string.shape_duplicate),
                        enabled = if (currentType.hasNodes) state.nodes.size >= 2 else state.p1 != state.p2,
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
            },
        )
    }
}

private fun ShapeState.switchType(next: ShapeType) {
    val previous = type
    type = next
    if (next == ShapeType.POLYGON) closed = true
    if (!active || previous.hasNodes == next.hasNodes) return
    if (next.hasNodes) {
        nodes.clear()
        nodes.add(ShapeNode(Point2D(p1.x, p1.y)))
        nodes.add(ShapeNode(Point2D(p2.x, p2.y)))
        selectedNodeIndex = 1
    } else if (nodes.isNotEmpty()) {
        p1 = nodes.first().pos.let { androidx.compose.ui.geometry.Offset(it.x, it.y) }
        p2 = nodes.last().pos.let { androidx.compose.ui.geometry.Offset(it.x, it.y) }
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
        RevoDropdownMenu(expanded = open, onDismissRequest = { open = false }, minWidth = 264.dp) {
            RevoDropdownMenuItem(
                text = stringResource(R.string.shape_pivot_auto),
                selected = state.pivot == ShapePivot.AUTO && !state.centeredCopy,
                onClick = { select(ShapePivot.AUTO) },
            )
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ShapePivot.entries.drop(1).chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (pivot in row) {
                            RevoTextButton(
                                modifier = Modifier.weight(1f),
                                primary = state.effectivePivot == pivot,
                                onClick = { select(pivot) },
                            ) {
                                Text(stringResource(pivot.labelRes()), fontSize = 12.sp)
                            }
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
