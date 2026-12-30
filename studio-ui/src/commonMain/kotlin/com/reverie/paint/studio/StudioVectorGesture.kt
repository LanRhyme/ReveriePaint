// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/** Transient edit marks, in document coordinates. Never included in tiles or exports. */
class StudioVectorGesture {
    private var tool = StudioVectorInkMode.Draw
    private var layer = 0L
    private var radius = 0f
    private var first = Offset.Unspecified
    private var last by mutableStateOf(Offset.Unspecified)
    private val trail by lazy { Path() }
    private var style: Stroke? = null
    private var samples = 0

    val active get() = last.isSpecified

    fun begin(id: Long, mode: StudioVectorInkMode, at: Offset, hitRadius: Float) {
        clear()
        if (mode != StudioVectorInkMode.Join && mode != StudioVectorInkMode.Widen &&
            mode != StudioVectorInkMode.Narrow) return
        if (!at.x.isFinite() || !at.y.isFinite() || !hitRadius.isFinite() || hitRadius <= 0f) return
        tool = mode
        layer = id
        radius = hitRadius
        first = at
        if (mode != StudioVectorInkMode.Join) {
            trail.rewind()
            trail.moveTo(at.x, at.y)
            style = Stroke(hitRadius * 2, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
        samples = 1
        last = at
    }

    fun move(x: Float, y: Float) {
        if (!active || !x.isFinite() || !y.isFinite() || last.x == x && last.y == y) return
        if (tool != StudioVectorInkMode.Join) {
            if (samples >= 16_384) return
            samples++
            trail.lineTo(x, y)
        }
        last = Offset(x, y)
    }

    fun clear() {
        if (!active) return
        last = Offset.Unspecified
        first = Offset.Unspecified
        style = null
    }

    internal fun draw(scope: DrawScope, target: StudioLayer?, scale: Float, accent: Color) {
        val end = last
        if (!end.isSpecified || target?.id != layer || !target.targetsVector || scale <= 0f) return
        with(scope) {
            if (tool == StudioVectorInkMode.Join) {
                val width = 2f / scale
                drawLine(accent, first, end, width, StrokeCap.Round)
                drawCircle(accent, radius, first, style = Stroke(width))
            } else {
                val paint = style ?: return
                val tint = accent.copy(alpha = 70 / 255f)
                if (samples == 1) drawCircle(tint, radius, end) else drawPath(trail, tint, style = paint)
            }
        }
    }
}
