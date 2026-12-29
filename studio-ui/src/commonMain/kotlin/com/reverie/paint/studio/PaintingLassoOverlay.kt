// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Lasso overlays use document coordinates. All marks keep the same size on screen as the canvas zooms. */
fun DrawScope.drawLassoBoundary(path: Path, scale: Float, phase: Float, multiPart: Boolean) {
    val unit = 1.dp.toPx() / scale
    drawDashedBoundary(path, phase, 3.5f * unit, unit, unit * if (multiPart) 1.5f else 1.4f, .85f)
}

fun DrawScope.drawPolygonBoundary(path: Path, scale: Float, phase: Float, closed: Boolean) {
    drawDashedBoundary(
        path, phase, 3.5.dp.toPx() / scale, 1.dp.toPx() / scale, 1.5.dp.toPx() / scale, if (closed) .85f else .75f,
    )
}

private fun DrawScope.drawDashedBoundary(
    path: Path, phase: Float, interval: Float, whiteWidth: Float, blackWidth: Float, blackAlpha: Float,
) {
    val dash = floatArrayOf(interval, interval)
    val offset = phase * (2 * interval)
    drawPath(
        path, Color.Black.copy(alpha = blackAlpha),
        style = Stroke(width = blackWidth, pathEffect = PathEffect.dashPathEffect(dash, phase = offset)),
    )
    drawPath(
        path, Color.White,
        style = Stroke(width = whiteWidth, pathEffect = PathEffect.dashPathEffect(dash, phase = offset + interval)),
    )
}

/** Polygon vertices have white centers, including the most recently placed point. */
fun DrawScope.drawPolygonVertex(center: Offset, scale: Float, accent: Color, first: Boolean) {
    if (first) {
        drawCircle(
            Color.Black.copy(alpha = .6f), 8.5.dp.toPx() / scale, center,
            style = Stroke(width = 2.8.dp.toPx() / scale),
        )
        drawCircle(accent, 8.dp.toPx() / scale, center, style = Stroke(width = 2.dp.toPx() / scale))
        drawCircle(Color.White, 3.5.dp.toPx() / scale, center)
    } else {
        drawCircle(Color.Black.copy(alpha = .65f), 4.dp.toPx() / scale, center)
        drawCircle(Color.White, 2.5.dp.toPx() / scale, center)
    }
}

fun DrawScope.drawLassoJoint(center: Offset, scale: Float) {
    val unit = 1.dp.toPx() / scale
    drawCircle(Color.Black.copy(alpha = .65f), 3.8f * unit, center)
    drawCircle(Color.White, 2.4f * unit, center)
}

fun DrawScope.drawLassoEndpoints(start: Offset, end: Offset, scale: Float, subtract: Boolean, accent: Color) {
    val unit = 1.dp.toPx() / scale
    val rim = Color.Black.copy(alpha = .6f)
    drawCircle(rim, 8.5f * unit, start, style = Stroke(width = 2.8f * unit))
    drawCircle(if (subtract) Color(0xFFFF5252) else accent, 8f * unit, start, style = Stroke(width = 2f * unit))
    drawCircle(Color.White, 3.5f * unit, start)
    drawCircle(rim, 4.8f * unit, end)
    drawCircle(accent, 3.4f * unit, end)
}
