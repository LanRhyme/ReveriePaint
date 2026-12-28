// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.CompositionGuidesCodec
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.SymmetryType
import com.reverie.paint.studio.StudioGuides
import java.util.Properties

internal fun Properties.restoreGuides(): StudioGuides {
    fun number(key: String, initial: Float, range: ClosedFloatingPointRange<Float>) =
        getProperty(key)?.toFloatOrNull()?.takeIf { it in range } ?: initial
    fun anchor(key: String) = number(key, .5f, 0f..1f)
    val guide = DrawingGuideConfig(
        mode = GuideMode.entries.firstOrNull { it.name == getProperty("guide_mode") } ?: GuideMode.OFF,
        assistedDrawing = getProperty("guide_assist")?.toBooleanStrictOrNull() ?: false,
        opacity = number("guide_opacity", .5f, .05f..1f),
        gridSize = number("guide_spacing", 48f, 8f..512f),
        gridOffsetX = anchor("guide_offset_x"),
        gridOffsetY = anchor("guide_offset_y"),
        gridRotationDeg = number("guide_angle", 0f, 0f..180f),
        perspectiveRayCount = getProperty("guide_rays")?.toIntOrNull()?.takeIf { it in 2..96 } ?: 16,
        symmetryType = SymmetryType.entries.firstOrNull { it.name == getProperty("symmetry_type") }
            ?: SymmetryType.VERTICAL,
        symmetryCenterX = anchor("symmetry_x"),
        symmetryCenterY = anchor("symmetry_y"),
        symmetryRotationDeg = number("symmetry_angle", 0f, 0f..360f),
        symmetryRayCount = getProperty("symmetry_rays")?.toIntOrNull()?.takeIf { it in 2..36 } ?: 8,
    )
    val points = getProperty("guide_vanishing_points")?.takeIf { it.length <= 128 }
        ?.split(';')?.takeIf { it.size in 1..3 }?.mapNotNull { pair ->
            val x = pair.substringBefore(',').toFloatOrNull()?.takeIf { it in 0f..1f }
            val y = pair.substringAfter(',', "").toFloatOrNull()?.takeIf { it in 0f..1f }
            if (x != null && y != null) Point2D(x, y) else null
        }.orEmpty()
    return StudioGuides(
        guide, CompositionGuidesCodec.decode(getProperty("composition_guides")), number("guide_horizon", .5f, 0f..1f),
        linesVisible = getProperty("drawing_guide_lines_visible")?.toBooleanStrictOrNull() ?: true,
        vanishingPoints = if (points.isEmpty() && guide.mode == GuideMode.PERSPECTIVE) {
            // Preserve the single origin from projects created before multiple vanishing points.
            listOf(Point2D(guide.gridOffsetX, guide.gridOffsetY))
        } else points,
    )
}

internal fun Properties.storeGuides(settings: StudioGuides) {
    setProperty("composition_guides", CompositionGuidesCodec.encode(settings.composition))
    setProperty("guide_horizon", settings.horizon.toString())
    setProperty("drawing_guide_lines_visible", settings.linesVisible.toString())
    setProperty("guide_vanishing_points", settings.vanishingPoints.joinToString(";") { "${it.x},${it.y}" })
    with(settings.config) {
        setProperty("guide_mode", mode.name)
        setProperty("guide_assist", assistedDrawing.toString())
        setProperty("guide_opacity", opacity.toString())
        setProperty("guide_spacing", gridSize.toString())
        setProperty("guide_offset_x", gridOffsetX.toString())
        setProperty("guide_offset_y", gridOffsetY.toString())
        setProperty("guide_angle", gridRotationDeg.toString())
        setProperty("guide_rays", perspectiveRayCount.toString())
        setProperty("symmetry_type", symmetryType.name)
        setProperty("symmetry_x", symmetryCenterX.toString())
        setProperty("symmetry_y", symmetryCenterY.toString())
        setProperty("symmetry_angle", symmetryRotationDeg.toString())
        setProperty("symmetry_rays", symmetryRayCount.toString())
    }
}
