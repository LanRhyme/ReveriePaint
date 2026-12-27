// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.panels

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.deleteStoredSelectionAction
import com.reverie.paint.core.loadStoredSelectionAction
import com.reverie.paint.core.renameStoredSelectionAction
import com.reverie.paint.core.saveCurrentSelectionAction
import com.reverie.paint.core.updateStoredSelectionAction
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.studio.PaintingSavedSelection
import com.reverie.paint.studio.PaintingSavedSelectionsPopup
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.selection_default_name
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.painting.TextInputGuard
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SavedSelectionsPopup(
    vm: PaintViewModel,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saved = vm.savedSelections
    val items = remember(saved) { saved.map { PaintingSavedSelection(it.id, it.name, it.thumbnail?.asImageBitmap()) } }
    val defaultName = stringResource(Res.string.selection_default_name, items.size + 1)
    val maxPopupWidth = (LocalConfiguration.current.screenWidthDp - 24).coerceAtLeast(220).dp
    PaintingSavedSelectionsPopup(
        items = items,
        hasSelection = vm.hasSelection,
        onSave = { vm.saveCurrentSelectionAction(defaultName) },
        onLoad = vm::loadStoredSelectionAction,
        onRename = vm::renameStoredSelectionAction,
        onUpdate = vm::updateStoredSelectionAction,
        onDelete = vm::deleteStoredSelectionAction,
        onDismiss = onDismiss,
        modifier = modifier.reportUiSlot(vm, UiPanelSlot.SAVED_SELECTIONS_POPUP).widthIn(max = maxPopupWidth),
        textInputGuard = { TextInputGuard(vm) },
    )
}
