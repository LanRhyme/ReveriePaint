// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoTheme

/** 试笔条只记录位置和原始压力。追加点只触发绘制，不重组整张参数卡。 */
internal class PressureTrace {
    private var samples = FloatArray(3 * 128)
    var size by mutableIntStateOf(0)
        private set

    fun append(point: Offset, pressure: Float) {
        if (!point.isFinite) return
        val offset = size * 3
        if (offset == samples.size) samples = samples.copyOf(samples.size * 2)
        samples[offset] = point.x
        samples[offset + 1] = point.y
        samples[offset + 2] = if (pressure.isFinite() && pressure > 0f) pressure else .5f
        size++
    }

    fun point(i: Int) = Offset(samples[3 * i], samples[3 * i + 1])
    fun pressure(i: Int) = samples[3 * i + 2]
}

/** 编辑预设时重映射已画的压力样本。取消当前手势不影响之前完成的笔画。 */
@Composable
internal fun DynamicTestStrokeCanvas(config: DynamicOptionConfig, modifier: Modifier = Modifier) {
    val colors = RevoTheme.colors
    val strokes = remember { mutableStateListOf<PressureTrace>() }
    Box(modifier.clip(PaintCornerShape(RevoTheme.corners.sm)).background(colors.panelHi)) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val stroke = PressureTrace()
                    stroke.append(down.position, down.pressure)
                    strokes.add(stroke)
                    var completed = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            change.consume()
                            if (!change.pressed) {
                                completed = stroke.size > 0
                                break
                            }
                            stroke.append(change.position, change.pressure)
                        }
                    } finally {
                        if (!completed) strokes.remove(stroke)
                    }
                }
            },
        ) {
            val thin = 1.5.dp.toPx()
            val range = 14.dp.toPx()
            for (index in strokes.indices) {
                val stroke = strokes[index]
                val count = stroke.size
                if (count == 1) {
                    val r = 2.dp.toPx() + config.evaluate(stroke.pressure(0)) * 8.dp.toPx()
                    drawCircle(colors.text, radius = r, center = stroke.point(0))
                }
                for (i in 1 until count) {
                    val mapped = config.evaluate((stroke.pressure(i - 1) + stroke.pressure(i)) * .5f)
                    drawLine(colors.text, stroke.point(i - 1), stroke.point(i), thin + mapped * range, StrokeCap.Round)
                }
            }
        }
        if (strokes.isEmpty()) {
            Text(
                text = stringResource(R.string.brush_studio_curve_test_hint),
                color = colors.subText.copy(alpha = .45f), fontSize = 11.sp,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            RevoIconButton(
                description = stringResource(R.string.brush_studio_scratchpad_clear),
                onClick = { strokes.clear() },
                size = 24.dp, iconSize = 12.dp,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                    .background(colors.panel.copy(alpha = .8f), CircleShape),
            ) { tint, size ->
                Icon(painterResource(R.drawable.ic_trash), null, Modifier.size(size), tint)
            }
        }
    }
}
