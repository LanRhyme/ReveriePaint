// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.CompositionGuidesCodec
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.SymmetryType
import com.reverie.paint.studio.StudioGuides
import java.util.Properties

internal fun Properties.restoreGuides(): StudioGuides {
    fun number(key: String, initial: Float, range: ClosedFloatingPointRange<Float>) =
        getProperty(key)?.toFloatOrNull()?.takeIf { it in range } ?: initial
    fun anchor(key: String) = number(key, .5f, 0.01f..0.99f)
    val guide = DrawingGuideConfig(
        mode = GuideMode.entries.firstOrNull { it.name == getProperty("guide_mode") } ?: GuideMode.OFF,
        assistedDrawing = getProperty("guide_assist")?.toBooleanStrictOrNull() ?: true,
        opacity = number("guide_opacity", .5f, .05f..1f),
        gridSize = number("guide_spacing", 48f, 8f..512f),
        gridOffsetX = anchor("guide_offset_x"),
        gridOffsetY = anchor("guide_offset_y"),
        gridRotationDeg = number("guide_angle", 0f, 0f..180f),
        perspectiveRayCount = getProperty("guide_rays")?.toIntOrNull()?.takeIf { it in 6..36 } ?: 16,
        symmetryType = SymmetryType.entries.firstOrNull { it.name == getProperty("symmetry_type") }
            ?: SymmetryType.VERTICAL,
        symmetryCenterX = anchor("symmetry_x"),
        symmetryCenterY = anchor("symmetry_y"),
        symmetryRotationDeg = number("symmetry_angle", 0f, 0f..360f),
        symmetryRayCount = getProperty("symmetry_rays")?.toIntOrNull()?.takeIf { it in 2..36 } ?: 8,
    )
    return StudioGuides(
        guide, CompositionGuidesCodec.decode(getProperty("composition_guides")), number("guide_horizon", .5f, 0f..1f),
    )
}

internal fun Properties.storeGuides(settings: StudioGuides) {
    setProperty("composition_guides", CompositionGuidesCodec.encode(settings.composition))
    setProperty("guide_horizon", settings.horizon.toString())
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
