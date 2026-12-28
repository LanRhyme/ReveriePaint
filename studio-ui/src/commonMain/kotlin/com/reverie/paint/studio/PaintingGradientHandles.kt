// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientHandleId

/** The overlay and its stop handles are indexed from the start of the displayed axis. */
fun gradientDisplayStops(stops: List<GradientColorStop>, reverse: Boolean): List<GradientColorStop> =
    if (reverse) stops.map { it.copy(position = 1f - it.position) }.sortedBy { it.position } else stops

/** Draw over the preview in canvas coordinates, keeping handle sizes constant on screen. */
fun DrawScope.drawPaintingGradientHandles(
    start: Offset,
    end: Offset,
    stops: List<GradientColorStop>,
    handle: Int,
    scale: Float,
    accent: Color,
) {
    if (start == end) return
    val unit = 1.dp.toPx() / scale
    val shadow = Color.Black.copy(alpha = .7f)
    fun marker(point: Offset, id: Int, ink: Color, outer: Float, ring: Float, inner: Float) {
        drawCircle(shadow, outer * unit, point)
        drawCircle(if (handle == id) accent else Color.White, ring * unit, point)
        drawCircle(ink, inner * unit, point)
    }

    drawLine(Color.Black.copy(alpha = .6f), start, end, strokeWidth = 3.5f * unit)
    drawLine(Color.White, start, end, strokeWidth = 1.5f * unit)
    val centerColor = if (handle == GradientHandleId.MID_BODY) Color.White else accent
    marker((start + end) / 2f, GradientHandleId.MID_BODY, centerColor, 7f, 5f, 2.5f)
    val axis = end - start
    for (index in stops.indices) {
        val stop = stops[index]
        marker(start + axis * stop.position, GradientHandleId.STOP_BASE + index, Color(stop.colorArgb), 6f, 4.5f, 3f)
    }
    val first = stops.firstOrNull()?.let { Color(it.colorArgb) } ?: Color.Black
    val last = stops.lastOrNull()?.let { Color(it.colorArgb) } ?: Color.White
    marker(start, GradientHandleId.START, first, 9f, 7f, 5f)
    marker(end, GradientHandleId.END, last, 9f, 7f, 5f)
}
