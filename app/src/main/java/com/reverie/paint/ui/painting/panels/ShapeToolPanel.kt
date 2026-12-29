/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import com.reverie.paint.core.*
import com.reverie.paint.studio.PaintingShapePanel
import dev.chrisbanes.haze.HazeState

@Composable
fun ShapeToolPanel(vm: PaintViewModel, hazeState: HazeState? = null) {
    val state = vm.shapeState
    val options = state.options
    ToolFloatPanel(vm = vm, hazeState = hazeState) {
        PaintingShapePanel(
            state = state, onType = state::switchType,
            onChange = { next ->
                if (options.fillMode != next.fillMode) vm.updateShapeFillMode(next.fillMode.id)
                if (options.strokeWidth != next.strokeWidth) vm.updateShapeStrokeWidth(next.strokeWidth.toDouble())
                if (options.keepAspect != next.keepAspect) vm.updateShapeKeepAspect(next.keepAspect)
                if (options.fromCenter != next.fromCenter) {
                    state.fromCenter = next.fromCenter
                    vm.saveToolOptions()
                }
                state.cornerRadius = next.cornerRadius
                state.polygonSides = next.polygonSides
                state.starPoints = next.starPoints
                state.starInnerRatio = next.starInnerRatio
            },
            onPivotChange = { vm.saveToolOptions() },
            onUndoNode = { vm.undoShapeNode() },
            onDuplicate = { vm.commitActiveShape(duplicate = true) },
            onCommit = { vm.commitActiveShape() },
            onCancel = { vm.cancelActiveShape() },
        )
    }
}
