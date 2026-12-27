/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import com.reverie.paint.model.LassoSubMode
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import com.reverie.paint.ui.theme.Motion
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.reverie.paint.studio.PaintingSelectionDrawingBar
import com.reverie.paint.studio.PaintingSelectionPanel
import com.reverie.paint.studio.PaintingToleranceHud
import com.reverie.paint.studio.SelectionOptions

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
                    items = layerSampleOptions(),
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

/** Keep per-gesture tolerance changes from recomposing the painting page. */
@Composable
internal fun LiveToleranceHud(vm: PaintViewModel, enabled: Boolean, modifier: Modifier = Modifier) {
    PaintingToleranceHud(
        visible = vm.liveToleranceHudVisible && enabled,
        value = vm.liveToleranceValue,
        fillLabel = if (vm.liveToleranceTool == Tool.FILL) stringResource(R.string.fill_tolerance) else null,
        modifier = modifier,
    )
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
        val lassoEditing = tool == Tool.LASSO && vm.lassoMultiPoints.isNotEmpty()
        val polygonEditing = tool == Tool.SELECT_POLYGON && polyPoints.isNotEmpty()
        if (lassoEditing || polygonEditing) {
            val segments = lassoEditing && vm.lassoSubMode != LassoSubMode.POLYLINE
            val count = when {
                polygonEditing -> polyPoints.size
                segments -> vm.lassoSegmentCounts.size
                else -> vm.lassoMultiPoints.size
            }
            PaintingSelectionDrawingBar(
                count = count,
                segments = segments,
                polygon = polygonEditing,
                canFinish = if (polygonEditing) polyPoints.size >= 3 else vm.lassoMultiPoints.size >= 3,
                onUndo = { if (polygonEditing) onPolyUndo() else vm.undoLassoPoint() },
                onCancel = { if (polygonEditing) onPolyCancel() else vm.cancelLassoMulti() },
                onFinish = { if (polygonEditing) onPolyFinish() else vm.finishLassoMulti() },
            )
        } else {
            val showProps = propsOpen && (tool == Tool.MAGICWAND || tool == Tool.SELECT_SIMILAR)
            PaintingSelectionPanel(
                options = if (showProps) SelectionOptions(
                    tolerance = vm.selectionTolerance, sampleLayers = vm.selectionSampleLayers,
                    closeGap = vm.selectionCloseGap, expand = vm.selectionExpand,
                    smooth = vm.selectionSmoothRadius, feather = vm.selectionFeatherRadius,
                ) else null,
                contiguous = tool == Tool.MAGICWAND,
                allowReference = true,
                onTolerance = vm::updateSelectionTolerance,
                onSample = vm::updateSelectionSampleLayers,
                onGap = vm::updateSelectionCloseGap,
                onFeather = { vm.updateSelectionFeather(it, persist = false) },
                onExpand = { vm.updateSelectionExpand(it, persist = false) },
                onSmooth = { vm.updateSelectionSmooth(it, persist = false) },
                onApply = {
                    vm.saveToolOptions()
                    vm.applySelectionModifiers()
                },
            ) {
                SelectionToolbar(vm, tool, propsOpen, onToggleProps)
            }
        }
    }
}
