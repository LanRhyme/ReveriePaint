// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** Both the square and the inner wheel snap to white, full color and black on a double tap. */
internal fun updateSaturationValue(s: Float, v: Float, snap: Boolean, update: (Float, Float) -> Unit) {
    when {
        !s.isFinite() || !v.isFinite() -> return
        snap && s <= .28f && v >= .72f -> update(0f, 1f)
        snap && s >= .72f && v >= .72f -> update(1f, 1f)
        snap && v <= .22f -> update(s, 0f)
        else -> update(s, v)
    }
}

@Composable
fun PaintingColorSquare(
    hue: Float,
    saturation: Float,
    value: Float,
    onSatVal: (Float, Float) -> Unit,
    onInteractionStart: () -> Unit,
    onInteractionEnd: () -> Unit = {},
    colorModel: String = "hsv",
    drawAlternate: (DrawScope.() -> Unit)? = null,
    overlay: DrawScope.(Float, Float) -> Unit = { _, _ -> },
) {
    val tint = remember(hue) { Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))) }
    val shade = remember { Brush.verticalGradient(listOf(Color.Transparent, Color.Black)) }
    var lastTapTime by remember(colorModel) { mutableLongStateOf(0L) }
    var lastTapOffset by remember { mutableStateOf(Offset.Zero) }
    val select by rememberUpdatedState(onSatVal)
    val start by rememberUpdatedState(onInteractionStart)
    val end by rememberUpdatedState(onInteractionEnd)
    Canvas(
        Modifier.fillMaxSize().pointerInput(colorModel) {
            awaitEachGesture {
                val down = awaitFirstDown().also { it.consume() }
                if (size.width <= 0 || size.height <= 0) return@awaitEachGesture
                val snap = lastTapTime != 0L && down.uptimeMillis - lastTapTime in 0L..319L &&
                    (down.position - lastTapOffset).getDistance() < 48.dp.toPx()
                lastTapTime = if (snap) 0L else down.uptimeMillis
                lastTapOffset = down.position
                start()
                try {
                    var point = down
                    while (point.pressed) {
                        val s = (point.position.x / size.width).coerceIn(0f, 1f)
                        val v = (1f - point.position.y / size.height).coerceIn(0f, 1f)
                        updateSaturationValue(s, v, snap && point === down, select)
                        point.consume()
                        point = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    }
                } finally {
                    end()
                }
            }
        },
    ) {
        if (drawAlternate == null) {
            drawRect(tint)
            drawRect(shade)
        } else drawAlternate()
        val cursor = Offset(saturation * size.width, (1f - value) * size.height)
        drawCircle(Color.White, 7.dp.toPx(), cursor, style = Stroke(2.5.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = .65f), 5.dp.toPx(), cursor, style = Stroke(1.dp.toPx()))
        overlay(cursor.x, cursor.y)
    }
}
