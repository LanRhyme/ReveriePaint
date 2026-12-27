/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import com.reverie.paint.studio.LayerAttributeChip
import com.reverie.paint.studio.LayerRowPressGate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.reverie.paint.ui.theme.Morandi

/**
 * 图层行内的小控件 (参考 Mangar 图层面板的行内交互):
 *
 * - [LayerOpacityChip]: 行内"不透明度"药丸, 横向拖动直接调值, 不必进详情页;
 * - [LayerBlendModeChip]: 行内"混合模式"标签, 点一下直达混合模式选择页;
 * - [LayerDragHandle]: 行尾拖拽手柄, 按下即可拖动排序 (免去长按 300ms 的等待)。
 *
 * 两个药丸都要和行本身的手势 (轻点选中 / 长按拖动 / 左右滑) 共存, 共存约定:
 * 1. 子控件在触摸链里先于行收到事件 (Compose Main pass 由内向外), 认领手势时
 *    消费位移事件, 行看到 `isConsumed` 就放弃本次判定 (见 LayerRow.Phase 1);
 * 2. 纵向位移一律让渡给列表滚动 —— 行内只认领"横向占优"的拖动;
 * 3. 手指落在子控件上时置位 [LayerRowPressGate.pressedInside], 行长按拖动检查
 *    这个标记: 否则按住药丸再拖动会被当成"长按拖动图层"。
 */

/** 行尾拖拽手柄宽度 (dp); 和面板宽度一起决定名称列的可用宽度 */
internal const val LAYER_DRAG_HANDLE_WIDTH_DP = 22

/**
 * 行内"混合模式"标签: 点一下直接进混合模式选择页 (原来要点两次再进子页)。
 *
 * 不做拖动切换: 换混合模式没有预览接口, 逐帧 setLayerBlendMode 会走节点级重合成;
 * 想快速试模式请进选择页点选。只有带直达入口的行 (非背景/蒙版/分格组) 会用它。
 */
@Composable
internal fun LayerBlendModeChip(
    text: String,
    contentDescription: String,
    modified: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LayerAttributeChip(text, contentDescription, modified, onClick, modifier)
}

/**
 * 行尾拖拽手柄: 按下后位移超过 touch slop 立即开始拖动 (行内长按拖动要等 300ms),
 * 拖动过程中消费全部位移, 行与列表都不再参与判定。
 */
@Composable
internal fun LayerDragHandle(
    onDragStart: (Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pressGate: LayerRowPressGate? = null,
) {
    val haptic = LocalHapticFeedback.current
    val viewConfiguration = LocalViewConfiguration.current
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragMove by rememberUpdatedState(onDragMove)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    var active by remember { mutableStateOf(false) }
    var handleRootLeft by remember { mutableFloatStateOf(0f) }
    var handleRootTop by remember { mutableFloatStateOf(0f) }
    val gripColor = when {
        active -> Morandi.accent
        enabled -> Morandi.subText.copy(alpha = 0.55f)
        else -> Morandi.subText.copy(alpha = 0.28f)
    }
    Box(
        modifier =
            modifier
                .width(LAYER_DRAG_HANDLE_WIDTH_DP.dp)
                .fillMaxHeight()
                .onGloballyPositioned { coords ->
                    val b = coords.boundsInRoot()
                    handleRootLeft = b.left
                    handleRootTop = b.top
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        pressGate?.pressedInside = true
                        var dragging = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.changedToUpIgnoreConsumed()) break
                                if (!dragging) {
                                    if ((change.position - down.position).getDistance() <= touchSlop) continue
                                    dragging = true
                                    active = true
                                    change.consume()
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentOnDragStart(Offset(handleRootLeft + down.position.x, handleRootTop + down.position.y))
                                }
                                change.consume()
                                currentOnDragMove(Offset(handleRootLeft + change.position.x, handleRootTop + change.position.y))
                            }
                        } finally {
                            pressGate?.pressedInside = false
                            if (dragging) {
                                active = false
                                currentOnDragEnd()
                            }
                        }
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(width = 10.dp, height = 12.dp)) {
            val lineWidth = 1.4.dp.toPx()
            val step = size.height / 3f
            for (row in 0..2) {
                val y = step * row + step / 2f
                drawLine(
                    color = gripColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = lineWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** 拖拽跟随卡片上的手柄: 只画形状, 不接手势 (卡片就在手指下方) */
@Composable
internal fun LayerDragHandleVisual(modifier: Modifier = Modifier) {
    val color: Color = Morandi.subText.copy(alpha = 0.55f)
    Box(
        modifier = modifier.width(LAYER_DRAG_HANDLE_WIDTH_DP.dp).fillMaxHeight(),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(width = 10.dp, height = 12.dp)) {
            val lineWidth = 1.4.dp.toPx()
            val step = size.height / 3f
            for (row in 0..2) {
                val y = step * row + step / 2f
                drawLine(
                    color = color,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = lineWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}
