// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.*
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Project the document into a centred render buffer. Handle radii remain in screen dp. */
fun DrawScope.drawPaintingGuides(
    guide: DrawingGuideConfig, width: Int, height: Int, w: Float, h: Float, scale: Float,
    color: Color, accent: Color, panelOpen: Boolean, transforming: Boolean = false,
) {
    if (width <= 0 || height <= 0 || w <= 0f || h <= 0f || scale <= 0f || !scale.isFinite()) return
    val unit = 1.dp.toPx() / scale
    val sx = w / width
    val sy = h / height
    val half = Offset(w * .5f, h * .5f)
    fun project(p: Point2D) = Offset(p.x * sx, p.y * sy) - half
    when (guide.mode) {
        GuideMode.OFF -> Unit
        GuideMode.PERSPECTIVE -> if (guide.perspectiveFisheye || guide.perspective3d) {
            drawPaintingProjection(guide, w, h, scale, color, accent, panelOpen, width, height)
        } else {
            val points = guide.perspectiveVanishingPoints
            val origin = if (points.isEmpty()) Offset(0f, h * -.15f) else project(points.first())
            val reach = maxOf(w, h) * 50f + 500_000f
            if (points.size >= 2) {
                val second = project(points[1])
                val delta = second - origin
                val distance = delta.getDistance()
                val extension = if (distance > .001f) delta / distance * reach else Offset(reach, 0f)
                drawLine(accent.copy(alpha = .8f), origin - extension, second + extension, 1.5f * unit)
            } else {
                drawLine(accent.copy(alpha = .5f), Offset(-reach, origin.y), Offset(reach, origin.y), unit)
            }
            val count = guide.perspectiveRayCount.coerceIn(2, 360)
            for (i in 0 until maxOf(1, points.size)) {
                val point = if (i == 0) origin else project(points[i])
                val length = reach + point.getDistance() * 2f
                for (ray in 0 until count) {
                    val angle = ray.toFloat() / count * 2f * PI.toFloat()
                    drawLine(color, point, point + Offset(cos(angle), sin(angle)) * length, unit)
                }
                if (panelOpen) drawCircle(accent.copy(alpha = .35f), 12f * unit, point)
                drawCircle(accent, (if (panelOpen) 7f else 5f) * unit, point)
                drawCircle(Color.White, 3f * unit, point)
            }
        }
        GuideMode.GRID_2D, GuideMode.ISOMETRIC -> {
            val origin = project(DrawingGuideHandleGeometry.gridOriginDocPos(width, height, guide))
            val iso = guide.mode == GuideMode.ISOMETRIC
            val step = (guide.gridSize * sx).coerceAtLeast(if (iso) 24f else 16f)
            val spacing = if (iso) step * AssistedDrawingGeometry.ISO_COS_30 else step
            val count = ceil((hypot(w, h) + step) / spacing).toInt().coerceAtMost(if (iso) 240 else 300)
            val axes = if (iso) AssistedDrawingGeometry.isometricAxes(guide.gridRotationDeg)
            else AssistedDrawingGeometry.grid2dAxes(guide.gridRotationDeg)
            val seg = FloatArray(4)
            for (axis in axes) {
                for (k in -count..count) {
                    val px = origin.x - axis.y * (k * spacing)
                    val py = origin.y + axis.x * (k * spacing)
                    if (clipLineToRect(px, py, axis.x, axis.y, -half.x, -half.y, half.x, half.y, seg)) {
                        drawLine(color, Offset(seg[0], seg[1]), Offset(seg[2], seg[3]), unit)
                    }
                }
            }
            if (panelOpen) {
                val rotation = project(DrawingGuideHandleGeometry.gridRotationHandleDocPos(width, height, guide))
                drawLine(accent.copy(alpha = .45f), origin, rotation, 1.3f * unit)
                drawAxisHandles(origin, rotation, accent, unit)
            }
        }
        GuideMode.SYMMETRY -> {
            val origin = project(DrawingGuideHandleGeometry.symmetryCenterDocPos(width, height, guide))
            val ink = accent.copy(alpha = .85f)
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
            val rotation = (guide.symmetryRotationDeg % 360f) * (PI.toFloat() / 180f)
            val cosine = cos(rotation)
            val sine = sin(rotation)
            val extent = maxOf(w, h) * 2.5f
            fun line(dx: Float, dy: Float, ray: Boolean = false) {
                val delta = Offset(dx * cosine - dy * sine, dx * sine + dy * cosine) * extent
                drawLine(ink, if (ray) origin else origin - delta, origin + delta, 1.5f * unit, pathEffect = dash)
            }
            when (guide.symmetryType) {
                SymmetryType.VERTICAL -> line(0f, 1f)
                SymmetryType.HORIZONTAL -> line(1f, 0f)
                SymmetryType.KALEIDOSCOPE, SymmetryType.ROTATIONAL -> {
                    val count = guide.symmetryRayCount.coerceIn(SYMMETRY_RAY_COUNT_MIN, SYMMETRY_RAY_COUNT_MAX)
                    val ray = guide.symmetryType == SymmetryType.ROTATIONAL
                    val step = (if (ray) 2f else 1f) * PI.toFloat() / count
                    for (i in 0 until count) line(sin(i * step), cos(i * step), ray)
                }
            }
            if (!transforming && panelOpen) {
                val knob = project(DrawingGuideHandleGeometry.symmetryRotationHandleDocPos(width, height, guide))
                drawAxisHandles(origin, knob, accent, unit)
            } else if (!transforming) drawCircle(accent, 4f * unit, origin)
        }
    }
}

private fun DrawScope.drawAxisHandles(origin: Offset, rotation: Offset, accent: Color, unit: Float) {
    drawCircle(accent.copy(alpha = .35f), 12f * unit, origin)
    drawCircle(accent, 6f * unit, origin)
    drawCircle(Color.White, 2.5f * unit, origin)
    drawCircle(accent.copy(alpha = .25f), 13f * unit, rotation)
    drawCircle(accent, 7f * unit, rotation)
    drawCircle(Color.White, 3.5f * unit, rotation)
    drawCircle(accent, 1.5f * unit, rotation)
}

/**
 * Liang-Barsky：把经过 (px,py)、方向 (dx,dy) 的无限长直线裁到轴对齐矩形内。
 * 命中返回 true 并把两个端点写进 [out]（x0,y0,x1,y1），否则返回 false。
 *
 * 绘图辅助线原本是「±maxRadius 的超长线 + clipRect」；画布旋转或辅助角度旋转后，
 * 旋转过的裁剪区 + 超长斜线在部分 GPU 上会明显拖慢帧时间，这里改成先裁成短线段。
 */
private fun clipLineToRect(
    px: Float,
    py: Float,
    dx: Float,
    dy: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    out: FloatArray,
): Boolean {
    var t0 = -Float.MAX_VALUE
    var t1 = Float.MAX_VALUE

    fun accept(p: Float, q: Float): Boolean {
        if (p == 0f) return q >= 0f
        val r = q / p
        if (p < 0f) {
            if (r > t1) return false
            if (r > t0) t0 = r
        } else {
            if (r < t0) return false
            if (r < t1) t1 = r
        }
        return true
    }

    if (!accept(-dx, px - left)) return false
    if (!accept(dx, right - px)) return false
    if (!accept(-dy, py - top)) return false
    if (!accept(dy, bottom - py)) return false
    if (t0 > t1) return false
    out[0] = px + t0 * dx
    out[1] = py + t0 * dy
    out[2] = px + t1 * dx
    out[3] = py + t1 * dy
    return true
}
