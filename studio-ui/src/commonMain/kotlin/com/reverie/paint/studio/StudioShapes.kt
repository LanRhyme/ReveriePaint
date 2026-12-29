// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.Composable
import com.reverie.paint.model.ShapeType
import kotlin.math.roundToInt

internal val ShapeType.studioTool: StudioTool get() = when (this) {
    ShapeType.LINE -> StudioTool.Line
    ShapeType.RECT -> StudioTool.Rectangle
    ShapeType.ROUNDED_RECT -> StudioTool.RoundedRectangle
    ShapeType.ELLIPSE -> StudioTool.Ellipse
    ShapeType.REGULAR_POLYGON -> StudioTool.RegularPolygon
    ShapeType.STAR -> StudioTool.Star
    ShapeType.POLYLINE -> StudioTool.Polyline
    ShapeType.POLYGON -> StudioTool.Polygon
    ShapeType.BEZIER -> StudioTool.Bezier
}

private val shapeTools = ShapeType.entries.associateBy { it.studioTool }
val StudioTool.shapeType: ShapeType? get() = shapeTools[this]
internal val StudioState.shapeWidthText: String get() = shapeOptions.strokeWidth.roundToInt().toString() + " px"

@Composable
internal fun StudioShapePanel(state: StudioState) {
    if (state.tool.shapeType == null) return
    StudioToolPanel(state, { state.shapeOffset }, { state.shapeOffset = it }) {
        PaintingShapePanel(
            state = state.shape,
            onType = { state.tool = it.studioTool },
            onChange = { state.shapeOptions = it },
            onUndoNode = state::undoShapeNode,
            onDuplicate = state::duplicateShape,
            onCommit = state::commitShape,
            onCancel = state::cancelShape,
        )
    }
}
