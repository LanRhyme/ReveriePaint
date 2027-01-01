// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.Test
import kotlin.test.assertEquals

class PaintingAnchorPopupSceneTest {
    @Test fun noMotionMenuIsReadyInTheFirstCompositionAndDoesNotBlockTheNextClick() {
        val expanded = mutableStateOf(false)
        val frames = mutableListOf<Pair<Boolean, Float>>()
        PaintingPanelSceneTest.Panel(240, 200) {
            RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                val state = rememberPaintingAnchorPopupState(expanded.value)
                val frame = state.mounted to state.progress.value
                SideEffect { frames += frame }
            }
        }.use { panel ->
            repeat(3) {
                for (open in listOf(true, false)) {
                    frames.clear()
                    expanded.value = open
                    panel.settleDialog()
                    assertEquals(open to if (open) 1f else 0f, frames.first())
                }
            }
        }
    }
}
