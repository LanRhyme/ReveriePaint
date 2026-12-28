// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.BrushCursorGeometry
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.home.CursorPreferences

internal class StudioBrushCursor {
    var position by mutableStateOf(Offset.Unspecified)
    var touching by mutableStateOf(false)
    var eraser by mutableStateOf(false)
    var pressure by mutableFloatStateOf(1f)

    fun clear() {
        position = Offset.Unspecified
        touching = false
        eraser = false
    }

    fun visible(value: CursorPreferences, tool: StudioTool): Boolean {
        val mode = if (eraser || tool == StudioTool.Eraser) value.eraserMode else value.brushMode
        return BrushCursorGeometry.visible(mode, touching, !touching)
    }
}

/** Android tests Size/pressure only. Do not synthesize tilt or random samples when estimating a cursor. */
internal fun cursorSizeFraction(pressure: Float, preset: StudioPreset?): Float {
    if (!pressure.isFinite()) return 1f
    val p = pressure.coerceIn(0f, 1f)
    // Matches the desktop round and stamp rasterizers in DesktopStroke and DesktopStamp.
    if (preset == null) return .15f + .85f * p
    val size = preset.dynamics.options["Size"] ?: return 1f
    if (!size.enabled || size.sensorId != BrushSensor.PRESSURE.id) return 1f
    return size.cursorFraction(p)
}

// Use the same Catmull-Rom interpolation as ReverieCore::brushPressureFraction without allocating
// spline arrays on the pen event path. PresetDynamics verifies ascending X coordinates.
private fun DynamicOptionConfig.cursorFraction(p: Float): Float {
    if (points.size < 2) return 1f
    if (p <= points.first().x) return points.first().y
    if (p >= points.last().x) return points.last().y
    var i = 0
    while (i + 2 < points.size && points[i + 1].x < p) i++
    val a = points[i]
    val b = points[i + 1]
    val t = (p - a.x) / (b.x - a.x).coerceAtLeast(1e-9f)
    if (points.size == 2) return a.y + (b.y - a.y) * t
    val before = points[(i - 1).coerceAtLeast(0)].y
    val after = points[(i + 2).coerceAtMost(points.lastIndex)].y
    return (.5f * (2f * a.y + (b.y - before) * t +
        (2f * before - 5f * a.y + 4f * b.y - after) * t * t +
        (3f * (a.y - b.y) + after - before) * t * t * t)).coerceIn(0f, 1f)
}

internal fun DrawScope.drawBrushCursor(
    state: StudioState,
    cursor: StudioBrushCursor,
    options: CursorPreferences,
    scale: Float,
) {
    val at = cursor.position
    val tool = if (cursor.eraser) StudioTool.Eraser else state.keyboard.drag.action.canvasTool ?: state.tool
    if (!at.isSpecified || !cursor.visible(options, tool)) return
    val unit = 1.dp.toPx()
    val outline = Color.Black.copy(alpha = .75f)
    if (options.style == 0 || options.style == 5) {
        val effective = options.reflectSize && cursor.touching && tool != StudioTool.Liquify
        val fraction = if (effective) cursorSizeFraction(cursor.pressure, state.presetFor(tool)) else 1f
        val size = if (tool == StudioTool.Liquify) state.liquify.size else state.diameterFor(tool)
        val radius = BrushCursorGeometry.outlineRadius(size, scale, fraction, effective)
        drawCircle(outline, radius, at, style = Stroke(2f * unit))
        drawCircle(Color.White, radius, at, style = Stroke(unit))
    }
    if (options.style == 1 || options.style == 5) {
        val horizontal = Offset(7f * unit, 0f)
        val vertical = Offset(0f, 7f * unit)
        drawLine(outline, at - horizontal, at + horizontal, 3f * unit)
        drawLine(outline, at - vertical, at + vertical, 3f * unit)
        drawLine(Color.White, at - horizontal, at + horizontal, unit)
        drawLine(Color.White, at - vertical, at + vertical, unit)
    }
    if (options.style == 2) {
        drawCircle(outline, 2.5f * unit, at)
        drawCircle(Color.White, 1.5f * unit, at)
    }
}
