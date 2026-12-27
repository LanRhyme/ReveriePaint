// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.runtime.Composable
import com.reverie.paint.core.*
import com.reverie.paint.model.Tool
import com.reverie.paint.studio.PaintingSelectionToolbar

@Composable
internal fun SelectionToolbar(vm: PaintViewModel, tool: Tool, propsOpen: Boolean, onToggleProps: () -> Unit) {
    PaintingSelectionToolbar(
        mode = vm.selectionMode,
        onMode = vm::updateSelectionMode,
        onInvert = vm::invertSelectionAction,
        onErase = vm::eraseSelectedPixels,
        onDeselect = vm::clearSelectionAction,
        canErase = vm.canEraseSelectedPixels(),
        onCopyOrCut = vm::copyOrCutSelection,
        onSave = {
            vm.discardTransientTransformSelection()
            vm.savedSelectionsPopupOpen = !vm.savedSelectionsPopupOpen
        },
        saveOpen = vm.savedSelectionsPopupOpen,
        lassoMode = vm.lassoSubMode,
        onLassoMode = if (tool == Tool.LASSO) vm::updateLassoSubMode else null,
        propsOpen = propsOpen,
        onToggleProps = if (tool == Tool.MAGICWAND || tool == Tool.SELECT_SIMILAR) onToggleProps else null,
    )
}
