// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.history.HistorySessionState
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSlider
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder
import kotlin.math.roundToInt

private const val UNDO_BAR_HEIGHT = 34
private const val UNDO_BAR_MAX_WIDTH = 260

/** The thumb follows the requested position while dragging, and the engine's position on release. */
@Composable
fun PaintingUndoScrubBar(
    history: HistorySessionState,
    scrubTo: (Int) -> Unit,
    onActivity: () -> Unit,
    modifier: Modifier = Modifier,
    slot: Modifier = Modifier,
    surface: Modifier = Modifier.background(RevoTheme.colors.panel),
) {
    // 拖动 scrub 的目标步数; -1 = 非拖动态
    var scrubTarget by remember(history) { mutableIntStateOf(-1) }
    // 拖动开始时的基准步数 (用于计算相对 "+X / -X" 步数); -1 = 非拖动态
    var dragStartPos by remember(history) { mutableIntStateOf(-1) }
    // 气泡测量宽 (px)
    var bubbleWidthPx by remember(history) { mutableFloatStateOf(0f) }

    LaunchedEffect(history, history.visible) {
        if (!history.visible) {
            scrubTarget = -1
            dragStartPos = -1
        }
    }

    // Don't hide the bar while a user is holding a stationary thumb.
    LaunchedEffect(history, history.visible, history.lastActivityAt, scrubTarget >= 0) {
        if (!history.visible || scrubTarget >= 0) return@LaunchedEffect
        delay(5_000L)
        history.hide()
    }

    val colors = RevoTheme.colors
    val motion = RevoTheme.motion
    val density = LocalDensity.current
    val barWidth = UNDO_BAR_MAX_WIDTH.dp
    val capsuleShape = RoundedCornerShape(50)

    // 拖动中拇指/气泡显示目标位置 (即时跟手), 非拖动显示真实 position
    val displayPos = if (scrubTarget >= 0) scrubTarget else history.position
    val displayFrac = if (history.max > 0) displayPos.toFloat() / history.max else 0f
    val currentVal = displayPos.toFloat()

    val showBubble = scrubTarget >= 0

    AnimatedVisibility(
        visible = history.visible,
        enter = fadeIn(motion.enterSpring()),
        exit = fadeOut(motion.exitTween(200)),
        modifier = modifier,
    ) {
        BoxWithConstraints {
            val effectiveBarWidth = (maxWidth - 32.dp).coerceIn(0.dp, barWidth)
            if (effectiveBarWidth < 48.dp) return@BoxWithConstraints
            val a11yDesc = stringResource(Res.string.undo_bar_a11y)

            // 拖动中的目标步数药丸气泡 (画在胶囊上方)
            AnimatedVisibility(
                visible = showBubble,
                enter = fadeIn(motion.exitTween(150)) + scaleIn(
                    motion.enterSpring(),
                    initialScale = 0.85f,
                ),
                exit = fadeOut(motion.exitTween(120)) + scaleOut(
                    motion.exitTween(120),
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
                    delta < 0 -> pluralStringResource(Res.plurals.undo_bar_bubble_undo, -delta, -delta)
                    delta > 0 -> pluralStringResource(Res.plurals.undo_bar_bubble_redo, delta, delta)
                    else -> stringResource(Res.string.undo_bar_bubble_current)
                }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(bubbleLeftPx.roundToInt(), bubbleTopPx.roundToInt()) }
                        .onSizeChanged { bubbleWidthPx = it.width.toFloat() }
                        .clip(RoundedCornerShape(RevoTheme.corners.lg))
                        .background(colors.accent)
                        .defaultMinSize(minWidth = 48.dp)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = bubbleText,
                        color = colors.onAccent,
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
                    .then(slot)
                    .clip(capsuleShape)
                    .then(surface)
                    .glassBorder(capsuleShape)
                    .semantics(mergeDescendants = true) { contentDescription = a11yDesc },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val positionA11y = stringResource(
                    Res.string.undo_bar_position_a11y, history.position, history.max
                )
                val maxVal = history.max.toFloat().coerceAtLeast(1f)

                RevoSlider(
                    value = currentVal.coerceIn(0f, maxVal),
                    onValueChange = { newVal ->
                        if (dragStartPos < 0) {
                            dragStartPos = history.position
                        }
                        val t = newVal.roundToInt().coerceIn(0, history.max)
                        scrubTarget = t
                        scrubTo(t)
                    },
                    onValueChangeFinished = {
                        scrubTarget = -1
                        dragStartPos = -1
                        onActivity()
                    },
                    valueRange = 0f..maxVal,
                    enabled = history.visible,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .semantics { contentDescription = positionA11y }.height(UNDO_BAR_HEIGHT.dp),
                )
            }
        }
    }
}
