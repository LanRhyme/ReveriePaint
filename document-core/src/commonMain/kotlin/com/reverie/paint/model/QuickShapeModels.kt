/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * QuickShape 识别图元类型
 */
enum class QuickShapeType {
    NONE,
    LINE,
    ARC,
    CIRCLE,
    ELLIPSE,
    RECTANGLE,
    TRIANGLE,
    CONTOUR,
    QUADRILATERAL,
    CURVE,
}

/**
 * QuickShape 几何拟合结果
 */
data class QuickShapeResult(
    val type: QuickShapeType,
    val points: List<Point2D>,
    val center: Point2D = Point2D(0f, 0f),
    val radiusX: Float = 0f,
    val radiusY: Float = 0f,
    val rotationRad: Float = 0f,
    val arcSweepRad: Float = 0f,
    val contourCurved: Boolean = false,
)

/**
 * QuickShape 算法引擎：基于离散采样点的高精度几何图元拟合
 */
object QuickShapeFitter {
    fun fit(rawPoints: List<Point2D>, recognizeArcs: Boolean = false, relaxed: Boolean = false,
            recognizeQuadrilaterals: Boolean = false, recognizeCurves: Boolean = false): QuickShapeResult? =
        QuickShapeRecognition.fit(rawPoints, recognizeArcs, relaxed, recognizeQuadrilaterals, recognizeCurves)
}
