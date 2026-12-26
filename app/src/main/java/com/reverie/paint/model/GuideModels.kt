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
 * 画布内富文本排版配置
 */
data class TypographyConfig(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String = "",
    val fontFamilyName: String = "bundled:lxgw_wenkai",
    val fontPath: String? = null,
    val fontSize: Float = 48f,
    val letterSpacingSp: Float = 0f, // Kerning / 字间距
    val lineHeightMultiplier: Float = 1.2f, // Leading / 行间距倍数
    val isBold: Boolean = false,
    val isItalic: Boolean = false,
    val isUnderline: Boolean = false,
    val isAllCaps: Boolean = false,
    val alignment: Int = 0, // 0: 左对齐, 1: 居中, 2: 右对齐
    val textColor: String = "#FFFFFF",
    val posX: Float = 100f,
    val posY: Float = 100f,
    val boxWidth: Float = 400f,
    val boxHeight: Float = 0f,
    val rotationDeg: Float = 0f,
    val snapEnabled: Boolean = true,
    val isVertical: Boolean = false,
    val verticalRtl: Boolean = true, // 竖排换列方向: true 为从右向左 (传统中文), false 为从左向右
)

/**
 * QuickShape 算法引擎：基于离散采样点的高精度几何图元拟合
 */
object QuickShapeFitter {
    fun fit(rawPoints: List<Point2D>, recognizeArcs: Boolean = false, relaxed: Boolean = false,
            recognizeQuadrilaterals: Boolean = false, recognizeCurves: Boolean = false): QuickShapeResult? =
        QuickShapeRecognition.fit(rawPoints, recognizeArcs, relaxed, recognizeQuadrilaterals, recognizeCurves)
}
