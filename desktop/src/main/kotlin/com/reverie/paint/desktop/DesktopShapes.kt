// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.Point2D
import com.reverie.paint.model.ShapeFillMode
import com.reverie.paint.model.ShapeGeometry
import com.reverie.paint.model.ShapeType
import com.reverie.paint.studio.ShapeOptions
import java.util.Properties

/** Unit vertices are generated once per press. The engine scales them to the live drag radius. */
internal fun ShapeOptions.pathVertices(type: ShapeType): FloatArray {
    val center = Point2D(0f, 0f)
    val points = when (type) {
        ShapeType.REGULAR_POLYGON -> ShapeGeometry.generateRegularPolygon(center, 1f, polygonSides)
        ShapeType.STAR -> ShapeGeometry.generateStar(center, 1f, starInnerRatio, starPoints)
        else -> return floatArrayOf()
    }
    return FloatArray(points.size * 2) { i -> if (i % 2 == 0) points[i / 2].x else points[i / 2].y }
}

internal fun Properties.restoreShapeOptions(): ShapeOptions {
    val defaults = ShapeOptions()
    return ShapeOptions(
        fillMode = ShapeFillMode.entries.firstOrNull { it.id.toString() == getProperty("shape_fill") } ?: defaults.fillMode,
        strokeWidth = getProperty("shape_w")?.toFloatOrNull()?.takeIf { it in 1f..100f } ?: defaults.strokeWidth,
        keepAspect = getProperty("shape_aspect").toBoolean(),
        fromCenter = getProperty("shape_from_center").toBoolean(),
        cornerRadius = getProperty("shape_radius")?.toFloatOrNull()?.takeIf { it in 0f..120f } ?: defaults.cornerRadius,
        polygonSides = getProperty("shape_sides")?.toIntOrNull()?.takeIf { it in 3..16 } ?: defaults.polygonSides,
        starPoints = getProperty("shape_points")?.toIntOrNull()?.takeIf { it in 3..12 } ?: defaults.starPoints,
        starInnerRatio = getProperty("shape_ratio")?.toFloatOrNull()?.takeIf { it in .1f.. .9f }
            ?: defaults.starInnerRatio,
    )
}

internal fun Properties.storeShapeOptions(options: ShapeOptions) {
    setProperty("shape_fill", options.fillMode.id.toString())
    setProperty("shape_w", options.strokeWidth.toString())
    setProperty("shape_aspect", options.keepAspect.toString())
    setProperty("shape_from_center", options.fromCenter.toString())
    setProperty("shape_radius", options.cornerRadius.toString())
    setProperty("shape_sides", options.polygonSides.toString())
    setProperty("shape_points", options.starPoints.toString())
    setProperty("shape_ratio", options.starInnerRatio.toString())
}
