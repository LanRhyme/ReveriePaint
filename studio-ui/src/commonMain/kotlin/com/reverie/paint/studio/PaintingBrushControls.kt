// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.*

@Composable
fun StudioGroupCard(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                color = RevoTheme.colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp,
            )
            trailing?.invoke()
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
                .background(RevoTheme.colors.panel)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RevoSmoothCornerShape(RevoTheme.corners.lg))
            .background(RevoTheme.colors.panel)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
fun StudioInnerDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .height(0.8.dp)
            .background(RevoTheme.colors.text.copy(alpha = 0.06f)),
    )
}

@Composable
fun PaintingBrushGeometry(
    angle: Float,
    ratio: Float,
    tipShape: Int,
    onAngleChange: (Float) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_geo_title)) {
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            StudioAngleDial(angle, ratio, onAngleChange, Modifier.size(104.dp), tipShape)
        }
        content()
    }
}

@Composable
fun StudioAngleDial(
    angle: Float,
    ratio: Float,
    onAngleChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    tipShape: Int = 0,
) {
    val colors = RevoTheme.colors
    val safeRatio = ratio.coerceIn(0.08f, 1f)
    val changeAngle by rememberUpdatedState(onAngleChange)
    val normAngle = ((angle % 360f) + 360f) % 360f

    Box(
        modifier = modifier
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi)
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val dx = change.position.x - center.x
                    val dy = change.position.y - center.y
                    var deg = (atan2(dy, dx) * 180f / PI.toFloat())
                    if (deg < 0f) deg += 360f
                    changeAngle(deg)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f

            // Outer dial ring
            drawCircle(
                color = colors.text.copy(alpha = 0.16f),
                radius = radius,
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )

            // 12 radial ticks around perimeter
            for (i in 0 until 12) {
                val tickRad = (i * 30f) * (PI.toFloat() / 180f)
                val innerR = radius - if (i % 3 == 0) 6.dp.toPx() else 3.5.dp.toPx()
                drawLine(
                    color = colors.text.copy(alpha = if (i % 3 == 0) 0.28f else 0.12f),
                    start = Offset(center.x + cos(tickRad) * innerR, center.y + sin(tickRad) * innerR),
                    end = Offset(center.x + cos(tickRad) * radius, center.y + sin(tickRad) * radius),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            // Rotated tip silhouette (ellipse or rounded rect scaled by aspect ratio)
            val tipMaxW = radius * 1.18f
            val tipH = (tipMaxW * safeRatio).coerceAtLeast(3.dp.toPx())
            val tipTopLeft = Offset(center.x - tipMaxW / 2f, center.y - tipH / 2f)
            val tipSize = Size(tipMaxW, tipH)
            rotate(degrees = normAngle, pivot = center) {
                if (tipShape == 1) {
                    val cr = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(
                        color = colors.accent.copy(alpha = 0.22f),
                        topLeft = tipTopLeft,
                        size = tipSize,
                        cornerRadius = cr,
                        style = Fill,
                    )
                    drawRoundRect(
                        color = colors.accent.copy(alpha = 0.72f),
                        topLeft = tipTopLeft,
                        size = tipSize,
                        cornerRadius = cr,
                        style = Stroke(width = 1.2.dp.toPx()),
                    )
                } else {
                    drawOval(
                        color = colors.accent.copy(alpha = 0.22f),
                        topLeft = tipTopLeft,
                        size = tipSize,
                        style = Fill,
                    )
                    drawOval(
                        color = colors.accent.copy(alpha = 0.72f),
                        topLeft = tipTopLeft,
                        size = tipSize,
                        style = Stroke(width = 1.2.dp.toPx()),
                    )
                }
            }

            // Direction indicator needle
            val rad = normAngle * (PI.toFloat() / 180f)
            val needleX = center.x + cos(rad) * (radius - 4.dp.toPx())
            val needleY = center.y + sin(rad) * (radius - 4.dp.toPx())
            drawLine(
                color = colors.accent.copy(alpha = 0.85f),
                start = center,
                end = Offset(needleX, needleY),
                strokeWidth = 1.8.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = colors.accent,
                radius = 3.2.dp.toPx(),
                center = Offset(needleX, needleY),
            )
        }
        Text(
            text = "${normAngle.roundToInt()}°",
            color = colors.text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 3.dp)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                .background(colors.panel.copy(alpha = 0.88f))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

/** The Android workbench uses two decimals for unitless parameters, including size ratios. */
fun brushParameterValue(value: Double, unit: String): String = when (unit) {
    "%" -> "${(value * 100.0).roundToInt()}%"
    "px", " px" -> "${value.roundToInt()} px"
    "°" -> "${value.roundToInt()}°"
    "" -> {
        val cents = (kotlin.math.abs(value) * 100.0).roundToInt()
        val sign = if (value < 0 && cents != 0) "-" else ""
        "$sign${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
    }
    else -> "${value.roundToInt()}$unit"
}

@Composable
fun PaintingBrushParameter(
    label: String,
    value: Double,
    min: Double,
    max: Double,
    formattedValue: String,
    onInput: () -> Unit,
    onChange: (Double) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valuePillBg: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
) {
    val colors = RevoTheme.colors


    val fraction = if (max > min) {
        ((value - min) / (max - min)).toFloat().coerceIn(0f, 1f)
    } else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                text = label,
                color = if (enabled) colors.text else colors.text.copy(alpha = 0.45f),
                fontSize = labelFontSize,
                fontWeight = FontWeight.Normal,
            )

            // Value pill, clickable to open fine-tuning dialog
            Row(
                modifier = Modifier
                    .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                    .background(valuePillBg)
                    .then(if (enabled) Modifier.clickable(onClick = onInput) else Modifier)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = formattedValue,
                    color = if (enabled) colors.accent else colors.accent.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        RevoSlider(
            value = fraction,
            onValueChange = { f ->
                if (enabled) {
                    val next = f.toDouble() * (max - min) + min
                    onChange(next)
                }
            },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(14.dp),
        )
    }
}

/** Identical parameter order, limits and labels. The host owns the numeric input dialog. */
@Composable
fun PaintingBrushBasics(
    size: Double,
    opacity: Double,
    flow: Double?,
    minSize: Double,
    maxSize: Double,
    changeSize: (Double) -> Unit,
    changeOpacity: (Double) -> Unit,
    changeFlow: (Double) -> Unit,
    parameter: @Composable (String, Double, Double, Double, Boolean, (Double) -> Unit) -> Unit,
) {
    StudioGroupCard(stringResource(Res.string.brush_studio_basic_params)) {
        PaintingBrushBasicParameters(
            size, opacity, flow, minSize, maxSize, changeSize, changeOpacity, changeFlow, parameter,
        )
    }
}

@Composable
fun PaintingBrushBasicParameters(
    size: Double,
    opacity: Double,
    flow: Double?,
    minSize: Double,
    maxSize: Double,
    changeSize: (Double) -> Unit,
    changeOpacity: (Double) -> Unit,
    changeFlow: (Double) -> Unit,
    parameter: @Composable (String, Double, Double, Double, Boolean, (Double) -> Unit) -> Unit,
) {
    parameter(stringResource(Res.string.brush_param_size), size, minSize, maxSize, false, changeSize)
    parameter(stringResource(Res.string.brush_param_opacity), opacity, .05, 1.0, true, changeOpacity)
    if (flow != null) parameter(stringResource(Res.string.brush_param_flow), flow, .05, 1.0, true, changeFlow)
}
