// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.DrawingGuideHandleGeometry
import com.reverie.paint.model.FisheyeGuideGeometryCache
import com.reverie.paint.model.Perspective3DMath
import com.reverie.paint.model.ProjectedPoint3D
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Draw in bitmap coordinates with the origin at its centre. Document size can differ for a preview. */
@OptIn(ExperimentalAtomicApi::class)
fun DrawScope.drawPaintingProjection(
    guide: DrawingGuideConfig,
    docW: Float,
    docH: Float,
    scale: Float,
    guideCol: Color,
    accent: Color,
    panelOpen: Boolean,
    docWidth: Int = docW.toInt(),
    docHeight: Int = docH.toInt(),
) {
    if (docW <= 0f || docH <= 0f || scale <= 0f) return
    val halfW = docW / 2f
    val halfH = docH / 2f
    val stroke = 1.dp.toPx() / scale
    clipRect(-halfW, -halfH, halfW, halfH) {
        if (guide.perspectiveFisheye) {
            val radius = guide.fisheyeRadius.coerceIn(.02f, 1.5f) * minOf(docW, docH)
            if (radius <= 2f) return@clipRect
            val center = Offset(guide.fisheyeCenterX * docW - halfW, guide.fisheyeCenterY * docH - halfH)
            val mesh = FisheyeGuideGeometryCache.get(
                guide.fisheyeHorizontalCount, guide.fisheyeVerticalCount, radius * scale,
            )
            drawFisheyeCurves(mesh.horizontal, center.x, center.y, radius, guideCol, stroke)
            drawFisheyeCurves(mesh.vertical, center.x, center.y, radius, guideCol, stroke)
            val rayCount = guide.fisheyeRayCount.coerceIn(4, 48)
            val rayColor = guideCol.copy(alpha = guideCol.alpha * .48f)
            repeat(rayCount) { i ->
                val angle = (2.0 * PI * i / rayCount).toFloat()
                drawLine(rayColor, center, center + Offset(cos(angle), sin(angle)) * radius, stroke)
            }
            drawCircle(
                guideCol.copy(alpha = (guideCol.alpha * 1.5f).coerceAtMost(1f)),
                radius, center, style = Stroke(stroke * 1.6f),
            )
            val rim = center + Offset(radius, 0f)
            drawCircle(accent, 4.dp.toPx(), center)
            drawCircle(accent, 4.dp.toPx(), rim)
            drawCircle(accent.copy(alpha = .35f), 8.dp.toPx(), rim, style = Stroke(1.dp.toPx()))
        } else if (guide.perspective3d) {
            val cached = lastGrid.load()
            val grid = if (cached != null && cached.matches(guide, docW, docH, guideCol)) cached
            else SpaceGrid(guide, docW, docH, guideCol).also { lastGrid.store(it) }
            grid.draw(this, stroke)
            if (panelOpen) {
                val handle = DrawingGuideHandleGeometry.perspective3dOrbitHandleDocPos(docWidth, docHeight, guide)
                val orbit = Offset(
                    handle.x * (docW / maxOf(1, docWidth)) - halfW,
                    handle.y * (docH / maxOf(1, docHeight)) - halfH,
                )
                drawCircle(accent.copy(alpha = .30f), stroke * 12f, orbit)
                drawCircle(accent, stroke * 6.5f, orbit)
                drawCircle(Color.White, stroke * 3f, orbit)
            }
        }
    }
}

private fun DrawScope.drawFisheyeCurves(
    curves: List<FloatArray>,
    centerX: Float,
    centerY: Float,
    radius: Float,
    color: Color,
    strokeWidth: Float,
) {
    for (curve in curves) {
        var i = 0
        while (i + 3 < curve.size) {
            drawLine(
                color = color,
                start = Offset(centerX + curve[i] * radius, centerY + curve[i + 1] * radius),
                end = Offset(centerX + curve[i + 2] * radius, centerY + curve[i + 3] * radius),
                strokeWidth = strokeWidth,
            )
            i += 2
        }
    }
}

/** Reuse projected segments across repaints, pans and zooms. Only changes in camera or grid need new geometry. */
@OptIn(ExperimentalAtomicApi::class)
private val lastGrid = AtomicReference<SpaceGrid?>(null)

private class SpaceGrid(
    private val guide: DrawingGuideConfig,
    private val width: Float,
    private val height: Float,
    private val color: Color,
) {
    private class Segment(val start: Offset, val end: Offset, val color: Color, val weight: Float)
    private val segments = ArrayList<Segment>()

    init {
        if (guide.perspectiveShowGround) ground()
        if (guide.perspectiveShowCube) cube()
    }

    fun matches(config: DrawingGuideConfig, w: Float, h: Float, tint: Color) =
        guide == config && width == w && height == h && color == tint

    fun draw(scope: DrawScope, stroke: Float) {
        for (i in segments.indices) {
            val line = segments[i]
            scope.drawLine(line.color, line.start, line.end, line.weight * stroke)
        }
    }

    private fun project(x: Float, y: Float, z: Float) = Perspective3DMath.projectWithDepth(
        x, y, z, guide.perspectiveYawDeg, guide.perspectivePitchDeg, guide.perspectiveRollDeg,
        guide.perspectiveFovDeg, 9f, width, height,
    )

    private fun add(a: ProjectedPoint3D?, b: ProjectedPoint3D?, tint: Color, weight: Float) {
        if (a != null && b != null) segments.add(Segment(Offset(a.x, a.y), Offset(b.x, b.y), tint, weight))
    }

    private fun ground() {
        val step = (12f / guide.perspectiveGridDensity.coerceIn(4, 24)).coerceIn(.5f, 2.5f)
        val extent = 36f
        val halfSteps = (extent / step).toInt().coerceIn(12, 40)
        for (i in -halfSteps..halfSteps) {
            val major = i == 0
            val alpha = if (major) (color.alpha * 1.3f).coerceIn(.1f, 1f)
            else (color.alpha * .5f).coerceIn(.04f, 1f)
            for (axis in 0..1) {
                val coord = i * step
                var at = -extent
                var a = if (axis == 0) project(at, 0f, coord) else project(coord, 0f, at)
                while (at < extent) {
                    at = minOf(extent, at + step * 2f)
                    val b = if (axis == 0) project(at, 0f, coord) else project(coord, 0f, at)
                    if (a != null && b != null) {
                        val depth = (a.camZ + b.camZ) * .5f
                        val fade = ((32f - depth) / (32f - 9f)).coerceIn(0f, 1f)
                        val factor = fade * fade
                        if (factor >= .02f) {
                            add(a, b, color.copy(alpha = alpha * factor), if (major) 1.3f else .85f)
                        }
                    }
                    a = b
                }
            }
        }
    }

    private fun cube() {
        val alpha = (color.alpha * 1.3f).coerceIn(.15f, 1f)
        val vertical = Color(0xFF78C896).copy(alpha = alpha)
        val horizontal = Color(0xFFDCA86A).copy(alpha = alpha)
        fun corners(y: Float) = arrayOf(
            project(-1f, y, -1f), project(1f, y, -1f), project(1f, y, 1f), project(-1f, y, 1f),
        )
        val bottom = corners(0f)
        val top = corners(2f)
        for (face in listOf(bottom, top)) {
            for (i in face.indices) add(face[i], face[(i + 1) % 4], horizontal, .95f)
        }
        for (i in bottom.indices) add(bottom[i], top[i], vertical, .95f)
        val origin = project(0f, 0f, 0f)
        add(origin, project(1.8f, 0f, 0f), Color(0xFFE06C75), 1.2f)
        add(origin, project(0f, 2.8f, 0f), Color(0xFF98C379), 1.2f)
        add(origin, project(0f, 0f, 1.8f), Color(0xFF61AFEF), 1.2f)
    }
}
