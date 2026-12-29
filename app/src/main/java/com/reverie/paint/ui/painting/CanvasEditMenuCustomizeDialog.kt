/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting

import androidx.compose.runtime.Composable
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.updateCanvasEditMenuActions
import com.reverie.paint.studio.PaintingCanvasEditMenuCustomizeDialog

@Composable
internal fun CanvasEditMenuCustomizeDialog(vm: PaintViewModel, onDismiss: () -> Unit) {
    PaintingCanvasEditMenuCustomizeDialog(vm.canvasEditMenuActions, vm::updateCanvasEditMenuActions, onDismiss)
}
