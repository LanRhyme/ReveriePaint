/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting

import androidx.compose.runtime.Composable
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.executeCanvasEditAction
import com.reverie.paint.studio.PaintingCanvasEditMenu

@Composable
internal fun CanvasEditMenu(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    onCustomize: () -> Unit,
    visible: Boolean = true,
) {
    PaintingCanvasEditMenu(
        actions = vm.canvasEditMenuActions,
        anchor = vm.quickMenuAnchor,
        capabilities = vm.canvasEditCapabilities,
        busy = vm.canvasEditBusy,
        clipboardAvailable = vm.canvasClipboardAvailable,
        hasSelection = vm.hasSelection,
        onAction = vm::executeCanvasEditAction,
        onDismiss = onDismiss,
        onCustomize = onCustomize,
        visible = visible,
        hoverIndex = vm.quickMenuHoverIndex,
    )
}
