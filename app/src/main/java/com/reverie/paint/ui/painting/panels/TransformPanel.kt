/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.PaintingPuppetTools
import com.reverie.paint.model.InfiniteTileWindow
import com.reverie.paint.studio.PaintingTransformActionRow
import com.reverie.paint.studio.PaintingTransformHint
import com.reverie.paint.studio.PaintingTransformValues
import com.reverie.paint.studio.TransformValue
import com.reverie.paint.studio.normalizeTransformAngle
import com.reverie.paint.ui.components.PaintInputDialog
import com.reverie.paint.studio.PaintingTransformNudge
import com.reverie.paint.studio.PaintingTransformTools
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
    var showValues by remember { mutableStateOf(false) }
    if (showValues && tfState.active && tfState.hasFrame) {
        val close = { showValues = false }
        PaintInputDialog(close, maxWidth = 360.dp, scrollable = true) {
            PaintingTransformValues(
                tfState.pose, tfState.mode == TransformMode.STANDARD, InfiniteTileWindow.LIMIT.toFloat(), close,
            ) { draft, locked ->
                tfState.editPose { draft }
                tfState.switchMode(if (locked) TransformMode.STANDARD else TransformMode.FREE)
                close()
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PaintingTransformHint(tfState.operation, tfState.centered)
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
            PaintingTransformActionRow(
                onReset = {
                    tfState.reset(tfState.bounds)
                    onReset()
                },
                onCancel = onCancel,
                onApply = onCommit,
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
                            tfState.switchMode(modeVal)
                            if (tfState.hasFrame) vm.prepareTransformShortcuts()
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

                if (tfState.hasFrame) {
                    ToolActionButton(
                        iconRes = R.drawable.ic_sliders,
                        label = stringResource(R.string.transform_values),
                        onClick = { showValues = true },
                    )
                }
                if (tfState.mode == TransformMode.PUPPET) {
                    val selIdx = tfState.selectedPuppetPin
                    PaintingPuppetTools(
                        tfState.puppetShowMesh, tfState.puppetDensity, selIdx in tfState.puppetPins.indices,
                        onToggleMesh = { tfState.puppetShowMesh = !tfState.puppetShowMesh },
                        onDensity = { density ->
                            if (tfState.puppetDensity != density) {
                                tfState.puppetDensity = density
                                if (vm.transformSession.previewBitmap != null) {
                                    vm.buildPuppetWarpMesh(tfState, density = density)
                                }
                            }
                        },
                        onDepth = { delta ->
                            val prev = tfState.puppetPins
                            val pin = prev.getOrNull(selIdx) ?: return@PaintingPuppetTools
                            tfState.puppetPins = prev.toMutableList().apply {
                                this[selIdx] = pin.copy(depth = (pin.depth + delta).coerceIn(-10, 10))
                            }
                            tfState.pushPuppetPinSnapshot(prev, selIdx)
                            vm.solvePuppetWarp(tfState)
                        },
                        onDelete = {
                            val prev = tfState.puppetPins
                            if (selIdx !in prev.indices) return@PaintingPuppetTools
                            tfState.puppetPins = prev.toMutableList().apply { removeAt(selIdx) }
                            tfState.selectedPuppetPin = -1
                            tfState.pushPuppetPinSnapshot(prev, selIdx)
                            vm.solvePuppetWarp(tfState)
                        },
                    )
                } else {
                    PaintingTransformTools(
                        showNudge = showDpad,
                        snap = tfState.snapEnabled,
                        onFlip = { horizontal ->
                            if (tfState.hasFrame) {
                                tfState.editPose { it.flipped(horizontal) }
                            } else if (horizontal) {
                                tfState.scaleX *= -1f
                                val c = tfState.bounds.center + Offset(tfState.tx, tfState.ty)
                                tfState.quadCorners = tfState.quadCorners.map {
                                    it.copy(x = c.x - (it.x - c.x))
                                }
                                tfState.meshPoints = tfState.meshPoints.map {
                                    it.copy(x = c.x - (it.x - c.x))
                                }
                            } else {
                                tfState.scaleY *= -1f
                                val c = tfState.bounds.center + Offset(tfState.tx, tfState.ty)
                                tfState.quadCorners = tfState.quadCorners.map {
                                    it.copy(y = c.y - (it.y - c.y))
                                }
                                tfState.meshPoints = tfState.meshPoints.map {
                                    it.copy(y = c.y - (it.y - c.y))
                                }
                            }
                        },
                        onRotate = { delta ->
                            if (tfState.hasFrame) {
                                tfState.setValue(TransformValue.ROTATION, tfState.rotation + delta)
                            } else {
                                tfState.rotation = normalizeTransformAngle(tfState.rotation + delta)
                            }
                        },
                        onToggleNudge = { showDpad = !showDpad },
                        onToggleSnap = { tfState.snapEnabled = !tfState.snapEnabled },
                    )
                }
            }
        }
    }
}
