// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.ShapeFillMode
import com.reverie.paint.model.ShapeType
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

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

/** The host supplies actions that depend on editing a live path or a draggable pivot. */
@Composable
fun PaintingShapePanel(
    type: ShapeType,
    onType: (ShapeType) -> Unit,
    options: ShapeOptions,
    onChange: (ShapeOptions) -> Unit,
    types: List<ShapeType> = ShapeType.entries,
    nodes: @Composable () -> Unit = {},
    pivot: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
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
                items = types.map { PaintingToolItem(it, it.icon, stringResource(it.title)) },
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
            if (type.hasNodes) nodes() else {
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_focus_view),
                    label = stringResource(Res.string.shape_from_center_short),
                    description = stringResource(Res.string.shape_from_center),
                    modifier = Modifier.semantics { selected = options.fromCenter }, active = options.fromCenter,
                    onClick = { onChange(options.copy(fromCenter = !options.fromCenter)) },
                )
            }
            if (type.isBox) pivot()
            if (hasProps) {
                PaintingToolActionButton(
                    icon = painterResource(Res.drawable.ic_sliders),
                    label = stringResource(if (propsOpen) Res.string.selection_collapse else Res.string.selection_props),
                    active = propsOpen, onClick = { propsOpen = !propsOpen },
                )
            }
            actions()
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
