/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.PuppetWarpGeometry
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.PaintingTransformNudge
import com.reverie.paint.studio.PaintingTransformNudgeToggle
import dev.chrisbanes.haze.HazeState

/**
 * Professional Transform Tool Panel matching Krita & Huashijie Pro.
 * Provides quick transform modes (标准, 自由, 透视, 扭曲), horizontal/vertical flips,
 * 90-degree rotations, canvas alignment, micro-step D-pad, and reset action.
 */
@Composable
fun TransformPanel(
    vm: PaintViewModel,
    tfState: TransformState,
    onReset: () -> Unit = {},
    onCommit: () -> Unit = {},
    onCancel: () -> Unit = {},
    hazeState: HazeState? = null,
) {
    var showDpad by remember { mutableStateOf(false) }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AnimatedVisibility(visible = showDpad) {
            PaintingTransformNudge(
                onPressStart = tfState::beginNudgeGesture,
                onNudge = { dx, dy ->
                    tfState.nudgeBy(dx, dy)
                    if (tfState.mode == TransformMode.PUPPET) vm.solvePuppetWarp(tfState)
                },
                onPressEnd = tfState::endNudgeGesture,
            )
        }

        // Main Bottom Floating Panel
        ToolFloatPanel(modifier = Modifier, vm = vm, hazeState = hazeState) {
            // Functional Action Buttons Row
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 1. 变换模式下拉
                val hasVectorTarget = remember(vm.layers, vm.currentLayerIndex, vm.selectedLayerIndices) {
                    vm.editTargetLayers().any { vm.layers.getOrNull(it)?.nodeType == LayerNodeType.VECTOR }
                }
                val modeItems = if (vm.transformSession.copyOnly) {
                    listOf(
                        ToolDropdownItemData(TransformMode.STANDARD, R.drawable.ic_tf_standard, stringResource(R.string.transform_mode_standard)),
                        ToolDropdownItemData(TransformMode.FREE, R.drawable.ic_tf_free, stringResource(R.string.transform_mode_free)),
                    )
                } else {
                    listOf(
                        ToolDropdownItemData(TransformMode.STANDARD, R.drawable.ic_tf_standard, stringResource(R.string.transform_mode_standard)),
                        ToolDropdownItemData(TransformMode.FREE, R.drawable.ic_tf_free, stringResource(R.string.transform_mode_free)),
                        ToolDropdownItemData(TransformMode.PERSPECTIVE, R.drawable.ic_tf_perspective, stringResource(R.string.transform_mode_perspective)),
                        ToolDropdownItemData(TransformMode.DISTORT, R.drawable.ic_tf_distort, stringResource(R.string.transform_mode_distort)),
                        ToolDropdownItemData(TransformMode.PUPPET, R.drawable.ic_tf_puppet, stringResource(R.string.transform_mode_puppet)),
                    ).filterNot {
                        hasVectorTarget && (it.value == TransformMode.DISTORT || it.value == TransformMode.PUPPET)
                    }
                }
                ToolBubbleDropdown(
                    items = modeItems,
                    selected = tfState.mode,
                    onSelect = { modeVal ->
                        if (tfState.mode != modeVal) {
                            val wasPuppet = tfState.mode == TransformMode.PUPPET
                            tfState.mode = modeVal
                            val b = tfState.bounds
                            val mList = List(16) { idx ->
                                val r = idx / 4
                                val c = idx % 4
                                Offset(
                                    b.left + b.width * (c / 3f),
                                    b.top + b.height * (r / 3f),
                                )
                            }
                            tfState.meshPoints = mList
                            tfState.origMeshPoints = mList
                            tfState.quadCorners = listOf(b.topLeft, b.topRight, b.bottomRight, b.bottomLeft)
                            tfState.puppetPins = emptyList()
                            tfState.selectedPuppetPin = -1
                            tfState.puppetMesh = null
                            tfState.puppetDeformedVerts = FloatArray(0)
                            tfState.puppetTriOrder = IntArray(0)
                            if (modeVal == TransformMode.PUPPET) {
                                if (vm.transformSession.previewBitmap != null) {
                                    vm.buildPuppetWarpMesh(tfState)
                                }
                            } else if (wasPuppet) {
                                vm.clearPuppetWarp()
                            }
                        }
                    },
                    active = true,
                )

                if (tfState.mode == TransformMode.PUPPET) {
                    // 显示网格
                    ToolActionButton(
                        iconRes = R.drawable.ic_grid,
                        label = stringResource(R.string.transform_puppet_show_mesh),
                        active = tfState.puppetShowMesh,
                        onClick = { tfState.puppetShowMesh = !tfState.puppetShowMesh },
                    )
                    // 网格密度
                    ToolBubbleDropdown(
                        items = listOf(
                            ToolDropdownItemData(PuppetWarpGeometry.DENSITY_SPARSE, R.drawable.ic_tf_puppet, stringResource(R.string.transform_puppet_density_sparse)),
                            ToolDropdownItemData(PuppetWarpGeometry.DENSITY_NORMAL, R.drawable.ic_tf_puppet, stringResource(R.string.transform_puppet_density_normal)),
                            ToolDropdownItemData(PuppetWarpGeometry.DENSITY_DENSE, R.drawable.ic_tf_puppet, stringResource(R.string.transform_puppet_density_dense)),
                        ),
                        selected = tfState.puppetDensity,
                        labelOverride = stringResource(R.string.transform_puppet_density),
                        onSelect = { density ->
                            if (tfState.puppetDensity != density) {
                                tfState.puppetDensity = density
                                if (vm.transformSession.previewBitmap != null) {
                                    vm.buildPuppetWarpMesh(tfState, density = density)
                                }
                            }
                        },
                    )
                    val selIdx = tfState.selectedPuppetPin
                    if (selIdx in tfState.puppetPins.indices) {
                        ToolActionButton(
                            iconRes = R.drawable.ic_arrow_up,
                            label = stringResource(R.string.transform_puppet_pin_forward),
                            onClick = {
                                val prev = tfState.puppetPins.toList()
                                val list = prev.toMutableList()
                                val p = list[selIdx]
                                list[selIdx] = p.copy(depth = (p.depth + 1).coerceAtMost(10))
                                tfState.puppetPins = list
                                tfState.pushPuppetPinSnapshot(prev, selIdx)
                                vm.solvePuppetWarp(tfState)
                            },
                        )
                        ToolActionButton(
                            iconRes = R.drawable.ic_arrow_down,
                            label = stringResource(R.string.transform_puppet_pin_backward),
                            onClick = {
                                val prev = tfState.puppetPins.toList()
                                val list = prev.toMutableList()
                                val p = list[selIdx]
                                list[selIdx] = p.copy(depth = (p.depth - 1).coerceAtLeast(-10))
                                tfState.puppetPins = list
                                tfState.pushPuppetPinSnapshot(prev, selIdx)
                                vm.solvePuppetWarp(tfState)
                            },
                        )
                        ToolActionButton(
                            iconRes = R.drawable.ic_trash,
                            label = stringResource(R.string.transform_puppet_pin_delete),
                            danger = true,
                            onClick = {
                                val prev = tfState.puppetPins.toList()
                                tfState.puppetPins = prev.toMutableList().apply { removeAt(selIdx) }
                                tfState.selectedPuppetPin = -1
                                tfState.pushPuppetPinSnapshot(prev, selIdx)
                                vm.solvePuppetWarp(tfState)
                            },
                        )
                    }
                } else {

                // 2. 翻转下拉 (水平翻转 / 垂直翻转)
                ToolBubbleDropdown(
                    items = listOf(
                        ToolDropdownItemData(0, R.drawable.ic_flip_h, stringResource(R.string.transform_flip_h)),
                        ToolDropdownItemData(1, R.drawable.ic_flip_v, stringResource(R.string.transform_flip_v)),
                    ),
                    selected = null,
                    labelOverride = stringResource(R.string.transform_flip),
                    iconOverride = R.drawable.ic_flip_h,
                    onSelect = { option ->
                        if (option == 0) {
                            tfState.scaleX *= -1f
                            val c = tfState.bounds.center + androidx.compose.ui.geometry.Offset(tfState.tx, tfState.ty)
                            tfState.quadCorners = tfState.quadCorners.map {
                                it.copy(x = c.x - (it.x - c.x))
                            }
                            tfState.meshPoints = tfState.meshPoints.map {
                                it.copy(x = c.x - (it.x - c.x))
                            }
                        } else {
                            tfState.scaleY *= -1f
                            val c = tfState.bounds.center + androidx.compose.ui.geometry.Offset(tfState.tx, tfState.ty)
                            tfState.quadCorners = tfState.quadCorners.map {
                                it.copy(y = c.y - (it.y - c.y))
                            }
                            tfState.meshPoints = tfState.meshPoints.map {
                                it.copy(y = c.y - (it.y - c.y))
                            }
                        }
                    },
                )

                // 3. 旋转下拉 (顺时针 / 逆时针 / 180度)
                ToolBubbleDropdown(
                    items = listOf(
                        ToolDropdownItemData(0, R.drawable.ic_rotate_cw, stringResource(R.string.transform_rotate_cw)),
                        ToolDropdownItemData(1, R.drawable.ic_rotate_ccw, stringResource(R.string.transform_rotate_ccw)),
                        ToolDropdownItemData(2, R.drawable.ic_refresh, stringResource(R.string.transform_rotate_180)),
                    ),
                    selected = null,
                    labelOverride = stringResource(R.string.transform_rotate),
                    iconOverride = R.drawable.ic_rotate_cw,
                    onSelect = { option ->
                        val delta = when (option) {
                            0 -> 90f
                            1 -> -90f
                            else -> 180f
                        }
                        var r = (tfState.rotation + delta) % 360f
                        if (r > 180f) r -= 360f
                        else if (r < -180f) r += 360f
                        tfState.rotation = r
                    },
                )

                // 4. 微调手柄开关
                PaintingTransformNudgeToggle(showDpad) { showDpad = !showDpad }

                // 5. 磁力 / 网格吸附开关
                ToolActionButton(
                    iconRes = R.drawable.ic_grid,
                    label = stringResource(R.string.transform_snap),
                    active = tfState.snapEnabled,
                    onClick = { tfState.snapEnabled = !tfState.snapEnabled },
                )
                }

                // 6. 重置所有变形
                ToolActionButton(
                    iconRes = R.drawable.ic_refresh,
                    label = stringResource(R.string.settings_shortcut_reset),
                    onClick = {
                        val b = tfState.bounds
                        tfState.reset(b)
                        onReset()
                    },
                )

                // 6. 取消
                ToolActionButton(
                    iconRes = R.drawable.ic_x,
                    label = stringResource(R.string.common_cancel),
                    danger = true,
                    onClick = onCancel,
                )

                // 7. 完成
                ToolActionButton(
                    iconRes = R.drawable.ic_check,
                    label = stringResource(R.string.common_done),
                    primary = true,
                    onClick = onCommit,
                )
            }
        }
    }
}
