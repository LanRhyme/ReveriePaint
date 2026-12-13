/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.model.BackKeyAction
import com.reverie.paint.model.CompositionGuide
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.QuickShapeType
import com.reverie.paint.model.ShapeFillMode
import com.reverie.paint.model.ShapeType
import com.reverie.paint.model.SymmetryType
import com.reverie.paint.model.Tool
import com.reverie.paint.model.ToolGroup

@StringRes
fun ToolGroup.labelRes(): Int = when (this) {
    ToolGroup.BRUSH -> R.string.tool_group_brush
    ToolGroup.FILL -> R.string.tool_group_fill
    ToolGroup.SHAPES -> R.string.tool_group_shapes
    ToolGroup.SELECTION -> R.string.tool_group_selection
    ToolGroup.TRANSFORM -> R.string.tool_group_transform
    ToolGroup.VIEW -> R.string.tool_group_view
    ToolGroup.OTHER -> R.string.tool_group_other
}

@StringRes
fun Tool.labelRes(): Int = when (this) {
    Tool.BRUSH -> R.string.tool_brush
    Tool.ERASER -> R.string.tool_eraser
    Tool.SMUDGE -> R.string.tool_smudge
    Tool.FILL -> R.string.tool_fill
    Tool.ENCLOSE_FILL -> R.string.tool_enclose_fill
    Tool.GRADIENT -> R.string.tool_gradient
    Tool.SHAPES -> R.string.tool_shapes
    Tool.SELECT_RECT -> R.string.tool_select_rect
    Tool.SELECT_ELLIPSE -> R.string.tool_select_ellipse
    Tool.SELECT_POLYGON -> R.string.tool_select_polygon
    Tool.LASSO -> R.string.tool_lasso
    Tool.MAGICWAND -> R.string.tool_magicwand
    Tool.SELECT_SIMILAR -> R.string.tool_select_similar
    Tool.TRANSFORM -> R.string.tool_transform
    Tool.CROP -> R.string.tool_crop
    Tool.PICKER -> R.string.tool_picker
    Tool.TEXT -> R.string.tool_text
    Tool.LIQUIFY -> R.string.tool_liquify
    Tool.MEASURE -> R.string.tool_measure
    Tool.REFERENCE -> R.string.tool_reference
    Tool.SHORTCUT -> R.string.tool_quick_action
    Tool.QUICK_BRUSH -> R.string.tool_quick_brush
    Tool.QUICK_COLOR -> R.string.tool_quick_color
    Tool.QUICK_OKLCH -> R.string.tool_quick_oklch
    Tool.QUICK_LAYER -> R.string.tool_quick_layer
    Tool.COUNTDOWN -> R.string.countdown_title
    Tool.DRAWING_GUIDE -> R.string.guide_title
    Tool.SYMMETRY -> R.string.tool_symmetry
    Tool.PERSPECTIVE -> R.string.tool_perspective
    Tool.SHADING_ASSIST -> R.string.shading_assist_title
    Tool.PANEL -> R.string.tool_panel
    Tool.PLUGIN -> R.string.plugin_tool_title
    Tool.PAN -> R.string.tool_pan
    Tool.ZOOM -> R.string.tool_zoom
}

@StringRes
fun BackKeyAction.labelRes(): Int = when (this) {
    BackKeyAction.NONE -> R.string.settings_back_key_none
    BackKeyAction.OPEN_SETTINGS -> R.string.settings_back_key_open_settings
    BackKeyAction.EXIT -> R.string.settings_back_key_exit
}

@StringRes
fun com.reverie.paint.model.UiAnimationSpeed.labelRes(): Int = when (this) {
    com.reverie.paint.model.UiAnimationSpeed.NORMAL -> R.string.settings_anim_speed_normal
    com.reverie.paint.model.UiAnimationSpeed.FAST -> R.string.settings_anim_speed_fast
    com.reverie.paint.model.UiAnimationSpeed.OFF -> R.string.settings_anim_speed_off
}

val ToolGroup.displayName: String
    @Composable
    get() = stringResource(labelRes())

val Tool.displayName: String
    @Composable
    get() = stringResource(labelRes())

@Composable
fun Tool.annotatedName(vm: com.reverie.paint.core.PaintViewModel): String {
    if (this == Tool.DRAWING_GUIDE) {
        val modeName = when (vm.drawingGuide.mode) {
            com.reverie.paint.model.GuideMode.OFF -> stringResource(R.string.guide_mode_off_short)
            com.reverie.paint.model.GuideMode.GRID_2D -> stringResource(R.string.guide_mode_2d_grid)
            com.reverie.paint.model.GuideMode.ISOMETRIC -> stringResource(R.string.guide_mode_isometric)
            com.reverie.paint.model.GuideMode.PERSPECTIVE -> stringResource(R.string.guide_mode_perspective)
            com.reverie.paint.model.GuideMode.SYMMETRY -> stringResource(R.string.guide_mode_symmetry)
        }
        return "${stringResource(R.string.guide_title)} ($modeName)"
    }
    return displayName
}

internal val Tool.isWindowOrGuideToggle: Boolean
    get() = this == Tool.REFERENCE || this == Tool.SHORTCUT || this == Tool.QUICK_BRUSH ||
        this == Tool.QUICK_COLOR || this == Tool.QUICK_OKLCH || this == Tool.QUICK_LAYER ||
        this == Tool.COUNTDOWN || this == Tool.DRAWING_GUIDE || this == Tool.SYMMETRY ||
        this == Tool.PERSPECTIVE || this == Tool.SHADING_ASSIST

/**
 * 形状工具的枚举 → 资源映射。`model/` 里不再保存展示文案，新增图元只需在这里补一项。
 */
@StringRes
fun ShapeType.labelRes(): Int = when (this) {
    ShapeType.LINE -> R.string.shape_type_line
    ShapeType.RECT -> R.string.shape_type_rect
    ShapeType.ROUNDED_RECT -> R.string.shape_type_round_rect
    ShapeType.ELLIPSE -> R.string.shape_type_ellipse
    ShapeType.REGULAR_POLYGON -> R.string.shape_type_regular_poly
    ShapeType.STAR -> R.string.shape_type_star
    ShapeType.POLYLINE -> R.string.shape_type_polyline
    ShapeType.POLYGON -> R.string.shape_type_polygon
    ShapeType.BEZIER -> R.string.shape_type_bezier
}

@StringRes
fun ShapeFillMode.labelRes(): Int = when (this) {
    ShapeFillMode.STROKE -> R.string.shape_style_stroke
    ShapeFillMode.FILL -> R.string.shape_style_fill
    ShapeFillMode.STROKE_AND_FILL -> R.string.shape_style_both
}

@StringRes
fun GuideMode.labelRes(): Int = when (this) {
    GuideMode.OFF -> R.string.guide_mode_off
    GuideMode.GRID_2D -> R.string.guide_mode_2d_grid
    GuideMode.ISOMETRIC -> R.string.guide_mode_isometric
    GuideMode.PERSPECTIVE -> R.string.guide_mode_perspective
    GuideMode.SYMMETRY -> R.string.guide_mode_symmetry
}

@StringRes
fun SymmetryType.labelRes(): Int = when (this) {
    SymmetryType.VERTICAL -> R.string.guide_symmetry_vertical
    SymmetryType.HORIZONTAL -> R.string.guide_symmetry_horizontal
    SymmetryType.ROTATIONAL -> R.string.guide_symmetry_rotational
    SymmetryType.KALEIDOSCOPE -> R.string.guide_symmetry_kaleidoscope
}

@StringRes
fun QuickShapeType.labelRes(): Int = when (this) {
    QuickShapeType.NONE -> R.string.common_none
    QuickShapeType.LINE -> R.string.quick_shape_line
    QuickShapeType.ARC -> R.string.quick_shape_arc
    QuickShapeType.CIRCLE -> R.string.quick_shape_circle
    QuickShapeType.ELLIPSE -> R.string.quick_shape_ellipse
    QuickShapeType.RECTANGLE -> R.string.quick_shape_rectangle
    QuickShapeType.TRIANGLE -> R.string.quick_shape_triangle
    QuickShapeType.CONTOUR -> R.string.quick_shape_contour
    QuickShapeType.QUADRILATERAL -> R.string.quick_shape_quad
    QuickShapeType.CURVE -> R.string.quick_shape_curve
}

@StringRes
fun CompositionGuide.labelRes(): Int = when (this) {
    CompositionGuide.NINE_GRID -> R.string.anim_guide_nine_grid
    CompositionGuide.CENTER -> R.string.anim_guide_center
    CompositionGuide.GOLDEN_RATIO -> R.string.anim_guide_golden_ratio
    CompositionGuide.DIAGONALS -> R.string.anim_guide_diagonals
    CompositionGuide.SAFE_FRAME -> R.string.anim_guide_safe_frame
    CompositionGuide.HORIZON -> R.string.anim_guide_horizon
}
