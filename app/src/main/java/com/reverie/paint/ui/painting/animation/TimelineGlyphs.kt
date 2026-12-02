/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.animation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.ui.components.liquidHighlight
import com.reverie.paint.ui.components.pressScale
import com.reverie.paint.ui.theme.Morandi

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring

internal const val BUTTON_ALPHA = 0.70f

/** 控制条上自绘图标的液态玻璃圆角按钮 */
@Composable
internal fun GlyphButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    draw: DrawScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    val animBg by animateColorAsState(
        targetValue = if (active) Morandi.accent.copy(alpha = 0.28f)
        else Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
        animationSpec = spring(stiffness = 500f),
        label = "glyphBtnBg",
    )
    Box(
        modifier = modifier
            .size(30.dp)
            .pressScale(interaction, pressedScale = 0.93f)
            .clip(shape)
            .liquidHighlight(
                interaction,
                color = if (active) Morandi.accent else Color.Unspecified,
                radius = 22.dp,
            )
            .background(animBg)
            .border(
                width = if (active) 1.dp else 0.5.dp,
                color = if (active) Morandi.accent.copy(alpha = 0.45f) else Morandi.border.copy(alpha = 0.30f),
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(16.dp), onDraw = draw)
    }
}

/** 控制条上图文并排的液态玻璃胶囊按钮 */
@Composable
internal fun GlyphTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    draw: (DrawScope.() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    val animBg by animateColorAsState(
        targetValue = if (active) Morandi.accent.copy(alpha = 0.28f)
        else Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
        animationSpec = spring(stiffness = 500f),
        label = "glyphTextBtnBg",
    )
    val animText by animateColorAsState(
        targetValue = if (active) Morandi.accent else Morandi.text,
        animationSpec = spring(stiffness = 500f),
        label = "glyphTextBtnText",
    )
    Row(
        modifier = modifier
            .height(30.dp)
            .pressScale(interaction, pressedScale = 0.93f)
            .clip(shape)
            .liquidHighlight(
                interaction,
                color = if (active) Morandi.accent else Color.Unspecified,
                radius = 22.dp,
            )
            .background(animBg)
            .border(
                width = if (active) 1.dp else 0.5.dp,
                color = if (active) Morandi.accent.copy(alpha = 0.45f) else Morandi.border.copy(alpha = 0.30f),
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (draw != null) {
            Canvas(modifier = Modifier.size(13.dp), onDraw = draw)
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = text,
            color = animText,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

/** 控制条上包裹自定义 Composable 图标的液态玻璃按钮 */
@Composable
internal fun IconButtonBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(8.dp)
    val animBg by animateColorAsState(
        targetValue = if (active) Morandi.accent.copy(alpha = 0.28f)
        else Morandi.panelHi.copy(alpha = BUTTON_ALPHA),
        animationSpec = spring(stiffness = 500f),
        label = "iconBtnBg",
    )
    Box(
        modifier = modifier
            .size(30.dp)
            .pressScale(interaction, pressedScale = 0.93f)
            .clip(shape)
            .liquidHighlight(
                interaction,
                color = if (active) Morandi.accent else Color.Unspecified,
                radius = 22.dp,
            )
            .background(animBg)
            .border(
                width = if (active) 1.dp else 0.5.dp,
                color = if (active) Morandi.accent.copy(alpha = 0.45f) else Morandi.border.copy(alpha = 0.30f),
                shape = shape,
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

internal fun DrawScope.drawGlyphPlay() {
    val p = Path().apply {
        moveTo(size.width * 0.22f, size.height * 0.12f)
        lineTo(size.width * 0.86f, size.height * 0.5f)
        lineTo(size.width * 0.22f, size.height * 0.88f)
        close()
    }
    drawPath(p, Morandi.text)
}

internal fun DrawScope.drawGlyphPause() {
    val w = size.width * 0.18f
    drawRect(Morandi.text, Offset(size.width * 0.26f, size.height * 0.16f), Size(w, size.height * 0.68f))
    drawRect(Morandi.text, Offset(size.width * 0.56f, size.height * 0.16f), Size(w, size.height * 0.68f))
}

internal fun DrawScope.drawGlyphPrev() {
    val h = size.height
    drawLine(Morandi.text, Offset(size.width * 0.18f, h * 0.2f), Offset(size.width * 0.18f, h * 0.8f), strokeWidth = 2f)
    val p = Path().apply {
        moveTo(size.width * 0.82f, h * 0.16f)
        lineTo(size.width * 0.34f, h * 0.5f)
        lineTo(size.width * 0.82f, h * 0.84f)
        close()
    }
    drawPath(p, Morandi.text)
}

internal fun DrawScope.drawGlyphNext() {
    val h = size.height
    drawLine(Morandi.text, Offset(size.width * 0.82f, h * 0.2f), Offset(size.width * 0.82f, h * 0.8f), strokeWidth = 2f)
    val p = Path().apply {
        moveTo(size.width * 0.18f, h * 0.16f)
        lineTo(size.width * 0.66f, h * 0.5f)
        lineTo(size.width * 0.18f, h * 0.84f)
        close()
    }
    drawPath(p, Morandi.text)
}

internal fun DrawScope.drawGlyphPlus() {
    drawLine(Morandi.text, Offset(size.width * 0.5f, size.height * 0.18f), Offset(size.width * 0.5f, size.height * 0.82f), strokeWidth = 2f)
    drawLine(Morandi.text, Offset(size.width * 0.18f, size.height * 0.5f), Offset(size.width * 0.82f, size.height * 0.5f), strokeWidth = 2f)
}

internal fun DrawScope.drawGlyphMinus() {
    drawLine(Morandi.text, Offset(size.width * 0.18f, size.height * 0.5f), Offset(size.width * 0.82f, size.height * 0.5f), strokeWidth = 2f)
}

internal fun DrawScope.drawGlyphSettings() {
    val knob = Size(size.height * 0.22f, size.height * 0.22f)
    val rows = listOf(0.24f, 0.5f, 0.76f)
    val knobs = listOf(0.62f, 0.34f, 0.7f)
    rows.forEachIndexed { i, y ->
        val cy = size.height * y
        drawLine(Morandi.text, Offset(size.width * 0.15f, cy), Offset(size.width * 0.85f, cy), strokeWidth = 1.6f)
        val kx = size.width * knobs[i] - knob.width / 2f
        drawRoundRect(Morandi.text, Offset(kx, cy - knob.height / 2f), knob, CornerRadius(knob.width / 2f))
    }
}

internal fun DrawScope.drawGlyphClose() {
    drawLine(Morandi.text, Offset(size.width * 0.22f, size.height * 0.22f), Offset(size.width * 0.78f, size.height * 0.78f), strokeWidth = 2f)
    drawLine(Morandi.text, Offset(size.width * 0.78f, size.height * 0.22f), Offset(size.width * 0.22f, size.height * 0.78f), strokeWidth = 2f)
}

internal fun DrawScope.drawGlyphDuplicate() {
    drawRoundRectCompat(Morandi.text, Offset(size.width * 0.08f, size.height * 0.22f), Size(size.width * 0.58f, size.height * 0.56f))
    drawRoundRectCompat(
        Morandi.text.copy(alpha = 0.45f),
        Offset(size.width * 0.34f, size.height * 0.22f),
        Size(size.width * 0.58f, size.height * 0.56f),
    )
}

internal fun DrawScope.drawGlyphTrash() {
    drawRoundRectCompat(Morandi.text, Offset(size.width * 0.16f, size.height * 0.62f), Size(size.width * 0.68f, size.height * 0.24f))
    drawLine(Morandi.text, Offset(size.width * 0.1f, size.height * 0.28f), Offset(size.width * 0.9f, size.height * 0.28f), strokeWidth = 2f)
    drawLine(Morandi.text, Offset(size.width * 0.36f, size.height * 0.12f), Offset(size.width * 0.64f, size.height * 0.12f), strokeWidth = 2f)
}

internal fun DrawScope.drawGlyphSelect() {
    drawRoundRectCompat(Morandi.text, Offset(size.width * 0.15f, size.height * 0.15f), Size(size.width * 0.7f, size.height * 0.7f))
    drawRoundRectCompat(Morandi.accent, Offset(size.width * 0.35f, size.height * 0.35f), Size(size.width * 0.3f, size.height * 0.3f))
}

internal fun DrawScope.drawGlyphShiftLeft() {
    val h = size.height
    val p = Path().apply {
        moveTo(size.width * 0.7f, h * 0.2f)
        lineTo(size.width * 0.25f, h * 0.5f)
        lineTo(size.width * 0.7f, h * 0.8f)
        close()
    }
    drawPath(p, Morandi.text)
}

internal fun DrawScope.drawGlyphShiftRight() {
    val h = size.height
    val p = Path().apply {
        moveTo(size.width * 0.3f, h * 0.2f)
        lineTo(size.width * 0.75f, h * 0.5f)
        lineTo(size.width * 0.3f, h * 0.8f)
        close()
    }
    drawPath(p, Morandi.text)
}

internal fun DrawScope.drawRoundRectCompat(
    color: Color,
    topLeft: Offset,
    size: Size,
) {
    drawRoundRect(
        color = color,
        topLeft = topLeft,
        size = size,
        cornerRadius = CornerRadius(3f, 3f),
    )
}

internal fun DrawScope.drawGlyphOnionSkin() {
    val r = size.width * 0.28f
    val cy = size.height * 0.5f
    drawCircle(
        color = Morandi.text.copy(alpha = 0.40f),
        radius = r,
        center = Offset(size.width * 0.38f, cy),
    )
    drawCircle(
        color = Morandi.text,
        radius = r,
        center = Offset(size.width * 0.62f, cy),
    )
}

internal fun DrawScope.drawGlyphFlip() {
    val h = size.height
    val w = size.width
    drawRoundRectCompat(Morandi.text.copy(alpha = 0.45f), Offset(w * 0.15f, h * 0.18f), Size(w * 0.45f, h * 0.64f))
    drawRoundRectCompat(Morandi.text, Offset(w * 0.40f, h * 0.18f), Size(w * 0.45f, h * 0.64f))
}

internal fun DrawScope.drawGlyphShiftTrace() {
    val h = size.height
    val w = size.width
    val strokeWidth = 1.4f
    drawRoundRect(
        color = Morandi.text.copy(alpha = 0.40f),
        topLeft = Offset(w * 0.12f, h * 0.12f),
        size = Size(w * 0.55f, h * 0.55f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.5f, 2.5f),
        style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokeWidth),
    )
    drawRoundRect(
        color = Morandi.text,
        topLeft = Offset(w * 0.33f, h * 0.33f),
        size = Size(w * 0.55f, h * 0.55f),
        cornerRadius = CornerRadius(2.5f, 2.5f),
        style = Stroke(width = strokeWidth),
    )
}

internal fun DrawScope.drawGlyphPingPong(color: Color = Morandi.accent) {
    val w = size.width
    val h = size.height
    val sw = (w * 0.11f).coerceAtLeast(1.5f)
    // Top arrow pointing right ->
    val topY = h * 0.33f
    drawLine(color, Offset(w * 0.18f, topY), Offset(w * 0.80f, topY), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.62f, h * 0.16f), Offset(w * 0.82f, topY), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.62f, h * 0.50f), Offset(w * 0.82f, topY), strokeWidth = sw, cap = StrokeCap.Round)
    // Bottom arrow pointing left <-
    val botY = h * 0.67f
    drawLine(color, Offset(w * 0.82f, botY), Offset(w * 0.20f, botY), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.38f, h * 0.50f), Offset(w * 0.18f, botY), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.38f, h * 0.84f), Offset(w * 0.18f, botY), strokeWidth = sw, cap = StrokeCap.Round)
}

/** 曝光循环段: 环形箭头 (cycle) */
internal fun DrawScope.drawGlyphCycle(color: Color = Morandi.accent) {
    val w = size.width
    val h = size.height
    val sw = (w * 0.11f).coerceAtLeast(1.5f)
    val d = w * 0.62f
    val left = (w - d) / 2f
    val top = (h - d) / 2f
    drawArc(
        color = color,
        startAngle = -60f,
        sweepAngle = 300f,
        useCenter = false,
        topLeft = Offset(left, top),
        size = Size(d, d),
        style = Stroke(width = sw, cap = StrokeCap.Round),
    )
    // 箭头 (弧线终点在右上, 朝顺时针方向)
    val ax = left + d * 0.86f
    val ay = top + d * 0.16f
    drawLine(color, Offset(ax - w * 0.16f, ay - h * 0.04f), Offset(ax, ay), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(ax - w * 0.02f, ay + h * 0.16f), Offset(ax, ay), strokeWidth = sw, cap = StrokeCap.Round)
}

internal fun DrawScope.drawGlyphFlipbook(color: Color = Morandi.text) {
    val w = size.width
    val h = size.height
    val cardW = w * 0.25f
    val cardH = h * 0.58f
    val top = h * 0.21f
    val cr = CornerRadius(2f, 2f)
    drawRoundRect(color.copy(alpha = 0.45f), Offset(w * 0.06f, top), Size(cardW, cardH), cr)
    drawRoundRect(color, Offset(w * 0.375f, top), Size(cardW, cardH), cr)
    drawRoundRect(color.copy(alpha = 0.45f), Offset(w * 0.69f, top), Size(cardW, cardH), cr)
}

internal fun DrawScope.drawGlyphMultiTrack(color: Color = Morandi.text) {
    val w = size.width
    val h = size.height
    val barH = h * 0.16f
    val cr = CornerRadius(1.8f, 1.8f)
    // 3 stacked horizontal tracks with staggered clips
    drawRoundRect(color.copy(alpha = 0.45f), Offset(w * 0.10f, h * 0.16f), Size(w * 0.16f, barH), cr)
    drawRoundRect(color, Offset(w * 0.32f, h * 0.16f), Size(w * 0.56f, barH), cr)

    drawRoundRect(color.copy(alpha = 0.45f), Offset(w * 0.10f, h * 0.42f), Size(w * 0.16f, barH), cr)
    drawRoundRect(color, Offset(w * 0.32f, h * 0.42f), Size(w * 0.36f, barH), cr)
    drawRoundRect(color.copy(alpha = 0.65f), Offset(w * 0.72f, h * 0.42f), Size(w * 0.18f, barH), cr)

    drawRoundRect(color.copy(alpha = 0.45f), Offset(w * 0.10f, h * 0.68f), Size(w * 0.16f, barH), cr)
    drawRoundRect(color.copy(alpha = 0.75f), Offset(w * 0.44f, h * 0.68f), Size(w * 0.44f, barH), cr)
}

/** X-sheet 摄影表: 左侧帧号列 + 纵向排列的轨道列格 (与多轨图标横竖互为镜像) */
internal fun DrawScope.drawGlyphXSheet(color: Color = Morandi.text) {
    val w = size.width
    val h = size.height
    val cellW = w * 0.16f
    val cellH = h * 0.16f
    val cr = CornerRadius(1.8f, 1.8f)
    val cols = listOf(0.34f, 0.56f, 0.78f)
    val rows = listOf(0.16f, 0.42f, 0.68f)
    // 左侧帧号列: 三条短横杠
    for (y in rows) {
        drawRoundRect(
            color.copy(alpha = 0.45f),
            Offset(w * 0.08f, h * y + cellH * 0.25f),
            Size(w * 0.16f, cellH * 0.5f),
            cr,
        )
    }
    // 轨道列格: 关键帧实心, hold 延续淡化
    for (c in cols.indices) {
        for (r in rows.indices) {
            val isKey = (c + r) % 3 == 0
            drawRoundRect(
                if (isKey) color else color.copy(alpha = 0.30f),
                Offset(w * cols[c], h * rows[r]),
                Size(cellW, cellH),
                cr,
            )
        }
    }
}

internal fun DrawScope.drawGlyphOnionBulb(
    color: Color = Morandi.text,
    filled: Boolean = false,
    crossed: Boolean = false,
    stroke: Stroke? = null,
) {
    val w = size.width
    val h = size.height
    val cx = w * 0.5f
    val bulbCy = h * 0.40f
    val bulbR = w * 0.25f
    val sw = (w * 0.10f).coerceAtLeast(1.3f)
    val st = stroke ?: Stroke(width = sw, cap = StrokeCap.Round)
    if (filled) {
        drawCircle(color = color.copy(alpha = 0.32f), radius = bulbR * 1.18f, center = Offset(cx, bulbCy))
        drawCircle(color = color, radius = bulbR, center = Offset(cx, bulbCy))
    } else {
        drawCircle(color = color, radius = bulbR, center = Offset(cx, bulbCy), style = st)
    }
    // Bulb neck and base lines
    drawLine(color, Offset(cx - w * 0.14f, h * 0.72f), Offset(cx + w * 0.14f, h * 0.72f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(cx - w * 0.10f, h * 0.85f), Offset(cx + w * 0.10f, h * 0.85f), strokeWidth = sw, cap = StrokeCap.Round)
    if (crossed) {
        drawLine(color, Offset(w * 0.16f, h * 0.16f), Offset(w * 0.84f, h * 0.84f), strokeWidth = sw * 1.1f, cap = StrokeCap.Round)
    }
}

internal fun DrawScope.drawGlyphClear(color: Color = Morandi.text) {
    val w = size.width
    val h = size.height
    val sw = (w * 0.11f).coerceAtLeast(1.5f)
    drawRoundRect(
        color = color,
        topLeft = Offset(w * 0.16f, h * 0.18f),
        size = Size(w * 0.68f, h * 0.52f),
        cornerRadius = CornerRadius(2.5f, 2.5f),
        style = Stroke(width = sw),
    )
    drawLine(color, Offset(w * 0.34f, h * 0.34f), Offset(w * 0.66f, h * 0.54f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.66f, h * 0.34f), Offset(w * 0.34f, h * 0.54f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.14f, h * 0.84f), Offset(w * 0.86f, h * 0.84f), strokeWidth = sw, cap = StrokeCap.Round)
}

internal fun DrawScope.drawGlyphMoreDots(color: Color = Morandi.subText) {
    val cx = size.width * 0.5f
    val r = (size.width * 0.095f).coerceAtLeast(1.4f)
    drawCircle(color = color, radius = r, center = Offset(cx, size.height * 0.24f))
    drawCircle(color = color, radius = r, center = Offset(cx, size.height * 0.50f))
    drawCircle(color = color, radius = r, center = Offset(cx, size.height * 0.76f))
}

internal fun DrawScope.drawGlyphVolumeOn(color: Color = Morandi.text) {
    val w = size.width
    val h = size.height
    val sw = (w * 0.10f).coerceAtLeast(1.4f)
    // Speaker body
    drawRoundRect(
        color = color,
        topLeft = Offset(w * 0.10f, h * 0.36f),
        size = Size(w * 0.22f, h * 0.28f),
        cornerRadius = CornerRadius(1.5f, 1.5f),
    )
    // Speaker cone (two thick diagonal lines + vertical)
    drawLine(color, Offset(w * 0.28f, h * 0.38f), Offset(w * 0.52f, h * 0.20f), strokeWidth = sw * 1.2f, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.28f, h * 0.62f), Offset(w * 0.52f, h * 0.80f), strokeWidth = sw * 1.2f, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.52f, h * 0.20f), Offset(w * 0.52f, h * 0.80f), strokeWidth = sw * 1.2f, cap = StrokeCap.Round)
    // Sound wave arcs
    drawArc(
        color = color,
        startAngle = -50f,
        sweepAngle = 100f,
        useCenter = false,
        topLeft = Offset(w * 0.44f, h * 0.30f),
        size = Size(w * 0.28f, h * 0.40f),
        style = Stroke(width = sw, cap = StrokeCap.Round),
    )
    drawArc(
        color = color.copy(alpha = 0.70f),
        startAngle = -55f,
        sweepAngle = 110f,
        useCenter = false,
        topLeft = Offset(w * 0.48f, h * 0.18f),
        size = Size(w * 0.42f, h * 0.64f),
        style = Stroke(width = sw, cap = StrokeCap.Round),
    )
}

internal fun DrawScope.drawGlyphVolumeOff(color: Color = Morandi.subText) {
    val w = size.width
    val h = size.height
    val sw = (w * 0.10f).coerceAtLeast(1.4f)
    // Speaker body
    drawRoundRect(
        color = color,
        topLeft = Offset(w * 0.10f, h * 0.36f),
        size = Size(w * 0.22f, h * 0.28f),
        cornerRadius = CornerRadius(1.5f, 1.5f),
    )
    drawLine(color, Offset(w * 0.28f, h * 0.38f), Offset(w * 0.50f, h * 0.22f), strokeWidth = sw * 1.2f, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.28f, h * 0.62f), Offset(w * 0.50f, h * 0.78f), strokeWidth = sw * 1.2f, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.50f, h * 0.22f), Offset(w * 0.50f, h * 0.78f), strokeWidth = sw * 1.2f, cap = StrokeCap.Round)
    // Mute X
    drawLine(color, Offset(w * 0.64f, h * 0.36f), Offset(w * 0.90f, h * 0.64f), strokeWidth = sw * 1.1f, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.90f, h * 0.36f), Offset(w * 0.64f, h * 0.64f), strokeWidth = sw * 1.1f, cap = StrokeCap.Round)
}

internal fun DrawScope.drawGlyphAudioWave(color: Color = Morandi.accent) {
    val w = size.width
    val h = size.height
    val sw = (w * 0.13f).coerceAtLeast(1.6f)
    drawLine(color, Offset(w * 0.22f, h * 0.34f), Offset(w * 0.22f, h * 0.66f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.50f, h * 0.18f), Offset(w * 0.50f, h * 0.82f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.78f, h * 0.30f), Offset(w * 0.78f, h * 0.70f), strokeWidth = sw, cap = StrokeCap.Round)
}

internal fun DrawScope.drawOnionBulbAt(
    cx: Float,
    cy: Float,
    iconSize: Float,
    color: Color,
    filled: Boolean,
    crossed: Boolean,
    stroke: Stroke,
) {
    val half = iconSize / 2f
    val bulbCy = cy - iconSize * 0.10f
    val bulbR = iconSize * 0.25f
    val sw = stroke.width
    if (filled) {
        drawCircle(color = color.copy(alpha = 0.26f), radius = bulbR * 1.25f, center = Offset(cx, bulbCy))
        drawCircle(color = color, radius = bulbR, center = Offset(cx, bulbCy))
    } else {
        drawCircle(color = color, radius = bulbR, center = Offset(cx, bulbCy), style = stroke)
    }
    drawLine(
        color = color,
        start = Offset(cx - iconSize * 0.14f, cy + iconSize * 0.22f),
        end = Offset(cx + iconSize * 0.14f, cy + iconSize * 0.22f),
        strokeWidth = sw,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(cx - iconSize * 0.10f, cy + iconSize * 0.35f),
        end = Offset(cx + iconSize * 0.10f, cy + iconSize * 0.35f),
        strokeWidth = sw,
        cap = StrokeCap.Round,
    )
    if (crossed) {
        drawLine(
            color = color,
            start = Offset(cx - half * 0.68f, cy - half * 0.68f),
            end = Offset(cx + half * 0.68f, cy + half * 0.68f),
            strokeWidth = sw * 1.1f,
            cap = StrokeCap.Round,
        )
    }
}

internal fun DrawScope.drawMoreDotsAt(
    cx: Float,
    cy: Float,
    iconSize: Float,
    color: Color,
) {
    val r = (iconSize * 0.095f).coerceAtLeast(1.4f)
    val dy = iconSize * 0.26f
    drawCircle(color = color, radius = r, center = Offset(cx, cy - dy))
    drawCircle(color = color, radius = r, center = Offset(cx, cy))
    drawCircle(color = color, radius = r, center = Offset(cx, cy + dy))
}
