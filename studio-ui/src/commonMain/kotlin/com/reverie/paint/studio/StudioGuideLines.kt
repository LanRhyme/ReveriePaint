// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.*
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Geometry is cached in document coordinates. It never enters the native pixels or exported images. */
internal class StudioGuideLines(private val settings: StudioGuides, width: Int, height: Int) {
    private val w = width.toFloat()
    private val h = height.toFloat()
    private val config = settings.resolve(width, height)
    private val radius = hypot(w, h)
    private val lines = mutableListOf<Offset>()
    private var dashWidth = 0f
    private var dash: PathEffect? = null

    init {
        if (settings.linesVisible && width > 0 && height > 0) when (config.mode) {
            GuideMode.OFF -> Unit
            GuideMode.GRID_2D -> grid(AssistedDrawingGeometry.grid2dAxes(config.gridRotationDeg))
            GuideMode.ISOMETRIC -> grid(AssistedDrawingGeometry.isometricAxes(config.gridRotationDeg))
            GuideMode.PERSPECTIVE -> {
                for (point in config.perspectiveVanishingPoints) {
                    spokes(Offset(point.x, point.y), config.perspectiveRayCount, 0f)
                }
            }
            GuideMode.SYMMETRY -> {
                val origin = Offset(w * config.symmetryCenterX, h * config.symmetryCenterY)
                val angle = config.symmetryRotationDeg
                when (config.symmetryType) {
                    SymmetryType.VERTICAL -> spokes(origin, 2, angle + 90f)
                    SymmetryType.HORIZONTAL -> spokes(origin, 2, angle)
                    SymmetryType.ROTATIONAL -> spokes(origin, config.symmetryRayCount, angle)
                    SymmetryType.KALEIDOSCOPE -> spokes(origin, 2 * config.symmetryRayCount, angle + 90f)
                }
            }
        }
    }

    private fun grid(axes: Array<Point2D>) {
        val spacing = config.gridSize.coerceIn(8f, 512f)
        val center = Offset(w * config.gridOffsetX, h * config.gridOffsetY)
        val limit = ceil(radius / spacing).toInt()
        for (axis in axes) {
            val delta = Offset(axis.x, axis.y) * radius
            val step = Offset(-axis.y, axis.x) * spacing
            for (index in -limit..limit) {
                val point = center + step * index.toFloat()
                lines.add(point - delta)
                lines.add(point + delta)
            }
        }
    }

    private fun spokes(center: Offset, count: Int, angle: Float) {
        for (i in 0 until count) {
            val theta = ((angle / 180.0 + 2.0 * i / count) * PI).toFloat()
            lines.add(center)
            lines.add(center + Offset(cos(theta), sin(theta)) * radius)
        }
    }

    fun draw(scope: DrawScope, scale: Float) {
        if (lines.isEmpty() && settings.composition.isEmpty()) return
        with(scope) {
            val lineWidth = 1.dp.toPx() / scale
            if (CompositionGuide.SAFE_FRAME in settings.composition && lineWidth != dashWidth) {
                dashWidth = lineWidth
                dash = PathEffect.dashPathEffect(floatArrayOf(6 * lineWidth, 4 * lineWidth))
            }
            clipRect(0f, 0f, w, h) {
                val color = Color(0xff88a0b0).copy(alpha = config.opacity)
                var i = 0
                while (i < lines.size) {
                    drawLine(color, lines[i], lines[i + 1], lineWidth)
                    i += 2
                }
                CompositionGuideGeometry.forEachLine(
                    settings.composition, settings.horizon, w, h,
                ) { guide, x1, y1, x2, y2, dashed ->
                    val effect = if (dashed) dash else null
                    drawLine(
                        Color(guide.colorArgb).copy(alpha = config.opacity), Offset(x1, y1), Offset(x2, y2),
                        strokeWidth = lineWidth, pathEffect = effect,
                    )
                }
            }
        }
    }
}
