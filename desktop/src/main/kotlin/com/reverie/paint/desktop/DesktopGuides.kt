// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.CompositionGuidesCodec
import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.FISHEYE_SNAP_CENTER_RAY
import com.reverie.paint.model.FISHEYE_SNAP_CURVES
import com.reverie.paint.model.FisheyeGuideGeometry
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.SymmetryType
import com.reverie.paint.studio.StudioGuides
import java.util.Properties

internal fun Properties.restoreGuides(): StudioGuides {
    fun number(key: String, initial: Float, range: ClosedFloatingPointRange<Float>) =
        getProperty(key)?.toFloatOrNull()?.takeIf { it in range } ?: initial
    fun anchor(key: String) = number(key, .5f, 0f..1f)
    fun flag(key: String, initial: Boolean = false) = getProperty(key)?.toBooleanStrictOrNull() ?: initial
    fun count(key: String, initial: Int, range: IntRange) =
        getProperty(key)?.toIntOrNull()?.takeIf { it in range } ?: initial
    fun curves(key: String) = FisheyeGuideGeometry.normalizeCurveCount(count(key, 11, 5..25))
    val mode = GuideMode.entries.firstOrNull { it.name == getProperty("guide_mode") } ?: GuideMode.OFF
    val fish = flag("guide_fisheye")
    val space = !fish && flag("guide_3d")
    val guide = DrawingGuideConfig(
        mode = mode,
        assistedDrawing = flag("guide_assist") && !(mode == GuideMode.PERSPECTIVE && space),
        opacity = number("guide_opacity", .5f, .05f..1f),
        gridSize = number("guide_spacing", 48f, 8f..512f),
        gridOffsetX = anchor("guide_offset_x"),
        gridOffsetY = anchor("guide_offset_y"),
        gridRotationDeg = number("guide_angle", 0f, 0f..180f),
        perspectiveRayCount = count("guide_rays", 16, 2..96),
        perspective3d = space,
        perspectiveYawDeg = number("guide_yaw", 45f, -180f..180f),
        perspectivePitchDeg = number("guide_pitch", -20f, -85f..85f),
        perspectiveRollDeg = number("guide_roll", 0f, -90f..90f),
        perspectiveFovDeg = number("guide_fov", 60f, 20f..110f),
        perspectiveGridDensity = count("guide_density", 12, 4..24),
        perspectiveShowGround = flag("guide_ground", true),
        perspectiveShowCube = flag("guide_cube", true),
        perspectiveFisheye = fish,
        fisheyeCenterX = number("fisheye_center_x", .5f, 0.02f..0.98f),
        fisheyeCenterY = number("fisheye_center_y", .5f, 0.02f..0.98f),
        fisheyeRadius = number("fisheye_radius", .42f, .05f..1.5f),
        fisheyeHorizontalCount = curves("fisheye_horizontal"),
        fisheyeVerticalCount = curves("fisheye_vertical"),
        fisheyeRayCount = count("fisheye_rays", 24, 4..48),
        fisheyeSnapTarget = if (getProperty("fisheye_snap")?.toIntOrNull() == FISHEYE_SNAP_CENTER_RAY) {
            FISHEYE_SNAP_CENTER_RAY
        } else FISHEYE_SNAP_CURVES,
        symmetryType = SymmetryType.entries.firstOrNull { it.name == getProperty("symmetry_type") }
            ?: SymmetryType.VERTICAL,
        symmetryCenterX = anchor("symmetry_x"),
        symmetryCenterY = anchor("symmetry_y"),
        symmetryRotationDeg = number("symmetry_angle", 0f, 0f..360f),
        symmetryRayCount = count("symmetry_rays", 8, 2..36),
    )
    val points = getProperty("guide_vanishing_points")?.takeIf { it.length <= 128 }
        ?.split(';')?.takeIf { it.size in 1..3 }?.mapNotNull { pair ->
            val x = pair.substringBefore(',').toFloatOrNull()?.takeIf { it.isFinite() }
            val y = pair.substringAfter(',', "").toFloatOrNull()?.takeIf { it.isFinite() }
            if (x != null && y != null) Point2D(x, y) else null
        }.orEmpty()
    return StudioGuides(
        guide, CompositionGuidesCodec.decode(getProperty("composition_guides")), number("guide_horizon", .5f, 0f..1f),
        linesVisible = getProperty("drawing_guide_lines_visible")?.toBooleanStrictOrNull() ?: true,
        vanishingPoints = if (!containsKey("guide_vanishing_points") && mode == GuideMode.PERSPECTIVE) {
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
        setProperty("guide_3d", perspective3d.toString())
        setProperty("guide_yaw", perspectiveYawDeg.toString())
        setProperty("guide_pitch", perspectivePitchDeg.toString())
        setProperty("guide_roll", perspectiveRollDeg.toString())
        setProperty("guide_fov", perspectiveFovDeg.toString())
        setProperty("guide_density", perspectiveGridDensity.toString())
        setProperty("guide_ground", perspectiveShowGround.toString())
        setProperty("guide_cube", perspectiveShowCube.toString())
        setProperty("guide_fisheye", perspectiveFisheye.toString())
        setProperty("fisheye_center_x", fisheyeCenterX.toString())
        setProperty("fisheye_center_y", fisheyeCenterY.toString())
        setProperty("fisheye_radius", fisheyeRadius.toString())
        setProperty("fisheye_horizontal", fisheyeHorizontalCount.toString())
        setProperty("fisheye_vertical", fisheyeVerticalCount.toString())
        setProperty("fisheye_rays", fisheyeRayCount.toString())
        setProperty("fisheye_snap", fisheyeSnapTarget.toString())
        setProperty("symmetry_type", symmetryType.name)
        setProperty("symmetry_x", symmetryCenterX.toString())
        setProperty("symmetry_y", symmetryCenterY.toString())
        setProperty("symmetry_angle", symmetryRotationDeg.toString())
        setProperty("symmetry_rays", symmetryRayCount.toString())
    }
}
