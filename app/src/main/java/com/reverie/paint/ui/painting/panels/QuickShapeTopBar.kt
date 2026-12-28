/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerId
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.cancelQuickShape
import com.reverie.paint.core.commitQuickShape
import com.reverie.paint.core.rotateQuickShapeBy
import com.reverie.paint.core.scaleQuickShapeBy
import com.reverie.paint.core.snapQuickShapeToAngle
import com.reverie.paint.core.updateQuickShapeCurvedContourEnabled
import com.reverie.paint.core.updateQuickShapePreview
import com.reverie.paint.studio.PaintingQuickShapeBar
import com.reverie.paint.studio.QuickShapeBarStyle
import com.reverie.paint.studio.ShapeEdit
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme

internal fun quickShapeBarStyle() = QuickShapeBarStyle(
    Morandi.panel, Morandi.panelHi, Morandi.accent, Morandi.onAccent, Morandi.text, Morandi.subText,
    Theme.corners.panel, Theme.corners.sm,
)

@Composable
fun QuickShapeTopBar(
    vm: PaintViewModel,
    modifier: Modifier = Modifier,
    reshapeHeld: Boolean = false,
    onReshapePointer: (PointerId?) -> Unit = {},
) {
    val type = remember(vm) { derivedStateOf { vm.activeQuickShape?.type } }.value ?: return
    val curved by remember(vm) { derivedStateOf { vm.activeQuickShape?.contourCurved == true } }
    PaintingQuickShapeBar(
        type = type, boxHandles = vm.quickShapeBoxHandlesEnabled, contour = vm.quickShapeContourEnabled,
        curved = curved, committing = vm.quickShapeCommitting, reshapeHeld = reshapeHeld,
        onReshapePointer = onReshapePointer, style = quickShapeBarStyle(),
        onKeep = vm::cancelQuickShape, onAccept = { vm.commitQuickShape() },
        onAction = vm::applyQuickShapeEdit, modifier = modifier,
    )
}

private fun PaintViewModel.applyQuickShapeEdit(action: ShapeEdit) {
    val shape = activeQuickShape ?: return
    when (action) {
        ShapeEdit.Horizontal -> snapQuickShapeToAngle(0f)
        ShapeEdit.Vertical -> snapQuickShapeToAngle(90f)
        ShapeEdit.Diagonal -> snapQuickShapeToAngle(45f)
        ShapeEdit.Smaller -> scaleQuickShapeBy(.8f)
        ShapeEdit.Larger -> scaleQuickShapeBy(1.25f)
        ShapeEdit.Counterclockwise -> rotateQuickShapeBy(-15f)
        ShapeEdit.Clockwise -> rotateQuickShapeBy(15f)
        else -> {
            if (action == ShapeEdit.Straight || action == ShapeEdit.Curved) {
                updateQuickShapeCurvedContourEnabled(action == ShapeEdit.Curved)
            }
            activeQuickShape = action.transform(shape)
            updateQuickShapePreview()
        }
    }
}
