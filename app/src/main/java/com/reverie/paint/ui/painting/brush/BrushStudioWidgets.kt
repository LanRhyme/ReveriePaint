/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.reverie.paint.R
import com.reverie.paint.core.*
import com.reverie.paint.ui.components.noRippleClickable
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import kotlin.math.*
import top.reverienook.revo.ui.RevoSegmentedBar
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoSwitch
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale
import top.reverienook.revo.ui.rememberRevoAngle
import top.reverienook.revo.ui.rememberRevoPosition
@Composable

internal fun StudioGroupCard(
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
                .clip(PaintCornerShape(RevoTheme.corners.lg))
                .background(RevoTheme.colors.panel)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
internal fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(PaintCornerShape(RevoTheme.corners.lg))
            .background(RevoTheme.colors.panel)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
internal fun StudioInnerDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .height(0.8.dp)
            .background(RevoTheme.colors.text.copy(alpha = 0.06f)),
    )
}

@Composable
internal fun StudioSectionHeader(title: String, textSub: Color) {
    Text(
        text = title,
        color = textSub,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp),
    )
}

/** W-16：当前笔刷下某控件不适用时的说明文字；适用（或 v2 未激活）时返回 null */
@Composable
internal fun studioGateReason(vm: PaintViewModel, id: com.reverie.paint.core.brushstore.ControlId): String? {
    val presetId = vm.brushPresets.firstOrNull { it.index == vm.brushPresetIndex }?.id ?: return null
    val r = com.reverie.paint.core.brushstore.BrushApplicability.forId(presetId)[id] ?: return null
    return stringResource(
        when (r) {
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.MYPAINT -> R.string.brush_gate_mypaint
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.COLORSMUDGE_ONLY -> R.string.brush_gate_colorsmudge_only
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.NO_BRUSH_DEF -> R.string.brush_gate_no_brush_def
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.AUTO_TIP_ONLY -> R.string.brush_gate_auto_tip_only
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.DIRECT_PAINT_ENGINE -> R.string.brush_gate_direct_paint_engine
            com.reverie.paint.core.brushstore.BrushApplicability.Reason.IMAGE_TIP_ONLY -> R.string.brush_gate_image_tip_only
        },
    )
}

/** W-16：不适用时整组控件变灰、拦截触摸，并在上方显示原因；reason 为 null 时原样显示 */
@Composable
internal fun StudioGated(reason: String?, textSub: Color, content: @Composable () -> Unit) {
    if (reason == null) {
        content()
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(reason, color = textSub, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = 0.38f }) { content() }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    .changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }
}

@Composable
internal fun StudioSwitchItem(
    label: String,
    checked: Boolean,
    textMain: Color = RevoTheme.colors.text,
    subtitle: String? = null,
    labelFontSize: TextUnit = 13.sp,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .noRippleClickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(label, color = textMain, fontSize = labelFontSize)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = RevoTheme.colors.subText,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        RevoSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
internal fun StudioRadioRow(name: String, selected: Boolean, textMain: Color, textSub: Color, onSelect: () -> Unit) {
    val colors = RevoTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.98f)
            .clip(Theme.cornerShape(10.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null) { onSelect() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            color = if (selected) colors.accent else textMain,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun StudioSliderItem(
    label: String,
    value: Double,
    min: Double,
    max: Double,
    isPercent: Boolean = false,
    unit: String = "",
    textMain: Color,
    textSub: Color,
    enabled: Boolean = true,
    valuePillBg: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
    onChange: (Double) -> Unit,
) {
    val paramUnit = when {
        isPercent -> ParamUnit.PERCENT
        unit == "°" -> ParamUnit.DEGREE
        unit == "px" -> ParamUnit.PIXEL
        else -> ParamUnit.RAW
    }
    ModernParamSlider(
        label = label,
        value = value,
        min = min,
        max = max,
        unit = paramUnit,
        enabled = enabled,
        valuePillBg = valuePillBg,
        labelFontSize = labelFontSize,
        onChange = onChange,
    )
}

/** 观察几何区里的滑块与转盘，只在拖动时跟手。不能消费子控件和纵向滚动的事件。 */
internal fun Modifier.observeTipDrag(onDrag: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var tracking = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!pointer.pressed) break
                if (!tracking && (pointer.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    tracking = true
                    onDrag(true)
                }
            }
        } finally {
            if (tracking) onDrag(false)
        }
    }
}

@Composable
internal fun StudioAngleDial(
    angle: Float,
    ratio: Float,
    onAngleChange: (Float) -> Unit,
    tracking: Boolean,
    modifier: Modifier = Modifier,
    tipShape: Int = 0,
) {
    val colors = RevoTheme.colors
    val safeRatio = if (ratio.isFinite()) ratio.coerceIn(.08f, 1f) else 1f
    val normAngle = if (angle.isFinite()) ((angle % 360f) + 360f) % 360f else 0f
    val changeAngle by rememberUpdatedState(onAngleChange)
    val rotation by rememberRevoAngle(normAngle, tracking, durationMillis = 220)
    val aspect by rememberRevoPosition(safeRatio, tracking, durationMillis = 190)
    val square by rememberRevoPosition(if (tipShape == 1) 1f else 0f, tracking = false, durationMillis = 225)

    Box(
        modifier = modifier
            .clip(PaintCornerShape(RevoTheme.corners.md))
            .background(colors.panelHi)
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val dx = change.position.x - center.x
                    val dy = change.position.y - center.y
                    if (dx * dx + dy * dy < 1f) return@detectDragGestures
                    val deg = atan2(dy, dx) * 180f / PI.toFloat()
                    changeAngle(if (deg < 0f) deg + 360f else deg)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f

            if (radius <= 0f) return@Canvas

            // Outer dial ring
            drawCircle(
                color = colors.text.copy(alpha = 0.16f),
                radius = radius,
                center = center,
                style = Stroke(width = 1.2.dp.toPx()),
            )

            // 12 radial ticks around perimeter
            for (i in 0 until 12) {
                val tickRad = (i * 30f) * (Math.PI.toFloat() / 180f)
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
            val tipH = (tipMaxW * aspect.coerceIn(.08f, 1f)).coerceAtLeast(3.dp.toPx())
            val tipTopLeft = Offset(center.x - tipMaxW / 2f, center.y - tipH / 2f)
            val tipSize = Size(tipMaxW, tipH)
            val corner = min(3.dp.toPx(), tipH / 2f)
            val fraction = square.coerceIn(0f, 1f)
            val cr = CornerRadius(lerp(tipMaxW / 2f, corner, fraction), lerp(tipH / 2f, corner, fraction))
            rotate(degrees = rotation, pivot = center) {
                drawRoundRect(colors.accent.copy(alpha = .22f), tipTopLeft, tipSize, cr)
                drawRoundRect(
                    colors.accent.copy(alpha = .72f), tipTopLeft, tipSize, cr,
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            }

            // 针与笔尖共用沿最短方向变化的角度，数值始终显示真实参数。
            val rad = rotation * (PI.toFloat() / 180f)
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
            text = "${normAngle.roundToInt() % 360}°",
            color = colors.text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 3.dp)
                .clip(PaintCornerShape(RevoTheme.corners.xs))
                .background(colors.panel.copy(alpha = 0.88f))
                .padding(horizontal = 5.dp, vertical = 1.dp),
        )
    }
}

@Composable
internal fun StudioSegmentedRow(
    label: String,
    options: List<Pair<Int, String>>,
    selected: Int,
    enabled: Boolean = true,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    trackColor: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
    onSelect: (Int) -> Unit,
) {
    val selectedIdx = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            color = if (enabled) textMain else textSub.copy(alpha = 0.55f),
            fontSize = labelFontSize,
            fontWeight = FontWeight.Normal,
        )
        Box(modifier = Modifier.fillMaxWidth()) {
            RevoSegmentedBar(
                count = options.size,
                selectedIndex = selectedIdx,
                onSelect = { idx ->
                    if (enabled) options.getOrNull(idx)?.let { onSelect(it.first) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
                trackColor = trackColor,
                pillColor = RevoTheme.colors.accent,
                trackCornerRadius = RevoTheme.corners.md,
                pillCornerRadius = RevoTheme.corners.sm,
                trackPadding = 3.dp,
            ) { idx, isActive ->
                Text(
                    text = options[idx].second,
                    color = if (isActive) RevoTheme.colors.onAccent else textSub,
                    fontSize = 12.sp,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            if (!enabled) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        },
                )
            }
        }
    }
}

@Composable
internal fun StudioSelectorRow(
    label: String,
    valueText: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    textMain: Color = RevoTheme.colors.text,
    textSub: Color = RevoTheme.colors.subText,
    pillBg: Color = RevoTheme.colors.panelHi,
    labelFontSize: TextUnit = 13.sp,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, pressedScale = 0.985f)
            .clip(Theme.cornerShape(10.dp))
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = if (enabled) textMain else textSub.copy(alpha = 0.55f),
                fontSize = labelFontSize,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(PaintCornerShape(RevoTheme.corners.sm))
                    .background(pillBg)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                RevoSwap(valueText, distance = 4.dp) { value ->
                    Text(
                        text = value,
                        color = if (enabled) RevoTheme.colors.accent else textSub.copy(alpha = 0.55f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = textSub,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = textSub,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}


