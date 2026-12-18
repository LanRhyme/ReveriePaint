/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import com.reverie.paint.model.LassoSubMode
import com.reverie.paint.model.SELECTION_SMOOTH_RANGE
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import com.reverie.paint.ui.theme.Motion
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import com.reverie.paint.ui.components.noRippleClickable
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import dev.chrisbanes.haze.HazeState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.core.*
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.Tool
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.theme.Morandi
import androidx.compose.ui.res.pluralStringResource

/**
 * Painting page: full-bleed canvas with touch painting + gestures,
 * overlaid by the top bar, left tool rail and popup panels.
 *
 * 画世界 Pro style: left tool rail with vertical sliders, top operation
 * bar, dark grid workspace with a centered white canvas.
 */
@Composable
internal fun PickerLayerSourceBar(
    tool: Tool,
    vm: PaintViewModel,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    chromeRevealed: Boolean = true,
) {
    AnimatedVisibility(
        visible = tool == Tool.PICKER && chromeRevealed,
        modifier = modifier,
        enter =
            androidx.compose.animation.fadeIn(Motion.enterSpring()) +
                androidx.compose.animation.slideInVertically(
                    Motion.enterSpring(),
                    initialOffsetY = { it / 2 }
                ),
        exit =
            androidx.compose.animation.fadeOut(Motion.exitTween(180)) +
                androidx.compose.animation.slideOutVertically(
                    Motion.exitTween(180),
                    targetOffsetY = { it / 2 }
                )
    ) {
        ToolFloatPanel(vm = vm, hazeState = hazeState, slot = UiPanelSlot.PICKER_SOURCE_BAR) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ToolBubbleDropdown(
                    items = listOf(
                        ToolDropdownItemData(0, R.drawable.ic_layers, stringResource(R.string.selection_current_layer)),
                        ToolDropdownItemData(1, R.drawable.ic_layerstack, stringResource(R.string.selection_all_layers)),
                    ),
                    selected = vm.pickerSampleLayers,
                    onSelect = { vm.updatePickerSampleLayers(it) },
                    active = true,
                )
                ToolBubbleDropdown(
                    items = listOf(
                        ToolDropdownItemData(
                            PickerAfterAction.CONTINUE, R.drawable.ic_picker, stringResource(R.string.picker_continue),
                        ),
                        ToolDropdownItemData(
                            PickerAfterAction.PREVIOUS, R.drawable.ic_last_tool,
                            stringResource(R.string.picker_return_previous),
                        ),
                        ToolDropdownItemData(
                            PickerAfterAction.BRUSH, R.drawable.ic_brush, stringResource(R.string.picker_return_brush),
                        ),
                    ),
                    selected = vm.pickerAfterAction,
                    onSelect = vm::updatePickerAfterAction,
                    active = true,
                )
            }
        }
    }
}

@Composable
internal fun SelectionMenuItem(
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .noRippleClickable {
                    onClick()
                }
                .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (danger) Color(0xFFB05552) else Morandi.text,
            fontSize = 13.sp,
        )
    }
}

// While editing a path, keep undo, progress and completion in the same footprint.
@Composable
internal fun SelectionFloatPanel(
    modifier: Modifier = Modifier,
    vm: PaintViewModel,
    tool: Tool,
    propsOpen: Boolean,
    onToggleProps: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    hazeState: HazeState? = null,
    polyPoints: List<Offset> = emptyList(),
    onPolyFinish: () -> Unit = {},
    onPolyUndo: () -> Unit = {},
    onPolyCancel: () -> Unit = {},
) {
    ToolFloatPanel(modifier = modifier, vm = vm, hazeState = hazeState) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val lassoEditing = tool == Tool.LASSO && vm.lassoMultiPoints.isNotEmpty()
            val polygonEditing = tool == Tool.SELECT_POLYGON && polyPoints.isNotEmpty()
            if (lassoEditing || polygonEditing) {
                val segments = lassoEditing && vm.lassoSubMode != LassoSubMode.POLYLINE
                val count = when {
                    polygonEditing -> polyPoints.size
                    segments -> vm.lassoSegmentCounts.size
                    else -> vm.lassoMultiPoints.size
                }
                val unit = when {
                    polygonEditing -> R.plurals.selection_count_vertices
                    segments -> R.plurals.selection_count_segments
                    else -> R.plurals.selection_count_points
                }
                SelectionDrawingBar(
                    count = pluralStringResource(unit, count, count),
                    onUndo = { if (polygonEditing) onPolyUndo() else vm.undoLassoPoint() },
                    onCancel = { if (polygonEditing) onPolyCancel() else vm.cancelLassoMulti() },
                    onFinish = { if (polygonEditing) onPolyFinish() else vm.finishLassoMulti() },
                )
                return@Column
            }

            // Expandable Modifiers Drawer for Magic Wand / Similar Color (容差, 空隙, 图层采样, 羽化, 扩缩, 平滑)
            if (propsOpen && (tool == Tool.MAGICWAND || tool == Tool.SELECT_SIMILAR)) {
                val maxDrawerW = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp - 44)
                    .coerceAtLeast(220).dp
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.width(minOf(420.dp, maxDrawerW)).padding(vertical = 4.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            ToolFloatSlider(
                                label = stringResource(R.string.selection_tolerance),
                                valueText = "${vm.selectionTolerance}",
                                range = 1f..100f,
                                value = vm.selectionTolerance.toFloat().coerceIn(1f, 100f),
                                onValue = { vm.updateSelectionTolerance(it.toInt()) },
                                labelWidth = 56.dp,
                            )
                        }
                        ToolBubbleDropdown(
                            items = listOf(
                                ToolDropdownItemData(0, R.drawable.ic_layers, stringResource(R.string.selection_current_layer)),
                                ToolDropdownItemData(1, R.drawable.ic_layerstack, stringResource(R.string.selection_all_layers)),
                            ),
                            selected = vm.selectionSampleLayers,
                            onSelect = { vm.updateSelectionSampleLayers(it) },
                            active = true,
                        )
                    }

                    if (tool == Tool.MAGICWAND) {
                        ToolFloatSlider(
                            label = stringResource(R.string.selection_close_gap),
                            valueText = "${vm.selectionCloseGap}px",
                            range = 0f..16f,
                            value = vm.selectionCloseGap.toFloat().coerceIn(0f, 16f),
                            onValue = { vm.updateSelectionCloseGap(it.toInt()) },
                            labelWidth = 56.dp,
                        )
                    }

                    // 拖动只更新参数显示, 松手时保存并基于原始选区基准非破坏应用
                    ToolFloatSlider(
                        label = stringResource(R.string.selection_feather),
                        valueText = "${vm.selectionFeatherRadius}px",
                        range = 0f..32f,
                        value = vm.selectionFeatherRadius.toFloat().coerceIn(0f, 32f),
                        onValue = { vm.updateSelectionFeather(it.roundToInt(), persist = false) },
                        onRelease = {
                            vm.saveToolOptions()
                            vm.applySelectionModifiers()
                        },
                        labelWidth = 56.dp,
                    )
                    ToolFloatSlider(
                        label = stringResource(R.string.selection_expand_contract),
                        valueText = if (vm.selectionExpand > 0) "+${vm.selectionExpand}px" else "${vm.selectionExpand}px",
                        range = -64f..64f,
                        value = vm.selectionExpand.toFloat().coerceIn(-64f, 64f),
                        onValue = { vm.updateSelectionExpand(it.roundToInt(), persist = false) },
                        onRelease = {
                            vm.saveToolOptions()
                            vm.applySelectionModifiers()
                        },
                        labelWidth = 56.dp,
                    )
                    ToolFloatSlider(
                        label = stringResource(R.string.selection_smooth),
                        valueText = "${vm.selectionSmoothRadius}px",
                        range = 0f..SELECTION_SMOOTH_RANGE.last.toFloat(),
                        value = vm.selectionSmoothRadius.toFloat(),
                        onValue = { vm.updateSelectionSmooth(it.roundToInt(), persist = false) },
                        onRelease = {
                            vm.saveToolOptions()
                            vm.applySelectionModifiers()
                        },
                        labelWidth = 56.dp,
                    )
                }
            }

            SelectionToolbar(vm, tool, propsOpen, onToggleProps)
        }
    }
}
