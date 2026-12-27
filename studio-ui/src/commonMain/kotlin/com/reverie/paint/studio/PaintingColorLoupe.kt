// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.EyedropperLoupeStyle
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.shouldUseDarkEyedropperCrosshair
import org.jetbrains.compose.resources.stringResource

@Composable
fun rememberLoupeLabel(sample: Int): TextLayoutResult {
    val title = stringResource(sampleLayerLabel(sample))
    val measurer = rememberTextMeasurer()
    return remember(title, measurer) {
        measurer.measure(title, TextStyle(color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold))
    }
}

private fun Float.fitBadge(limit: Float, margin: Float): Float =
    if (limit < margin * 2f) limit * .5f else coerceIn(margin, limit - margin)

fun DrawScope.drawColorLoupe(
    pickerScreenPos: Offset,
    pickerInitialColor: Color,
    pickerCurrentColor: Color,
    animProgress: Float = 1f,
    modePulseProgress: Float = 0f,
    sampleLayersMode: Int = LayerSampling.ALL,
    modeLabel: TextLayoutResult? = null,
    loupeStyle: EyedropperLoupeStyle = EyedropperLoupeStyle.CENTERED,
) {
    if (!pickerScreenPos.x.isFinite() || !pickerScreenPos.y.isFinite() || animProgress <= 0.001f) return

    val alpha = animProgress.coerceIn(0f, 1f)
    val baseScale = (0.55f + 0.45f * animProgress).coerceAtLeast(0f)
    val modePulseScale = 1f + 0.09f * modePulseProgress.coerceIn(0f, 1f)
    val loupeScale = baseScale * modePulseScale
    val crosshairScale = animProgress.coerceIn(0f, 1f)

    val outerRadius = 45.dp.toPx()
    val innerRadius = 28.dp.toPx()
    val ringThickness = outerRadius - innerRadius
    val ringRadius = (outerRadius + innerRadius) / 2f
    val margin = outerRadius + 8.dp.toPx()

    val isCentered = loupeStyle == EyedropperLoupeStyle.CENTERED
    val isLoupeBelow = if (isCentered) {
        pickerScreenPos.y - outerRadius - 32.dp.toPx() < 12.dp.toPx()
    } else {
        pickerScreenPos.y - 80.dp.toPx() - outerRadius < 12.dp.toPx()
    }
    val loupeCenter = if (isCentered) {
        // 圆环居中模式: 中心十字即真实采样点, 绝不 clamp 拉偏以免准星与采样像素错位
        pickerScreenPos
    } else {
        val offsetY = if (isLoupeBelow) 80.dp.toPx() else -80.dp.toPx()
        val rawLoupeCenter = pickerScreenPos + Offset(0f, offsetY)
        Offset(
            rawLoupeCenter.x.fitBadge(size.width, margin),
            rawLoupeCenter.y.fitBadge(size.height, margin),
        )
    }

    // 1. 模式切换脉冲光圈波纹 (向外扩散淡出)
    if (modePulseProgress > 0.001f) {
        val rippleDist = 18.dp.toPx() * (1f - modePulseProgress)
        val rippleAlpha = modePulseProgress * 0.45f * alpha
        drawCircle(
            color = Color.White.copy(alpha = rippleAlpha),
            radius = outerRadius + rippleDist,
            center = loupeCenter,
            style = Stroke(width = 2.dp.toPx()),
        )
    }

    withTransform({
        scale(scaleX = loupeScale, scaleY = loupeScale, pivot = loupeCenter)
    }) {
        // 0. Ambient Luminous Aura (动态自发光光谱柔晕: 提取当前采样色的柔光外溢)
        val effectiveAuraColor = if (pickerCurrentColor.alpha > 0.05f) {
            pickerCurrentColor
        } else {
            Color.White
        }
        val auraGlowRadius = outerRadius + 14.dp.toPx()
        drawCircle(
            brush = Brush.radialGradient(
                0.0f to Color.Transparent,
                (innerRadius / auraGlowRadius).coerceIn(0f, 0.7f) to Color.Transparent,
                (outerRadius / auraGlowRadius).coerceIn(0f, 0.88f) to effectiveAuraColor.copy(alpha = 0.22f * alpha),
                1.0f to Color.Transparent,
                center = loupeCenter,
                radius = auraGlowRadius,
            ),
            radius = auraGlowRadius,
            center = loupeCenter,
        )

        // Outer edge drop shadow (hollow stroke so inner hole stays 100% clear)
        drawCircle(
            color = Color.Black.copy(alpha = 0.18f * alpha),
            radius = outerRadius + 1.5.dp.toPx(),
            center = loupeCenter,
            style = Stroke(width = 3.dp.toPx()),
        )

        // Top half ring: Reference / Previous color
        drawArc(
            color = pickerInitialColor.copy(alpha = pickerInitialColor.alpha * alpha),
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(loupeCenter.x - ringRadius, loupeCenter.y - ringRadius),
            size = Size(ringRadius * 2, ringRadius * 2),
            style = Stroke(width = ringThickness)
        )

        // Bottom half ring: Current sampled color
        if (pickerCurrentColor.alpha > 0.02f) {
            drawArc(
                color = pickerCurrentColor.copy(alpha = pickerCurrentColor.alpha * alpha),
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(loupeCenter.x - ringRadius, loupeCenter.y - ringRadius),
                size = Size(ringRadius * 2, ringRadius * 2),
                style = Stroke(width = ringThickness)
            )
        } else {
            // Transparent indication (e.g. current layer has no pixels here)
            drawArc(
                color = Color.Gray.copy(alpha = 0.35f * alpha),
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(loupeCenter.x - ringRadius, loupeCenter.y - ringRadius),
                size = Size(ringRadius * 2, ringRadius * 2),
                style = Stroke(width = ringThickness)
            )
        }

        // Crystal glass rim sheen (外环顶部与下部的水晶微光反射光弧)
        drawArc(
            color = Color.White.copy(alpha = 0.40f * alpha),
            startAngle = 210f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(loupeCenter.x - outerRadius, loupeCenter.y - outerRadius),
            size = Size(outerRadius * 2, outerRadius * 2),
            style = Stroke(width = 1.2.dp.toPx()),
        )
        drawArc(
            color = Color.White.copy(alpha = 0.25f * alpha),
            startAngle = 40f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(loupeCenter.x - innerRadius, loupeCenter.y - innerRadius),
            size = Size(innerRadius * 2, innerRadius * 2),
            style = Stroke(width = 1.0.dp.toPx()),
        )

        // Outer border line
        drawCircle(
            color = Color.Black.copy(alpha = 0.5f * alpha),
            radius = outerRadius,
            center = loupeCenter,
            style = Stroke(width = 1.5.dp.toPx())
        )
        // Inner border line
        drawCircle(
            color = Color.Black.copy(alpha = 0.5f * alpha),
            radius = innerRadius,
            center = loupeCenter,
            style = Stroke(width = 1.5.dp.toPx())
        )

        // Center crosshair inside the loupe
        if (isCentered) {
            val useDark = shouldUseDarkEyedropperCrosshair(
                pickerCurrentColor.red,
                pickerCurrentColor.green,
                pickerCurrentColor.blue,
                pickerCurrentColor.alpha,
            )
            val crosshairColor = if (useDark) {
                Color.Black.copy(alpha = 0.85f * alpha)
            } else {
                Color.White.copy(alpha = 0.92f * alpha)
            }
            val crosshairInner = 6.5.dp.toPx()
            val strokeW = 1.5.dp.toPx()
            drawLine(
                color = crosshairColor,
                start = Offset(loupeCenter.x - crosshairInner, loupeCenter.y),
                end = Offset(loupeCenter.x + crosshairInner, loupeCenter.y),
                strokeWidth = strokeW,
            )
            drawLine(
                color = crosshairColor,
                start = Offset(loupeCenter.x, loupeCenter.y - crosshairInner),
                end = Offset(loupeCenter.x, loupeCenter.y + crosshairInner),
                strokeWidth = strokeW,
            )
        } else {
            val crosshairInner = 6.dp.toPx()
            drawLine(
                color = Color.Black.copy(alpha = 0.7f * alpha),
                start = Offset(loupeCenter.x - crosshairInner, loupeCenter.y),
                end = Offset(loupeCenter.x + crosshairInner, loupeCenter.y),
                strokeWidth = 1.5.dp.toPx()
            )
            drawLine(
                color = Color.Black.copy(alpha = 0.7f * alpha),
                start = Offset(loupeCenter.x, loupeCenter.y - crosshairInner),
                end = Offset(loupeCenter.x, loupeCenter.y + crosshairInner),
                strokeWidth = 1.5.dp.toPx()
            )
        }
    }

    // 2. 悬浮吸色模式胶囊标签 (紧随放大镜外侧，带微弹动效)
    if (modeLabel != null) {
        val textWidth = modeLabel.size.width.toFloat()
        val badgeW = (textWidth + 34.dp.toPx()).coerceAtLeast(76.dp.toPx())
        val badgeH = 22.dp.toPx()
        val badgeCenterY = if (isLoupeBelow) {
            loupeCenter.y + outerRadius + 16.dp.toPx()
        } else {
            loupeCenter.y - outerRadius - 16.dp.toPx()
        }
        val clampedBadgeX = loupeCenter.x.fitBadge(size.width, badgeW / 2 + 8.dp.toPx())
        val clampedBadgeY = badgeCenterY.fitBadge(size.height, badgeH / 2 + 8.dp.toPx())
        val badgeCenter = Offset(clampedBadgeX, clampedBadgeY)
        val badgeScale = baseScale * (1f + 0.12f * modePulseProgress.coerceIn(0f, 1f))

        withTransform({
            scale(scaleX = badgeScale, scaleY = badgeScale, pivot = badgeCenter)
        }) {
            // 胶囊背景阴影与毛玻璃底色
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.35f * alpha),
                topLeft = Offset(badgeCenter.x - badgeW / 2 - 1.dp.toPx(), badgeCenter.y - badgeH / 2 - 1.dp.toPx()),
                size = Size(badgeW + 2.dp.toPx(), badgeH + 2.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(badgeH / 2 + 1.dp.toPx()),
            )
            drawRoundRect(
                color = Color(0xEE222224).copy(alpha = 0.92f * alpha),
                topLeft = Offset(badgeCenter.x - badgeW / 2, badgeCenter.y - badgeH / 2),
                size = Size(badgeW, badgeH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(badgeH / 2),
            )
            drawRoundRect(
                color = Color.White.copy(alpha = 0.18f * alpha),
                topLeft = Offset(badgeCenter.x - badgeW / 2, badgeCenter.y - badgeH / 2),
                size = Size(badgeW, badgeH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(badgeH / 2),
                style = Stroke(width = 1.dp.toPx()),
            )

            // 图层模式微型指示图标: 当前图层为单层圆角矩形，全部图层为双层叠放矩形
            val iconX = badgeCenter.x - badgeW / 2 + 12.dp.toPx()
            val iconY = badgeCenter.y
            val iconW = 9.dp.toPx()
            val iconH = 6.dp.toPx()
            if (sampleLayersMode != LayerSampling.ALL) {
                // Single layer (current or reference)
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.9f * alpha),
                    topLeft = Offset(iconX - iconW / 2, iconY - iconH / 2),
                    size = Size(iconW, iconH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            } else {
                // 多图层 (全部图层)
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.55f * alpha),
                    topLeft = Offset(iconX - iconW / 2 - 1.5.dp.toPx(), iconY - iconH / 2 - 1.5.dp.toPx()),
                    size = Size(iconW, iconH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                    style = Stroke(width = 1f.dp.toPx()),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.95f * alpha),
                    topLeft = Offset(iconX - iconW / 2 + 1.5.dp.toPx(), iconY - iconH / 2 + 1.5.dp.toPx()),
                    size = Size(iconW, iconH),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            }

            // 模式文本文字 (居中偏右，避让图标)
            drawText(
                modeLabel,
                topLeft = Offset(
                    badgeCenter.x - badgeW / 2 + 20.dp.toPx(),
                    badgeCenter.y - modeLabel.size.height / 2f,
                ),
                alpha = alpha,
            )
        }
    }

    // Crosshair at the target touch point on the canvas (classic separated style only)
    if (!isCentered) {
        withTransform({
            scale(scaleX = crosshairScale, scaleY = crosshairScale, pivot = pickerScreenPos)
        }) {
            val crossLen = 14.dp.toPx()
            drawLine(
                color = Color.Black.copy(alpha = 0.5f * alpha),
                start = Offset(pickerScreenPos.x - crossLen, pickerScreenPos.y),
                end = Offset(pickerScreenPos.x + crossLen, pickerScreenPos.y),
                strokeWidth = 3.dp.toPx()
            )
            drawLine(
                color = Color.White.copy(alpha = alpha),
                start = Offset(pickerScreenPos.x - crossLen, pickerScreenPos.y),
                end = Offset(pickerScreenPos.x + crossLen, pickerScreenPos.y),
                strokeWidth = 1.5.dp.toPx()
            )
            drawLine(
                color = Color.Black.copy(alpha = 0.5f * alpha),
                start = Offset(pickerScreenPos.x, pickerScreenPos.y - crossLen),
                end = Offset(pickerScreenPos.x, pickerScreenPos.y + crossLen),
                strokeWidth = 3.dp.toPx()
            )
            drawLine(
                color = Color.White.copy(alpha = alpha),
                start = Offset(pickerScreenPos.x, pickerScreenPos.y - crossLen),
                end = Offset(pickerScreenPos.x, pickerScreenPos.y + crossLen),
                strokeWidth = 1.5.dp.toPx()
            )
        }
    }
}
