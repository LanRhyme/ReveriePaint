// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.ColorCompareBubbleGeometry
import com.reverie.paint.model.hsvModelToRgb
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoTheme

@Composable
fun PaintingColorCompareSwitch(enabled: Boolean, change: (Boolean) -> Unit) {
    StudioSwitchItem(
        stringResource(Res.string.settings_color_wheel_compare_title), enabled,
        subtitle = stringResource(Res.string.settings_color_wheel_compare_desc), onCheckedChange = change,
    )
}

/** Only dragging the saturation/value field shows a comparison. The hue ring keeps its own reticle. */
@Composable
fun PaintingColorFieldPicker(
    square: Boolean,
    shape: String,
    colorModel: String,
    hue: Float,
    sat: Float,
    valB: Float,
    compareEnabled: Boolean,
    previousColor: Color,
    onHue: (Float) -> Unit,
    onSatVal: (Float, Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit = {},
    topOverflowAllowance: Dp = 42.dp,
    compact: Boolean = false,
) {
    var dragging by remember(square, shape, colorModel) { mutableStateOf(false) }
    val target = if (compareEnabled && dragging) 1f else 0f
    val progress = if (compareEnabled && RevoTheme.motion != RevoMotion.Off) {
        animateFloatAsState(target, spring(dampingRatio = 0.72f, stiffness = 620f), label = "colorCompare")
    } else null
    val overlay: DrawScope.(Float, Float) -> Unit = { x, y ->
        val amount = progress?.value ?: target
        if (amount > .01f) {
            drawColorCompareBubble(
                x, y, Color(hsvModelToRgb(hue, sat, valB, colorModel)), previousColor,
                amount, topOverflowAllowance.toPx(),
            )
        }
    }
    if (square) {
        PaintingColorSquare(
            hue, sat, valB, onSatVal,
            onInteractionStart = {
                dragging = true
                onInteractionStart()
            },
            onInteractionEnd = {
                dragging = false
                onInteractionEnd()
            },
            colorModel = colorModel, compact = compact, overlay = overlay,
        )
    } else {
        PaintingColorWheel(
            hue, sat, valB, onHue, onSatVal, onInteractionStart, onInteractionEnd,
            shape, colorModel, onInnerDrag = { dragging = it }, overlay = overlay,
        )
    }
}

/**
 * 拖动色轮内圈或色方取色时，在取色点上方浮现「左旧色 | 右新色」双半圆对比气泡。
 */
fun DrawScope.drawColorCompareBubble(
    reticleX: Float,
    reticleY: Float,
    currentColor: Color,
    previousColor: Color,
    progress: Float,
    topOverflowAllowancePx: Float,
) {
    val pose = ColorCompareBubbleGeometry.compute(
        reticleX = reticleX,
        reticleY = reticleY,
        areaWidth = size.width,
        areaHeight = size.height,
        bubbleRadiusPx = 21.dp.toPx(),
        bubbleOuterRadiusPx = 24.dp.toPx(),
        liftOffsetPx = 36.dp.toPx(),
        topOverflowAllowancePx = topOverflowAllowancePx,
        progress = progress,
    )
    if (pose.alpha <= 0.01f || pose.radius <= 0.5f) return

    val topLeft = Offset(pose.cx - pose.radius, pose.cy - pose.radius)
    val circleSize = Size(pose.radius * 2f, pose.radius * 2f)

    // 1. 柔和投影
    drawCircle(
        color = Color.Black.copy(alpha = 0.24f * pose.alpha),
        radius = pose.radius + 2.5.dp.toPx(),
        center = Offset(pose.cx, pose.cy + 1.5.dp.toPx()),
    )

    // 2. 左半圆 = 上一个基准色，右半圆 = 当前实时新色
    drawArc(
        color = previousColor.copy(alpha = pose.alpha),
        startAngle = 90f,
        sweepAngle = 180f,
        useCenter = true,
        topLeft = topLeft,
        size = circleSize,
    )
    drawArc(
        color = currentColor.copy(alpha = pose.alpha),
        startAngle = -90f,
        sweepAngle = 180f,
        useCenter = true,
        topLeft = topLeft,
        size = circleSize,
    )

    // 3. 高对比多层环形描边（深浅底色下均清晰可读）
    drawCircle(
        color = Color.Black.copy(alpha = 0.30f * pose.alpha),
        radius = pose.radius - 0.5.dp.toPx(),
        center = Offset(pose.cx, pose.cy),
        style = Stroke(width = 1.dp.toPx()),
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.96f * pose.alpha),
        radius = pose.radius + 0.6.dp.toPx(),
        center = Offset(pose.cx, pose.cy),
        style = Stroke(width = 2.2.dp.toPx()),
    )
    drawCircle(
        color = Color.Black.copy(alpha = 0.25f * pose.alpha),
        radius = pose.radius + 1.7.dp.toPx(),
        center = Offset(pose.cx, pose.cy),
        style = Stroke(width = 0.8.dp.toPx()),
    )
}
