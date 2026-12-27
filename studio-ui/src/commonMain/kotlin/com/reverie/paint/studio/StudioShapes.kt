// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import com.reverie.paint.model.ShapeType
import kotlin.math.roundToInt

private val shapeTools = mapOf(
    StudioTool.Line to ShapeType.LINE,
    StudioTool.Rectangle to ShapeType.RECT,
    StudioTool.RoundedRectangle to ShapeType.ROUNDED_RECT,
    StudioTool.Ellipse to ShapeType.ELLIPSE,
    StudioTool.RegularPolygon to ShapeType.REGULAR_POLYGON,
    StudioTool.Star to ShapeType.STAR,
)

private val desktopShapes = shapeTools.values.toList()
val StudioTool.shapeType: ShapeType? get() = shapeTools[this]
internal val StudioState.shapeWidthText: String get() = shapeOptions.strokeWidth.roundToInt().toString() + " px"

@Composable
internal fun StudioShapePanel(state: StudioState) {
    val type = state.tool.shapeType ?: return
    StudioToolPanel(state, { state.shapeOffset }, { state.shapeOffset = it }) {
        PaintingShapePanel(
            type = type, onType = { next -> state.tool = shapeTools.entries.first { it.value == next }.key },
            options = state.shapeOptions, onChange = { state.shapeOptions = it }, types = desktopShapes,
        )
    }
}
