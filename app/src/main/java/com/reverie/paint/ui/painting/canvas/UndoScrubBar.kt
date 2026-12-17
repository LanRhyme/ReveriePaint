/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.canvas

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.ui.components.ReSlider
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Theme
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.glassBorder
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import androidx.compose.ui.res.pluralStringResource

/** 空闲自动隐藏时长: 这段时间内无任何撤销/重做/拖动交互则淡出 */
private const val UNDO_BAR_IDLE_HIDE_MS = 5000L

/** canShowUndoBar 周期复查间隔: isInteracting 等触摸状态非 Compose 状态, 只能轮询 */
private const val UNDO_BAR_GUARD_POLL_MS = 250L

/** 紧凑胶囊高度 (dp) */
private const val UNDO_BAR_HEIGHT = 34

/** 紧凑胶囊最大宽度 (dp) */
private const val UNDO_BAR_MAX_WIDTH = 260

/**
 * 撤回条紧凑浮动滑杆 (Undo History scrub bar):
 * 紧凑毛玻璃胶囊, 使用统一 ReSlider 控件。
 * 满刻度 = 可撤销+可重做总深度, 拇指位置 = 还可撤销步数。
 *
 * 视觉与交互:
 * - 紧凑尺寸: 高度 34dp, 宽度 260dp, 居中贴合底部;
 * - 统一滑块: ReSlider 融入莫兰迪强调色与自适应弹簧动效;
 * - 相对步数药丸气泡: 交互时在上方弹性浮现, 实时显示 "-X 步" / "+X 步" / "当前";
 * - 显隐联动与防误触: 5 秒空闲淡出, 报备 UiPanelSlot.UNDO_SCRUB_BAR 防落笔穿透。
 */
@Composable
fun UndoScrubBar(
    vm: PaintViewModel,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) {
    if (!vm.undoBarEnabled) return

    val history = vm.historySession

    // 展开 -> 隐藏: 空闲 5 秒自动淡出 (拖动中 scrubTo 会持续刷新活跃时间戳, 计时不会在拖动中途触发)
    LaunchedEffect(history, history.visible, history.lastActivityAt) {
        if (!history.visible) return@LaunchedEffect
        delay(UNDO_BAR_IDLE_HIDE_MS)
        vm.hideUndoBar()
    }

    // canShowUndoBar() 变 false 时立即隐藏。isInteracting/isTransformActive 是
    // 普通字段 (非 Compose 状态), 无重组信号, 周期轮询兜底 (笔画/变换期间隐藏)
    LaunchedEffect(history, history.visible) {
        if (!history.visible) return@LaunchedEffect
        while (true) {
            delay(UNDO_BAR_GUARD_POLL_MS)
            if (!vm.canShowUndoBar()) {
                vm.hideUndoBar()
                break
            }
        }
    }

    // —— 滑块交互与气泡状态 ——
    var isScrubbing by remember(history) { mutableStateOf(false) }

    // 拖动 scrub 的目标步数; -1 = 非拖动态
    var scrubTarget by remember(history) { mutableIntStateOf(-1) }
    // 拖动开始时的基准步数 (用于计算相对 "+X / -X" 步数); -1 = 非拖动态
    var dragStartPos by remember(history) { mutableIntStateOf(-1) }
    // 气泡测量宽 (px)
    var bubbleWidthPx by remember(history) { mutableFloatStateOf(0f) }

    LaunchedEffect(history, history.visible) {
        if (!history.visible) {
            isScrubbing = false
            scrubTarget = -1
            dragStartPos = -1
        }
    }

    val density = LocalDensity.current
    val barWidth = UNDO_BAR_MAX_WIDTH.dp
    val capsuleShape = Theme.cornerShape((UNDO_BAR_HEIGHT / 2).dp)

    // 拖动中拇指/气泡显示目标位置 (即时跟手), 非拖动显示真实 position
    val displayPos = if (scrubTarget >= 0) scrubTarget else history.position
    val displayFrac = if (history.max > 0) displayPos.toFloat() / history.max else 0f
    val currentVal = displayPos.toFloat()

    val showBubble = isScrubbing || scrubTarget >= 0

    AnimatedVisibility(
        visible = history.visible,
        enter = fadeIn(Motion.enterSpring()),
        exit = fadeOut(Motion.exitTween(200)),
        modifier = modifier,
    ) {
        BoxWithConstraints {
            val effectiveBarWidth = (maxWidth - 32.dp).coerceAtMost(barWidth)
            val a11yDesc = stringResource(R.string.undo_bar_a11y)

            // 拖动中的目标步数药丸气泡 (画在胶囊上方)
            AnimatedVisibility(
                visible = showBubble,
                enter = fadeIn(Motion.exitTween(150)) + scaleIn(
                    Motion.enterSpring(),
                    initialScale = 0.85f,
                ),
                exit = fadeOut(Motion.exitTween(120)) + scaleOut(
                    Motion.exitTween(120),
                    targetScale = 0.85f,
                ),
            ) {
                val padDp = 14.dp
                val bubbleCenterDp = padDp + (effectiveBarWidth - padDp * 2) * displayFrac
                val bubbleCenterPx = with(density) { bubbleCenterDp.toPx() }
                val effectiveBarWidthPx = with(density) { effectiveBarWidth.toPx() }
                val bubbleLeftPx = (bubbleCenterPx - bubbleWidthPx / 2f)
                    .coerceIn(0f, maxOf(0f, effectiveBarWidthPx - bubbleWidthPx))
                val bubbleTopPx = with(density) { (-32).dp.toPx() }

                val basePos = if (dragStartPos >= 0) dragStartPos else history.position
                val delta = displayPos - basePos
                val bubbleText = when {
                    delta < 0 -> pluralStringResource(R.plurals.undo_bar_bubble_undo, -delta, -delta)
                    delta > 0 -> pluralStringResource(R.plurals.undo_bar_bubble_redo, delta, delta)
                    else -> stringResource(R.string.undo_bar_bubble_current)
                }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(bubbleLeftPx.roundToInt(), bubbleTopPx.roundToInt()) }
                        .onSizeChanged { bubbleWidthPx = it.width.toFloat() }
                        .clip(Theme.cornerShape(12.dp))
                        .background(Morandi.accent)
                        .defaultMinSize(minWidth = 48.dp)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = bubbleText,
                        color = Morandi.onAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Row(
                modifier = Modifier
                    .width(effectiveBarWidth)
                    .height(UNDO_BAR_HEIGHT.dp)
                    .reportUiSlot(vm, UiPanelSlot.UNDO_SCRUB_BAR)
                    .clip(capsuleShape)
                    .then(
                        if (vm.blurBackground && hazeState != null) {
                            Modifier.hazeEffect(
                                state = hazeState,
                                style = Glass.popupStyle(vm.popupPanelOpacity),
                            )
                        } else {
                            Modifier.background(Morandi.panel.copy(alpha = vm.popupPanelOpacity))
                        }
                    )
                    .glassBorder(capsuleShape)
                    .semantics(mergeDescendants = true) { contentDescription = a11yDesc },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val positionA11y = stringResource(
                    R.string.undo_bar_position_a11y, history.position, history.max
                )
                val maxVal = history.max.toFloat().coerceAtLeast(1f)

                ReSlider(
                    value = currentVal.coerceIn(0f, maxVal),
                    onValue = { newVal ->
                        if (dragStartPos < 0) {
                            dragStartPos = history.position
                        }
                        isScrubbing = true
                        val t = newVal.roundToInt().coerceIn(0, history.max)
                        scrubTarget = t
                        vm.scrubTo(t)
                    },
                    onRelease = {
                        isScrubbing = false
                        scrubTarget = -1
                        dragStartPos = -1
                        vm.onUndoBarActivity()
                    },
                    valueRange = 0f..maxVal,
                    height = UNDO_BAR_HEIGHT,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { contentDescription = positionA11y },
                )
            }
        }
    }
}
