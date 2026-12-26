/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.areAnyPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import com.reverie.paint.core.PaintViewModel
import kotlinx.coroutines.delay

/** 仅观察鼠标停留，不消费触摸、笔悬停或工具栏滚动手势。 */
@Composable
internal fun ToolRailAnchor(
    label: String,
    modifier: Modifier,
    vm: PaintViewModel,
    horizontal: Boolean,
    onHoverHint: () -> Unit,
    onSelectedHintClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val focused = LocalWindowInfo.current.isWindowFocused
    var hovering by remember(label, focused) { mutableStateOf(false) }
    var showHover by remember(hovering) { mutableStateOf(false) }
    if (hovering && onSelectedHintClick == null) {
        LaunchedEffect(label) {
            delay(450)
            onHoverHint()
            showHover = true
        }
    }

    Box(
        modifier = modifier.pointerInput(label, focused) {
            if (!focused) return@pointerInput
            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        hovering = (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) &&
                            !event.buttons.areAnyPressed &&
                            event.changes.any { it.type == PointerType.Mouse && !it.pressed }
                    }
                }
            } finally {
                hovering = false
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        content()
        ToolRailHint(
            visible = showHover || onSelectedHintClick != null,
            text = label,
            horizontal = horizontal,
            leftHand = vm.leftHandMode,
            opacity = vm.popupPanelOpacity,
            onClick = onSelectedHintClick,
        )
    }
}
