// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.canvas

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.reverie.paint.core.*
import com.reverie.paint.model.UiPanelSlot
import com.reverie.paint.studio.PaintingUndoScrubBar
import com.reverie.paint.ui.components.reportUiSlot
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Morandi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.delay

/** CanvasTouchView touch and transform flags are not observable by Compose. */
@Composable
fun UndoScrubBar(vm: PaintViewModel, hazeState: HazeState?, modifier: Modifier = Modifier) {
    if (!vm.undoBarEnabled) return
    val history = vm.historySession
    LaunchedEffect(history, history.visible) {
        while (history.visible) {
            delay(250L)
            if (!vm.canShowUndoBar()) {
                history.hide()
                break
            }
        }
    }
    PaintingUndoScrubBar(
        history, vm::scrubTo, vm::onUndoBarActivity, modifier,
        slot = Modifier.reportUiSlot(vm, UiPanelSlot.UNDO_SCRUB_BAR),
        surface = if (vm.blurBackground && hazeState != null) {
            Modifier.hazeEffect(state = hazeState, style = Glass.popupStyle(vm.popupPanelOpacity))
        } else {
            Modifier.background(Morandi.panel.copy(alpha = vm.popupPanelOpacity))
        },
    )
}
