// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.resources.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

/** Pick the nearest endpoint within 28 dp. A press elsewhere starts a fresh measurement. */
fun measureHandle(start: Offset, end: Offset, point: Offset, density: Float, scale: Float): Int {
    if (!start.isSpecified || !end.isSpecified) return -1
    val radius = 28f * density / scale.coerceAtLeast(.001f)
    val a = (start - point).getDistanceSquared()
    val b = (end - point).getDistanceSquared()
    return when {
        a <= radius * radius && a <= b -> 0
        b <= radius * radius -> 1
        else -> -1
    }
}

fun DrawScope.drawMeasureSegment(start: Offset, end: Offset, width: Float, scale: Float) {
    val stroke = width.dp.toPx()
    val outer = maxOf(stroke * 1.6f, 4.5.dp.toPx()) / scale
    val inner = maxOf(1f / scale, outer * .45f)
    drawLine(Color.White, start, end, stroke / scale, blendMode = BlendMode.Difference)
    drawCircle(Color.White, outer, start, blendMode = BlendMode.Difference)
    drawCircle(Color.White, outer, end, blendMode = BlendMode.Difference)
    drawCircle(Color.White, inner, start, blendMode = BlendMode.Difference)
    drawCircle(Color.White, inner, end, blendMode = BlendMode.Difference)
}

@Composable
fun PaintingMeasurePanel(width: Float, onWidth: (Float) -> Unit, onClear: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PaintingToolActionButton(
            painterResource(Res.drawable.ic_trash), stringResource(Res.string.measure_clear), onClick = onClear,
        )
        Box(Modifier.width(1.dp).height(28.dp).background(RevoTheme.colors.hairline))
        PaintingToolAmount(Res.string.measure_stroke_width, width, 1..8, onWidth, Modifier.width(180.dp), decimals = 1)
    }
}

@Composable
internal fun StudioMeasurePanel(state: StudioState) {
    val measure = state.measure
    StudioToolPanel(state, { measure.panel }, { measure.panel = it }) {
        PaintingMeasurePanel(measure.width, { measure.width = it }, measure::clear)
    }
}

/** Coordinates belong to the document. The ruler is a view aid and never edits a layer. */
class StudioMeasure {
    var width by mutableFloatStateOf(2.5f)
    internal var panel by mutableStateOf(Offset.Zero)
    private var x1 by mutableFloatStateOf(Float.NaN)
    private var y1 by mutableFloatStateOf(Float.NaN)
    private var x2 by mutableFloatStateOf(Float.NaN)
    private var y2 by mutableFloatStateOf(Float.NaN)
    private var initialStart = Offset.Unspecified
    private var initialEnd = Offset.Unspecified
    private var first = false
    var dragging = false
        private set
    val start get() = Offset(x1, y1)
    val end get() = Offset(x2, y2)

    fun begin(x: Float, y: Float, density: Float, scale: Float) {
        initialStart = start
        initialEnd = end
        val handle = measureHandle(start, end, Offset(x, y), density, scale)
        first = handle == 0
        dragging = true
        if (handle < 0) {
            x1 = x
            y1 = y
        }
        move(x, y)
    }

    fun move(x: Float, y: Float) {
        if (!dragging) return
        if (first) {
            x1 = x
            y1 = y
        } else {
            x2 = x
            y2 = y
        }
    }

    fun finish(cancel: Boolean) {
        if (dragging && cancel) {
            if (!initialStart.isSpecified) return clear()
            x1 = initialStart.x
            y1 = initialStart.y
            x2 = initialEnd.x
            y2 = initialEnd.y
        }
        dragging = false
    }

    fun clear() {
        dragging = false
        x1 = Float.NaN
        y1 = Float.NaN
        x2 = Float.NaN
        y2 = Float.NaN
    }
}

internal fun measureLabel(start: Offset, end: Offset): String {
    val delta = end - start
    val degrees = atan2(delta.y.toDouble(), delta.x.toDouble()) * (180.0 / PI)
    val tenths = (abs(degrees) * 10).roundToInt()
    val sign = if (degrees < 0) "-" else ""
    return "${delta.getDistance().roundToInt()} px  $sign${tenths / 10}.${tenths % 10}°"
}

/** Place text in screen space so a mirrored or rotated viewport never reverses the readout. */
internal fun DrawScope.drawMeasureBadge(measure: StudioMeasure, point: Offset, measurer: TextMeasurer) {
    val label = measurer.measure(
        measureLabel(measure.start, measure.end),
        TextStyle(color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.dp.toSp()),
    )
    val pad = Offset(6.dp.toPx(), 3.dp.toPx())
    val box = Size(label.size.width + pad.x * 2, label.size.height + pad.y * 2)
    val gap = 8.dp.toPx()
    val left = if (point.x + gap + box.width <= size.width) point.x + gap else point.x - gap - box.width
    val top = if (point.y >= box.height + gap) point.y - gap - box.height else point.y + gap
    val origin = Offset(
        left.coerceIn(0f, (size.width - box.width).coerceAtLeast(0f)),
        top.coerceIn(0f, (size.height - box.height).coerceAtLeast(0f)),
    )
    val radius = CornerRadius(4.dp.toPx())
    drawRoundRect(Color(0xC8141414), origin, box, radius)
    drawRoundRect(Color(0x78FFFFFF), origin, box, radius, style = Stroke(1.dp.toPx()))
    drawText(label, topLeft = origin + pad)
}
