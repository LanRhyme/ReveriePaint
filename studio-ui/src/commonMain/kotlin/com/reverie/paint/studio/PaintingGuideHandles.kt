// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import com.reverie.paint.model.AssistedDrawingGeometry
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.DrawingGuideHandleGeometry as Geometry
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.SymmetryType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.round

/** A handle is acquired in screen dp and then tracked in document coordinates. */
object PaintingGuideHandles {
    private const val SymmetryCenter = 100
    private const val SymmetryRotation = 101
    private const val FishCenter = 102
    private const val FishRadius = 103
    private const val GridCenter = 104
    private const val GridRotation = 105
    const val Orbit = 200

    fun hit(
        guide: DrawingGuideConfig, width: Int, height: Int, point: Offset, density: Float,
        transforming: Boolean, project: (Offset) -> Offset,
    ): Int {
        if (width <= 0 || height <= 0 || !point.isFinite) return -1
        fun hits(doc: Point2D, radius: Float): Boolean {
            val center = project(Offset(doc.x, doc.y))
            return Geometry.isWithinHitRadius(point.x, point.y, center.x, center.y, radius, density)
        }
        when (guide.mode) {
            GuideMode.OFF -> Unit
            GuideMode.PERSPECTIVE -> when {
                guide.perspectiveFisheye -> {
                    val center = Offset(width * guide.fisheyeCenterX, height * guide.fisheyeCenterY)
                    if ((point - project(center)).getDistance() < 36f * density) return FishCenter
                    val rim = center + Offset(minOf(width, height) * guide.fisheyeRadius, 0f)
                    if ((point - project(rim)).getDistance() < 36f * density) return FishRadius
                }
                guide.perspective3d -> {
                    val orbit = Geometry.perspective3dOrbitHandleDocPos(width, height, guide)
                    if (hits(orbit, Geometry.PERSPECTIVE_3D_ORBIT_HIT_RADIUS_DP)) return Orbit
                }
                else -> {
                    for ((i, vp) in guide.perspectiveVanishingPoints.withIndex()) {
                        if (hits(vp, Geometry.PERSPECTIVE_VP_HIT_RADIUS_DP)) return i
                    }
                }
            }
            GuideMode.SYMMETRY -> if (!transforming) {
                val radius = Geometry.SYMMETRY_HANDLE_HIT_RADIUS_DP
                if (hits(Geometry.symmetryCenterDocPos(width, height, guide), radius)) return SymmetryCenter
                if (hits(Geometry.symmetryRotationHandleDocPos(width, height, guide), radius)) return SymmetryRotation
            }
            GuideMode.GRID_2D, GuideMode.ISOMETRIC -> {
                val radius = Geometry.GRID_HANDLE_HIT_RADIUS_DP
                if (hits(Geometry.gridOriginDocPos(width, height, guide), radius)) return GridCenter
                if (hits(Geometry.gridRotationHandleDocPos(width, height, guide), radius)) return GridRotation
            }
        }
        return -1
    }

    fun move(
        g: DrawingGuideConfig, width: Int, height: Int, handle: Int, point: Offset, last: Offset, transforming: Boolean,
    ): DrawingGuideConfig {
        if (width <= 0 || height <= 0 || !point.isFinite) return g
        val x = point.x / width
        val y = point.y / height
        if (g.mode == GuideMode.PERSPECTIVE) {
            if (g.perspectiveFisheye) return when (handle) {
                FishCenter -> g.copy(fisheyeCenterX = x.coerceIn(.02f, .98f), fisheyeCenterY = y.coerceIn(.02f, .98f))
                FishRadius -> {
                    val center = Offset(width * g.fisheyeCenterX, height * g.fisheyeCenterY)
                    val radius = (point - center).getDistance() / minOf(width, height)
                    g.copy(fisheyeRadius = radius.coerceIn(.05f, 1.5f))
                }
                else -> g
            }
            if (g.perspective3d) {
                if (handle != Orbit || !last.isFinite) return g
                val delta = (point - last) * (360f / maxOf(200, width, height))
                if (!delta.isFinite) return g
                var yaw = (g.perspectiveYawDeg + delta.x) % 360f
                if (yaw > 180f) yaw -= 360f
                if (yaw < -180f) yaw += 360f
                return g.copy(
                    perspectiveYawDeg = yaw,
                    perspectivePitchDeg = (g.perspectivePitchDeg - delta.y).coerceIn(-85f, 85f),
                )
            }
            if (handle !in g.perspectiveVanishingPoints.indices) return g
            val points = g.perspectiveVanishingPoints.toMutableList()
            points[handle] = Point2D(point.x, point.y)
            return g.copy(perspectiveVanishingPoints = points)
        }
        if (g.mode == GuideMode.SYMMETRY && !transforming) return when (handle) {
            SymmetryCenter -> {
                val axisLocked = Geometry.isAxisRotationZero(g.symmetryRotationDeg)
                val keepX = axisLocked && g.symmetryType == SymmetryType.HORIZONTAL
                val keepY = axisLocked && g.symmetryType == SymmetryType.VERTICAL
                g.copy(
                    symmetryCenterX = if (keepX) g.symmetryCenterX else x.coerceIn(.05f, .95f),
                    symmetryCenterY = if (keepY) g.symmetryCenterY else y.coerceIn(.05f, .95f),
                )
            }
            SymmetryRotation -> {
                val delta = point - Offset(width * g.symmetryCenterX, height * g.symmetryCenterY)
                val angle = (atan2(-delta.x, delta.y) * 180f / PI.toFloat() + 360f) % 180f
                val nearest = round(angle / 45f) * 45f
                g.copy(symmetryRotationDeg = if (abs(angle - nearest) <= 3.5f) nearest % 180f else angle)
            }
            else -> g
        }
        if (g.mode == GuideMode.GRID_2D || g.mode == GuideMode.ISOMETRIC) return when (handle) {
            GridCenter -> g.copy(gridOffsetX = x.coerceIn(0f, 1f), gridOffsetY = y.coerceIn(0f, 1f))
            GridRotation -> {
                val origin = Geometry.gridOriginDocPos(width, height, g)
                val angle = atan2(point.y - origin.y, point.x - origin.x) * 180f / PI.toFloat()
                g.copy(gridRotationDeg = AssistedDrawingGeometry.snapGridRotationHandleDeg(angle))
            }
            else -> g
        }
        return g
    }
}
