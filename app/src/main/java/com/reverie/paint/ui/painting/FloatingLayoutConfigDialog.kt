// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.runtime.Composable
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.applyFloatingLayout
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.TopBarActions
import com.reverie.paint.studio.PaintingFloatingLayout
import com.reverie.paint.ui.theme.Theme

@Composable
fun FloatingLayoutConfigDialog(
    vm: PaintViewModel,
    initial: FloatingUiConfig = vm.floatingUiConfig,
    onConfirm: (FloatingUiConfig) -> Unit = vm::applyFloatingLayout,
    onDismiss: () -> Unit,
) {
    PaintingFloatingLayout(
        initial = initial,
        onConfirm = { onConfirm(it.copy(topBarActionIds = TopBarActions.normalize(it.topBarActionIds))) },
        onDismiss = onDismiss,
        canvasBackground = Theme.current.canvasBg,
    ) { draft, modifier ->
        TopBarActionEditor(vm, draft, modifier)
    }
}
