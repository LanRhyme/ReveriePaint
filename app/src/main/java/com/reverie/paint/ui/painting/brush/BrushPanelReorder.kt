// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 拖动排序专属手势修饰符:
 * 1. 轻点抬起 -> [onTap]
 * 2. 滑动且未长按 -> 放行正常列表滚动
 * 3. 长按未拖动抬起 -> [onLongPressOnly] (弹出原有操作菜单)
 * 4. 长按并拖动 -> [onDragStart] / [onDrag] / [onDragEnd] (拖拽重排)
 */
internal fun Modifier.reorderDragGesture(
    key: Any?,
    enabled: Boolean = true,
    interaction: MutableInteractionSource? = null,
    onTap: () -> Unit,
    onLongPressOnly: () -> Unit,
    onDragStart: (Offset) -> Unit,
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
): Modifier = composed {
    if (!enabled) return@composed this

    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnLongPressOnly by rememberUpdatedState(onLongPressOnly)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)

    this.semantics {
        onClick { currentOnTap(); true }
        onLongClick { currentOnLongPressOnly(); true }
    }.pointerInput(key) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed) return@awaitEachGesture
            val press = interaction?.let { source ->
                PressInteraction.Press(down.position).also { source.tryEmit(it) }
            }
            var tapped = false
            var isDragging = false
            var endDispatched = false
            val touchSlop = viewConfiguration.touchSlop
            val startPos = down.position
            var totalMoveDist = 0f

            try {
                // 1. 等待长按超时
                val longPressResult = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull "cancel"
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) {
                            return@withTimeoutOrNull "cancel"
                        }
                        if (!change.pressed) {
                            // 在长按超时前抬起 -> 普通点击
                            tapped = true
                            currentOnTap()
                            return@withTimeoutOrNull "tap"
                        }
                        if ((change.position - startPos).getDistance() > touchSlop) {
                            // 超时前移动 -> 滚动列表
                            return@withTimeoutOrNull "scroll"
                        }
                    }
                }

                if (longPressResult == null) {
                    // 长按触发
                    isDragging = true
                    down.consume()
                    currentOnDragStart(down.position)

                    // 2. 拖拽循环
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        // 系统取消时 Compose 发送已消费的抬起事件，只撤销本次预览。
                        if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        if (change.pressed) {
                            val dragAmount = change.positionChange()
                            change.consume()
                            totalMoveDist += dragAmount.getDistance()
                            currentOnDrag(change, dragAmount)
                        } else {
                            change.consume()
                            endDispatched = true
                            if (totalMoveDist < touchSlop) {
                                currentOnDragCancel()
                                currentOnLongPressOnly()
                            } else {
                                currentOnDragEnd()
                            }
                            break
                        }
                    }
                }
            } finally {
                if (press != null) {
                    interaction.tryEmit(if (tapped) PressInteraction.Release(press) else PressInteraction.Cancel(press))
                }
                if (isDragging && !endDispatched) {
                    currentOnDragCancel()
                }
            }
        }
    }
}
