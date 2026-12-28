// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.layerOpacityScrubPercent
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import kotlin.math.abs

/**
 * 行内控件按下标记。
 *
 * 只由手势协程在主线程读写, 不需要 Compose 快照状态 (置位不应触发重组)。
 */
class LayerRowPressGate {
    var pressedInside: Boolean = false
}

/** 行内不透明度药丸的手势钩子; null = 只显示数值 (拖拽跟随卡片等不接手势的宿主) */
class LayerOpacityScrub(
    val onChange: (Int) -> Unit,
    /** 松手: (起手百分比, 终值百分比) —— 起手值用于把撤销旧值修回拖动前, 见层内实现 */
    val onEnd: (startPercent: Int, endPercent: Int) -> Unit,
    val onCancel: (() -> Unit)? = null,
)

/** 走满 0%~100% 需要的横向距离: 200dp 约等于每 2dp 一个百分点, 与详情页滑杆手感接近 */
private const val OPACITY_SCRUB_RANGE_DP = 200

/**
 * 行内不透明度药丸。
 *
 * 拖动中数值只在本地显示, 松手才提交一步撤销 (与详情页滑杆同一套语义);
 * [onChange] 由行按引擎负载节流后转发, 这里不做节流。
 */
@Composable
fun LayerOpacityChip(
    percent: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
    scrub: LayerOpacityScrub? = null,
    pressGate: LayerRowPressGate? = null,
    livePreview: Boolean = true,
) {
    val haptic = LocalHapticFeedback.current
    val viewConfiguration = LocalViewConfiguration.current
    val density = LocalDensity.current
    val currentPercent by rememberUpdatedState(percent)
    // 本地显示值: 拖动预览期间引擎镜像还没回读, 不能直接显示 percent
    var display by remember { mutableIntStateOf(percent) }
    var scrubbing by remember { mutableStateOf(false) }
    // 外部改动 (撤销/详情页滑杆) 时跟随; 拖动中与刚落手未回读时以本地值为准,
    // 避免"松手闪回旧值"的抖动
    LaunchedEffect(percent) {
        if (!scrubbing && percent != display) display = percent
    }

    val shown = if (livePreview) display else percent
    val shape = RevoSmoothCornerShape(RevoTheme.corners.xs)
    val colors = RevoTheme.colors
    val background = when {
        scrubbing -> colors.accent.copy(alpha = 0.28f)
        shown < 100 -> colors.accent.copy(alpha = 0.12f)
        else -> colors.panelHi.copy(alpha = 0.55f)
    }
    val textColor = when {
        scrubbing -> colors.accent
        shown < 100 -> colors.accent
        else -> colors.subText
    }
    // 水位填充 (Mangar 的 ControlValueLevel): 药丸底部按数值高度填充 + 一条水线,
    // 不用读数字就能看出"这层被调淡了"。两端不画水线, 免得看起来像描边。
    val levelColor = when {
        scrubbing -> colors.accent.copy(alpha = 0.26f)
        shown < 100 -> colors.accent.copy(alpha = 0.14f)
        else -> colors.subText.copy(alpha = 0.12f)
    }
    val waterlineColor = if (scrubbing) colors.accent.copy(alpha = 0.75f) else colors.subText.copy(alpha = 0.35f)

    Box(
        modifier =
            modifier
                .clip(shape)
                .background(background)
                .drawBehind {
                    val fraction = (shown / 100f).coerceIn(0f, 1f)
                    if (fraction <= 0f) return@drawBehind
                    val levelHeight = size.height * fraction
                    drawRect(
                        color = levelColor,
                        topLeft = Offset(0f, size.height - levelHeight),
                        size = Size(size.width, levelHeight),
                    )
                    if (fraction < 1f) {
                        val y = (size.height - levelHeight).coerceIn(0f, size.height)
                        drawLine(
                            color = waterlineColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                }
                .semantics { this.contentDescription = "$contentDescription $shown%" }
                .then(
                    if (scrub == null) {
                        Modifier
                    } else {
                        Modifier.pointerInput(scrub) {
                            val rangePx = with(density) { OPACITY_SCRUB_RANGE_DP.dp.toPx() }
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                pressGate?.pressedInside = true
                                var claimed = false
                                var released = false
                                var startPercent = if (livePreview) display else currentPercent
                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (scrub.onCancel != null && (change.isConsumed || event.changes.size != 1)) break
                                        if (change.changedToUpIgnoreConsumed()) {
                                            released = true
                                            break
                                        }
                                        val dx = change.position.x - down.position.x
                                        val dy = change.position.y - down.position.y
                                        if (!claimed) {
                                            // 纵向占优 = 用户想滚列表, 主动放手
                                            if (abs(dx) > touchSlop && abs(dx) >= abs(dy)) {
                                                claimed = true
                                                startPercent = if (livePreview) display else currentPercent
                                                display = startPercent
                                                scrubbing = true
                                                haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
                                            } else {
                                                continue
                                            }
                                        }
                                        change.consume()
                                        // 认领的这一帧就开始跟手, 不用等下一次移动
                                        val next = layerOpacityScrubPercent(startPercent, dx, rangePx)
                                        if (next != display) {
                                            display = next
                                            scrub.onChange(next)
                                        }
                                    }
                                } finally {
                                    pressGate?.pressedInside = false
                                    if (claimed) {
                                        scrubbing = false
                                        if (released || scrub.onCancel == null) scrub.onEnd(startPercent, display)
                                        else scrub.onCancel.invoke()
                                    }
                                }
                            }
                        }
                    },
                )
                .defaultMinSize(minWidth = 34.dp, minHeight = 18.dp)
                .padding(horizontal = 4.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "$shown%",
            color = textColor,
            fontSize = 10.sp, lineHeight = 14.sp,
            fontWeight = if (shown < 100) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            textAlign = TextAlign.Center,
        )
    }
}
