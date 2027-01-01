/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.DragGripSpec
import com.reverie.paint.model.FloatingCollapseAnchorMode
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.Theme

internal const val EXTERNAL_PILL_TOUCH_WIDTH_DP = DragGripSpec.EXTERNAL_PILL_WIDTH_DP
internal const val EXTERNAL_PILL_TOUCH_HEIGHT_DP = DragGripSpec.EXTERNAL_PILL_HEIGHT_DP
internal const val EXTERNAL_PINNED_TOP_BAR_HEIGHT_DP = 23f

internal fun externalPillVisualWidthDp(panelWidthDp: Float?): Float =
    if (panelWidthDp != null && panelWidthDp > 0f) {
        (panelWidthDp * 0.26f).coerceIn(36f, 128f)
    } else {
        40f
    }

internal fun externalPillTouchWidthDp(panelWidthDp: Float?): Float {
    val visual = externalPillVisualWidthDp(panelWidthDp)
    val desired = maxOf(EXTERNAL_PILL_TOUCH_WIDTH_DP, visual + 24f)
    return if (panelWidthDp != null && panelWidthDp > 0f) {
        minOf(panelWidthDp, desired)
    } else {
        desired
    }
}

/**
 * 外置横条浮窗展开/收起切换前记录的原点与尺寸快照。
 */
internal data class FloatingPillCollapseTransition(
    val originX: Float,
    val originY: Float,
    val oldW: Float,
    val oldH: Float,
    val mode: FloatingCollapseAnchorMode = FloatingCollapseAnchorMode.TOP_CENTER,
)

/**
 * 统一浮窗把手手势：清晰区分点击、长按与拖拽，互不抢占。
 * - 位移超过 touchSlop 立即进入拖拽，不再触发点击/长按
 * - 长按触发后消费剩余事件直至抬手，不再触发点击/拖拽
 */
internal fun Modifier.floatingGripGestures(
    gestureKey: Any = Unit,
    onDragStart: () -> Unit = {},
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit = {},
    onClick: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    onPressChanged: (Boolean) -> Unit = {},
): Modifier = composed {
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestClick by rememberUpdatedState(onClick)
    val latestLongClick by rememberUpdatedState(onLongClick)
    val latestPressChanged by rememberUpdatedState(onPressChanged)

    pointerInput(gestureKey) {
        val touchSlop = viewConfiguration.touchSlop
        val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var dragging = false
            var dragEnded = false
            var pressActive = true
            latestPressChanged(true)

            fun releasePress() {
                if (pressActive) {
                    pressActive = false
                    latestPressChanged(false)
                }
            }

            try {
                var totalDelta = Offset.Zero
                var upBeforeLongPress = false

                if (latestLongClick == null) {
                    while (true) {
                        val event = awaitPointerEvent()
                        val c = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (c == null || !c.pressed) {
                            upBeforeLongPress = true
                            c?.consume()
                            break
                        }
                        val step = c.positionChange()
                        totalDelta += step
                        if (totalDelta.getDistance() > touchSlop) {
                            dragging = true
                            releasePress()
                            latestDragStart()
                            c.consume()
                            if (totalDelta != Offset.Zero) latestDrag(totalDelta)
                            break
                        }
                    }
                    if (upBeforeLongPress) {
                        releasePress()
                        latestClick()
                    }
                } else {
                    var timedOut = true
                    withTimeoutOrNull(longPressTimeoutMs) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val c = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                            if (c == null || !c.pressed) {
                                upBeforeLongPress = true
                                timedOut = false
                                c?.consume()
                                break
                            }
                            val step = c.positionChange()
                            totalDelta += step
                            if (totalDelta.getDistance() > touchSlop) {
                                dragging = true
                                timedOut = false
                                releasePress()
                                latestDragStart()
                                c.consume()
                                if (totalDelta != Offset.Zero) latestDrag(totalDelta)
                                break
                            }
                        }
                    }

                    if (upBeforeLongPress) {
                        releasePress()
                        latestClick()
                    } else if (timedOut && !dragging) {
                        releasePress()
                        latestLongClick?.invoke()
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                }

                if (dragging) {
                    while (true) {
                        val event = awaitPointerEvent()
                        val c = event.changes.firstOrNull { it.id == down.id }
                            ?: event.changes.firstOrNull()
                        if (c == null || !c.pressed) {
                            c?.consume()
                            dragEnded = true
                            latestDragEnd()
                            break
                        }
                        val delta = c.positionChange()
                        c.consume()
                        if (delta != Offset.Zero) latestDrag(delta)
                    }
                }
            } finally {
                releasePress()
                if (dragging && !dragEnded) {
                    latestDragEnd()
                }
            }
        }
    }
}

/**
 * 悬浮在面板卡片外侧正上方的极简半透明裸胶囊横条：
 * - 胶囊长度随所属面板宽度按比例伸缩，热区保持宽于视觉胶囊且高度 15dp（底部与面板间距 3dp）
 * - 采用与快捷图层面板一致的半透明图标灰、无边框、无阴影，点击收起、拖动移位、可选长按操作
 */
@Composable
internal fun ExternalFloatingPillHandle(
    onDrag: (Offset) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    panelWidthDp: Float? = null,
    touchHeightDp: Float = EXTERNAL_PILL_TOUCH_HEIGHT_DP,
    pillBottomPaddingDp: Float = 3f,
    pillAlignment: Alignment = Alignment.BottomCenter,
    gestureKey: Any = Unit,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    val colors = Theme.current
    var pressed by remember { mutableStateOf(false) }

    val pillScale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = if (Motion.currentSpeed == UiAnimationSpeed.OFF) {
            androidx.compose.animation.core.snap()
        } else {
            Motion.snapBouncy
        },
        label = "externalPillScale",
    )

    val pillWidthDp = externalPillVisualWidthDp(panelWidthDp)
    val touchWidthDp = externalPillTouchWidthDp(panelWidthDp)
    val fillColor = colors.icon.copy(alpha = if (pressed) 0.85f else 0.68f)

    Box(
        modifier = modifier
            .size(touchWidthDp.dp, touchHeightDp.dp)
            .floatingGripGestures(
                gestureKey = gestureKey,
                onDragStart = onDragStart,
                onDrag = onDrag,
                onDragEnd = onDragEnd,
                onClick = onClick,
                onLongClick = onLongClick,
                onPressChanged = { pressed = it },
            ),
        contentAlignment = pillAlignment,
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = pillBottomPaddingDp.dp)
                .graphicsLayer {
                    scaleX = pillScale
                    scaleY = pillScale
                }
                .size(pillWidthDp.dp, 4.dp)
                .background(fillColor, CircleShape),
        )
    }
}

/**
 * 固定/自由平移大面板外置顶栏：
 * - 中央为紧贴面板顶边 3dp、按宽度比例伸缩的无边框半透明拖动横条
 * - 右上方为无底色/轻圆形微图标（固定按钮与固定态关闭按钮），与横条底对齐且不占用面板内部空间
 */
@Composable
internal fun ExternalPinnedPanelTopBar(
    panelWidthDp: Float,
    isPinned: Boolean,
    onTogglePin: () -> Unit,
    onClose: () -> Unit,
    onDrag: (Offset) -> Unit,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
) {
    Box(
        modifier = modifier
            .width(panelWidthDp.dp)
            .height(EXTERNAL_PINNED_TOP_BAR_HEIGHT_DP.dp),
    ) {
        ExternalFloatingPillHandle(
            panelWidthDp = panelWidthDp,
            touchHeightDp = EXTERNAL_PINNED_TOP_BAR_HEIGHT_DP,
            pillBottomPaddingDp = 3f,
            pillAlignment = Alignment.BottomCenter,
            onDragStart = onDragStart,
            onDrag = onDrag,
            onDragEnd = onDragEnd,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FloatingPinIconButton(
                isPinned = isPinned,
                onClick = onTogglePin,
            )
            if (isPinned) {
                FloatingCloseIconButton(onClick = onClose)
            }
        }
    }
}

@Composable
private fun FloatingPinIconButton(
    isPinned: Boolean,
    onClick: () -> Unit,
) {
    val colors = Theme.current
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (isPinned) colors.accent.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(11.dp)) {
            val tint = if (isPinned) colors.accent else colors.icon.copy(alpha = 0.78f)
            val path = Path().apply {
                moveTo(size.width * 0.3f, 0f)
                lineTo(size.width * 0.7f, 0f)
                lineTo(size.width * 0.6f, size.height * 0.45f)
                lineTo(size.width * 0.85f, size.height * 0.55f)
                lineTo(size.width * 0.55f, size.height * 0.55f)
                lineTo(size.width * 0.5f, size.height)
                lineTo(size.width * 0.45f, size.height * 0.55f)
                lineTo(size.width * 0.15f, size.height * 0.55f)
                lineTo(size.width * 0.4f, size.height * 0.45f)
                close()
            }
            drawPath(path, color = tint)
        }
    }
}

@Composable
private fun FloatingCloseIconButton(
    onClick: () -> Unit,
) {
    val colors = Theme.current
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "✕",
            color = colors.icon.copy(alpha = 0.78f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
