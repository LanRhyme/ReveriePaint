/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.Image
import com.reverie.paint.model.LassoSubMode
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import com.reverie.paint.ui.theme.Motion
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import com.reverie.paint.ui.components.ReSlider
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.reverie.paint.ui.components.noRippleClickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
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
import com.reverie.paint.model.PickerAfterAction
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.theme.Morandi
import kotlin.math.min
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

// Floating selection panel docked at the bottom of the screen, in the style
// of Krita's tool options docker. Each selection tool exposes its own
// property set: the magic wand / similar-color tools get a tolerance slider
// plus the common feather/expand/contract/smooth modifiers, while simple
// lasso-style tools only get the common modifiers (like Krita, which has no
// tolerance on the lasso). No close button: switching tools hides it.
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
            // 多次操作套索在编完成/取消栏
            if (tool == Tool.LASSO && vm.lassoMultiPoints.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolFloatChip(
                        label = stringResource(R.string.selection_complete_close),
                        selected = true,
                        onClick = { vm.finishLassoMulti() }
                    )
                    ToolFloatChip(
                        label = stringResource(R.string.selection_undo_point),
                        onClick = { vm.undoLassoPoint() }
                    )
                    ToolFloatChip(
                        label = stringResource(R.string.selection_discard),
                        danger = true,
                        onClick = { vm.cancelLassoMulti() }
                    )
                    Text(
                        if (vm.lassoSubMode == LassoSubMode.POLYLINE) {
                            pluralStringResource(R.plurals.selection_count_points, vm.lassoMultiPoints.size, vm.lassoMultiPoints.size)
                        } else {
                            pluralStringResource(R.plurals.selection_count_segments, vm.lassoSegmentCounts.size, vm.lassoSegmentCounts.size)
                        },
                        color = Morandi.subText,
                        fontSize = 11.sp,
                    )
                }
            }

            // 多边形选择在编完成/取消栏
            if (tool == Tool.SELECT_POLYGON && polyPoints.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolFloatChip(
                        label = stringResource(R.string.selection_complete_sel),
                        selected = true,
                        onClick = onPolyFinish
                    )
                    ToolFloatChip(
                        label = stringResource(R.string.selection_undo_point),
                        onClick = onPolyUndo
                    )
                    ToolFloatChip(
                        label = stringResource(R.string.common_cancel),
                        danger = true,
                        onClick = onPolyCancel
                    )
                    Text(
                        pluralStringResource(R.plurals.selection_count_vertices, polyPoints.size, polyPoints.size),
                        color = Morandi.subText,
                        fontSize = 11.sp,
                    )
                }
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
                        range = 0f..16f,
                        value = vm.selectionSmoothRadius.toFloat().coerceIn(0f, 16f),
                        onValue = { vm.updateSelectionSmooth(it.roundToInt(), persist = false) },
                        onRelease = {
                            vm.saveToolOptions()
                            vm.applySelectionModifiers()
                        },
                        labelWidth = 56.dp,
                    )
                }
            }

            // Main Bar: Dropdowns + Action Buttons
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 套索工具操作方法 (自由描画, 折线, 自由+折线)
                if (tool == Tool.LASSO) {
                    ToolBubbleDropdown(
                        items = listOf(
                            ToolDropdownItemData(LassoSubMode.FREEHAND, R.drawable.ic_lasso, stringResource(R.string.selection_submode_freehand)),
                            ToolDropdownItemData(LassoSubMode.POLYLINE, R.drawable.ic_polyline, stringResource(R.string.selection_submode_polyline)),
                            ToolDropdownItemData(LassoSubMode.HYBRID, R.drawable.ic_lasso_multi, stringResource(R.string.selection_submode_hybrid)),
                        ),
                        selected = vm.lassoSubMode,
                        onSelect = { vm.updateLassoSubMode(it) },
                        active = true,
                    )
                }

                // 选区模式 (新建, 增加, 减去, 相交)
                ToolBubbleDropdown(
                    items = listOf(
                        ToolDropdownItemData(0, R.drawable.ic_sel_mode_new, stringResource(R.string.selection_mode_new)),
                        ToolDropdownItemData(1, R.drawable.ic_sel_mode_add, stringResource(R.string.selection_mode_add)),
                        ToolDropdownItemData(2, R.drawable.ic_sel_mode_sub, stringResource(R.string.selection_mode_sub)),
                        ToolDropdownItemData(3, R.drawable.ic_sel_mode_intersect, stringResource(R.string.selection_mode_intersect)),
                    ),
                    selected = vm.selectionMode,
                    onSelect = { vm.updateSelectionMode(it) },
                    active = true,
                )

                // 操作按钮组: 反选
                SelectionActionItem(
                    iconRes = R.drawable.ic_refresh,
                    label = stringResource(R.string.selection_invert),
                    onClick = { vm.invertSelectionAction() },
                )

                // 复制 / 剪切 (气泡下拉)
                ToolBubbleDropdown(
                    items = listOf(
                        ToolDropdownItemData(0, R.drawable.ic_copy, stringResource(R.string.selection_copy_new)),
                        ToolDropdownItemData(1, R.drawable.ic_copy, stringResource(R.string.selection_copy_cur)),
                        ToolDropdownItemData(2, R.drawable.ic_cut, stringResource(R.string.selection_cut_new)),
                        ToolDropdownItemData(3, R.drawable.ic_cut, stringResource(R.string.selection_cut_cur)),
                    ),
                    selected = null,
                    labelOverride = stringResource(R.string.selection_copy_cut),
                    iconOverride = R.drawable.ic_copy,
                    onSelect = { option ->
                        when (option) {
                            0 -> vm.copyOrCutSelection(cut = false, toNewLayer = true)
                            1 -> vm.copyOrCutSelection(cut = false, toNewLayer = false)
                            2 -> vm.copyOrCutSelection(cut = true, toNewLayer = true)
                            3 -> vm.copyOrCutSelection(cut = true, toNewLayer = false)
                        }
                    },
                )

                // 存储选区 / 选区历史
                SelectionActionItem(
                    iconRes = R.drawable.ic_bookmark_plus,
                    label = stringResource(R.string.selection_bottom_action_save),
                    active = vm.savedSelectionsPopupOpen,
                    onClick = {
                        vm.discardTransientTransformSelection()
                        vm.savedSelectionsPopupOpen = !vm.savedSelectionsPopupOpen
                    },
                )

                // 取消按钮
                SelectionActionItem(
                    iconRes = R.drawable.ic_trash,
                    label = stringResource(R.string.common_cancel),
                    danger = true,
                    onClick = { vm.clearSelectionAction() },
                )

                // 魔棒/相似选区独占的属性展开按钮
                if (tool == Tool.MAGICWAND || tool == Tool.SELECT_SIMILAR) {
                    SelectionActionItem(
                        iconRes = R.drawable.ic_sliders,
                        label = if (propsOpen) stringResource(R.string.selection_collapse) else stringResource(R.string.selection_props),
                        active = propsOpen,
                        onClick = { onToggleProps() },
                    )
                }
            }
        }
    }
}

@Composable
internal fun SelectionActionItem(
    iconRes: Int,
    label: String,
    primary: Boolean = false,
    danger: Boolean = false,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    ToolActionButton(
        iconRes = iconRes,
        label = label,
        primary = primary,
        danger = danger,
        active = active,
        onClick = onClick,
    )
}



/** Catmull-Rom spline through the anchor points - Krita's path tool draws
 * Bézier curves through the clicked anchors; this produces an equivalent
 * smooth curve used to commit a path selection */
