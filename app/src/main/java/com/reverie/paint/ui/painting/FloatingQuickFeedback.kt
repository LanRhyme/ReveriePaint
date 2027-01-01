// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import kotlinx.coroutines.delay
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/** 快捷操作和笔刷各自持有一个提示。重复点按只刷新停留时间，退出期间仍可绘制最后一次内容。 */
@Stable
internal class QuickFeedback {
    var label by mutableStateOf("")
        private set
    var icon by mutableIntStateOf(0)
        private set
    var visible by mutableStateOf(false)
        private set
    var revision by mutableLongStateOf(0L)
        private set

    fun show(text: String, iconRes: Int) {
        label = text
        icon = iconRes
        visible = true
        revision++
    }

    fun dismiss() {
        visible = false
    }
}

@Composable
internal fun rememberQuickFeedback(timeoutMillis: Long): QuickFeedback {
    val feedback = remember { QuickFeedback() }
    LaunchedEffect(feedback.revision, timeoutMillis) {
        if (!feedback.visible) return@LaunchedEffect
        delay(timeoutMillis)
        feedback.dismiss()
    }
    return feedback
}

/** 返回相对于浮窗的逻辑坐标。竖栏优先放在较宽一侧，长标签放不下时改放到上方或下方。 */
internal fun quickFeedbackOffset(
    host: IntSize,
    origin: IntOffset,
    window: IntSize,
    bubble: IntSize,
    vertical: Boolean,
    spacing: Int,
    preferBelowUntil: Int = 0,
): IntOffset {
    if (host.width <= 0 || host.height <= 0 || bubble.width <= 0 || bubble.height <= 0) return IntOffset.Zero
    val gap = spacing.coerceAtLeast(0)
    val left = origin.x
    val right = host.width - origin.x - window.width
    val top = origin.y
    val bottom = host.height - origin.y - window.height
    val roomBeside = maxOf(left, right) >= bubble.width + 2 * gap
    val roomAbove = top >= bubble.height + 2 * gap
    val roomBelow = bottom >= bubble.height + 2 * gap
    val beside = roomBeside && (vertical || !roomAbove && !roomBelow)
    val x = if (beside) {
        if (right >= left) window.width + gap else -bubble.width - gap
    } else (window.width - bubble.width) / 2
    val y = when {
        beside -> (window.height - bubble.height) / 2
        roomBelow && top < preferBelowUntil -> window.height + gap
        roomAbove || top >= bottom -> -bubble.height - gap
        else -> window.height + gap
    }
    fun clamp(start: Int, offset: Int, limit: Int): Int {
        val end = limit.coerceAtLeast(0)
        val inset = minOf(gap, end / 2)
        return (start + offset).coerceIn(inset, end - inset) - start
    }
    return IntOffset(
        clamp(origin.x, x, host.width - bubble.width),
        clamp(origin.y, y, host.height - bubble.height),
    )
}

/** 气泡与浮窗共享偏移，不参与浮窗尺寸、抓握区和吸附计算。 */
@Composable
internal fun BoxScope.FloatingQuickFeedback(
    feedback: QuickFeedback,
    vertical: Boolean,
    host: DpSize,
    spacing: Dp,
    fontSize: TextUnit,
    origin: () -> IntOffset,
) {
    Box(
        // Box 先测量浮窗，再用同一帧的尺寸测量这个覆盖层，避免读到上次 onSizeChanged 的结果。
        Modifier.matchParentSize().layout { measurable, constraints ->
            val window = IntSize(constraints.minWidth, constraints.minHeight)
            val width = host.width.roundToPx()
            val height = host.height.roundToPx()
            val gap = spacing.roundToPx()
            // 保留顶部工具栏和缩放提示的避让区。另一个方向放不下时仍按实测空间回退。
            val topClearance = 90.dp.roundToPx()
            val label = measurable.measure(
                constraints.copy(
                    minWidth = 0, maxWidth = (width - 2 * gap).coerceAtLeast(0),
                    minHeight = 0, maxHeight = (height - 2 * gap).coerceAtLeast(0),
                ),
            )
            layout(window.width, window.height) {
                if (label.width > 0 && label.height > 0) {
                    val offset = quickFeedbackOffset(
                        IntSize(width, height), origin(), window, IntSize(label.width, label.height), vertical, gap,
                        preferBelowUntil = topClearance,
                    )
                    label.placeRelative(offset.x, offset.y)
                }
            }
        },
    ) {
        AnimatedVisibility(
            visible = feedback.visible,
            enter = Motion.popupEnterTransition(TransformOrigin.Center),
            exit = Motion.popupExitTransition(TransformOrigin.Center),
        ) {
            val shape = PaintCornerShape(RevoTheme.corners.sm)
            Row(
                modifier = Modifier.clip(shape).background(Morandi.panelHi.copy(alpha = .96f))
                    .glassBorder(shape).padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RevoSwap(feedback.icon, distance = 3.dp, contentAlignment = Alignment.Center) { icon ->
                    if (icon != 0) Icon(painterResource(icon), null, Modifier.size(13.dp), tint = Morandi.accent)
                }
                RevoSwap(feedback.label, distance = 4.dp) { label ->
                    Text(
                        label, color = Morandi.text, fontSize = fontSize, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
