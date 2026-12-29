// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.ShapeFillMode
import com.reverie.paint.model.ShapePivot
import com.reverie.paint.model.ShapeType
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoDropdownMenu
import top.reverienook.revo.ui.RevoDropdownMenuItem
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme

/** Tool preferences are independent of the current brush and the host's in-progress geometry. */
data class ShapeOptions(
    val fillMode: ShapeFillMode = ShapeFillMode.STROKE,
    val strokeWidth: Float = 4f,
    val keepAspect: Boolean = false,
    val fromCenter: Boolean = false,
    val cornerRadius: Float = 16f,
    val polygonSides: Int = 5,
    val starPoints: Int = 5,
    val starInnerRatio: Float = .5f,
) {
    fun filled(type: ShapeType) = type.supportsFill && fillMode == ShapeFillMode.FILL
}

val ShapeType.hasNodes get() = this == ShapeType.POLYGON || this == ShapeType.POLYLINE || this == ShapeType.BEZIER
val ShapeType.isBox get() = this == ShapeType.RECT || this == ShapeType.ROUNDED_RECT || this == ShapeType.ELLIPSE
private val ShapeType.supportsFill get() = this != ShapeType.LINE && this != ShapeType.POLYLINE

internal val ShapeType.icon get() = when (this) {
    ShapeType.LINE -> Res.drawable.ic_minus
    ShapeType.RECT, ShapeType.ROUNDED_RECT -> Res.drawable.ic_rect
    ShapeType.ELLIPSE -> Res.drawable.ic_ellipse
    ShapeType.REGULAR_POLYGON -> Res.drawable.ic_triangle
    ShapeType.STAR -> Res.drawable.ic_star
    ShapeType.POLYLINE -> Res.drawable.ic_line
    ShapeType.POLYGON -> Res.drawable.ic_polyline
    ShapeType.BEZIER -> Res.drawable.ic_shape_bezier
}

private val ShapeType.title get() = when (this) {
    ShapeType.LINE -> Res.string.shape_type_line
    ShapeType.RECT -> Res.string.shape_type_rect
    ShapeType.ROUNDED_RECT -> Res.string.shape_type_round_rect
    ShapeType.ELLIPSE -> Res.string.shape_type_ellipse
    ShapeType.REGULAR_POLYGON -> Res.string.shape_type_regular_poly
    ShapeType.STAR -> Res.string.shape_type_star
    ShapeType.POLYLINE -> Res.string.shape_type_polyline
    ShapeType.POLYGON -> Res.string.shape_type_polygon
    ShapeType.BEZIER -> Res.string.shape_type_bezier
}

/** The host owns document commits and preference writes. Geometry and controls are shared. */
@Composable
fun PaintingShapePanel(
    state: PaintingShapeState,
    onType: (ShapeType) -> Unit,
    onChange: (ShapeOptions) -> Unit,
    onUndoNode: () -> Unit,
    onDuplicate: () -> Unit,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
    onPivotChange: () -> Unit = {},
) {
    val type = state.type
    val options = state.options
    var propsOpen by remember { mutableStateOf(false) }
    val stroke = !options.filled(type)
    val hasProps = stroke || type == ShapeType.ROUNDED_RECT || type == ShapeType.REGULAR_POLYGON ||
        type == ShapeType.STAR
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PaintingToolBubbleDropdown(
                iconPainter = { painterResource(it) },
                items = ShapeType.entries.map { PaintingToolItem(it, it.icon, stringResource(it.title)) },
                selected = type, onSelect = onType,
            )
            if (type.supportsFill) {
                PaintingToolBubbleDropdown(
                    iconPainter = { painterResource(it) },
                    items = listOf(
                        PaintingToolItem(
                            ShapeFillMode.STROKE, Res.drawable.ic_shape_stroke, stringResource(Res.string.shape_style_stroke),
                        ),
                        PaintingToolItem(
                            ShapeFillMode.FILL, Res.drawable.ic_shape_fill, stringResource(Res.string.shape_style_fill),
                        ),
                    ),
                    selected = if (stroke) ShapeFillMode.STROKE else ShapeFillMode.FILL,
                    onSelect = { onChange(options.copy(fillMode = it)) },
                )
            }
            if (type.isBox) {
                val label = if (type == ShapeType.ELLIPSE) Res.string.shape_perfect_circle
                    else Res.string.shape_keep_aspect
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_link), label = stringResource(label),
                    modifier = Modifier.semantics { selected = options.keepAspect }, active = options.keepAspect,
                    onClick = { onChange(options.copy(keepAspect = !options.keepAspect)) },
                )
            }
            if (type.hasNodes) ShapeNodeControls(state, onUndoNode) else {
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_focus_view),
                    label = stringResource(Res.string.shape_from_center_short),
                    description = stringResource(Res.string.shape_from_center),
                    modifier = Modifier.semantics { selected = options.fromCenter }, active = options.fromCenter,
                    onClick = { onChange(options.copy(fromCenter = !options.fromCenter)) },
                )
            }
            if (type.isBox) ShapePivotMenu(state, onPivotChange)
            if (hasProps) {
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_sliders),
                    label = stringResource(if (propsOpen) Res.string.selection_collapse else Res.string.selection_props),
                    active = propsOpen, onClick = { propsOpen = !propsOpen },
                )
            }
            if (state.active) {
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_copy),
                    label = stringResource(Res.string.shape_duplicate),
                    enabled = if (type.hasNodes) state.nodes.size >= 2 else state.p1 != state.p2,
                    onClick = onDuplicate,
                )
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_check),
                    label = stringResource(Res.string.common_confirm), primary = true, onClick = onCommit,
                )
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_x),
                    label = stringResource(Res.string.cancel), danger = true, onClick = onCancel,
                )
            }
        }
        if (propsOpen && hasProps) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.widthIn(min = 260.dp, max = 340.dp)
                    .weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                if (stroke) {
                    PaintingToolAmount(
                        Res.string.shape_stroke_width, options.strokeWidth, 1..100,
                        { onChange(options.copy(strokeWidth = it)) }, labelWidth = 56.dp,
                    )
                }
                when (type) {
                    ShapeType.ROUNDED_RECT -> PaintingToolAmount(
                        Res.string.shape_corner_radius, options.cornerRadius, 0..120,
                        { onChange(options.copy(cornerRadius = it)) }, labelWidth = 56.dp,
                    )
                    ShapeType.REGULAR_POLYGON -> PaintingToolAmount(
                        Res.string.shape_polygon_sides, options.polygonSides.toFloat(), 3..16,
                        { onChange(options.copy(polygonSides = it.roundToInt())) }, unit = "", labelWidth = 56.dp,
                    )
                    ShapeType.STAR -> {
                        PaintingToolAmount(
                            Res.string.shape_star_points, options.starPoints.toFloat(), 3..12,
                            { onChange(options.copy(starPoints = it.roundToInt())) }, unit = "", labelWidth = 56.dp,
                        )
                        PaintingToolAmount(
                            Res.string.shape_star_inner_ratio, options.starInnerRatio * 100, 10..90,
                            { onChange(options.copy(starInnerRatio = it / 100f)) }, unit = "%", labelWidth = 56.dp,
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun ShapeNodeControls(state: PaintingShapeState, onUndoNode: () -> Unit) {
    val count = state.nodes.size
    if (count > 0) {
        PaintingToolActionButton(
            icon = painterResource(Res.drawable.ic_undo),
            label = stringResource(Res.string.selection_undo_point), onClick = onUndoNode,
        )
    }
    if (state.type != ShapeType.POLYGON) {
        PaintingToolActionButton(
            icon = painterResource(Res.drawable.ic_select_polygon),
            label = stringResource(Res.string.shape_close),
            modifier = Modifier.semantics { selected = state.closed },
            active = state.closed, onClick = { state.closed = !state.closed },
        )
    }
    Text(
        paintingPlural(Res.plurals.shape_node_count, count, count),
        color = RevoTheme.colors.subText, fontSize = 12.sp,
    )
}

@Composable
private fun ShapePivotMenu(state: PaintingShapeState, onChange: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (open) TrackToolPopup()
    fun select(pivot: ShapePivot) {
        state.pivot = pivot
        state.centeredCopy = false
        onChange()
        open = false
    }
    Box {
        PaintingToolActionButton(
            icon = painterResource(Res.drawable.ic_grid),
            label = stringResource(Res.string.shape_pivot),
            dropdown = true,
            active = open || state.effectivePivot != ShapePivot.AUTO,
            onClick = { open = !open },
        )
        RevoDropdownMenu(expanded = open, onDismissRequest = { open = false }, minWidth = 264.dp) {
            RevoDropdownMenuItem(
                text = stringResource(Res.string.shape_pivot_auto),
                selected = state.pivot == ShapePivot.AUTO && !state.centeredCopy,
                onClick = { select(ShapePivot.AUTO) },
            )
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ShapePivot.entries.drop(1).chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (pivot in row) {
                            RevoTextButton(
                                modifier = Modifier.weight(1f),
                                primary = state.effectivePivot == pivot,
                                onClick = { select(pivot) },
                            ) {
                                Text(stringResource(pivot.labelRes()), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun ShapePivot.labelRes() = when (this) {
    ShapePivot.AUTO -> Res.string.shape_pivot_auto
    ShapePivot.TOP_LEFT -> Res.string.shape_pivot_top_left
    ShapePivot.TOP -> Res.string.shape_pivot_top
    ShapePivot.TOP_RIGHT -> Res.string.shape_pivot_top_right
    ShapePivot.LEFT -> Res.string.shape_pivot_left
    ShapePivot.CENTER -> Res.string.shape_pivot_center
    ShapePivot.RIGHT -> Res.string.shape_pivot_right
    ShapePivot.BOTTOM_LEFT -> Res.string.shape_pivot_bottom_left
    ShapePivot.BOTTOM -> Res.string.shape_pivot_bottom
    ShapePivot.BOTTOM_RIGHT -> Res.string.shape_pivot_bottom_right
}
