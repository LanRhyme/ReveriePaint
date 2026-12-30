// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioLayerSoloSceneTest {
    private val host = StudioLayer(1, "Ink", true, false, 98, blend = LayerMode.Multiply)
    private val state = StudioState().apply {
        document = StudioDocument(32, 32, listOf(host), 0, false, false, false)
    }

    private fun soloPanel(width: Int = 420) = Panel(width, 220) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioLayerSoloPanel(state) { state.flipbook.display = it }
        }
    }

    @Test fun previewSwitchesBetweenStyledAndRawPixelsWithoutChangingTheLayer() {
        val display = FrameDisplay().toggleSolo(state.document, 0)
        state.flipbook.display = display
        soloPanel().use { panel ->
            panel.click(Res.string.action_cancel_all_effects)
            assertEquals(LayerSolo(host.id, raw = true), state.flipbook.display.solo)
            panel.click(Res.string.category_general)
            assertEquals(display, state.flipbook.display)
            panel.click(Res.string.layer_solo_exit)
            assertEquals(FrameDisplay(), state.flipbook.display)
        }
        assertSame(host, state.document.current)
    }

    @Test fun narrowPanelKeepsTheExitVisibleForAGroupAndItsDisabledMask() {
        val raw = runBlocking { getString(Res.string.action_cancel_all_effects) }
        for (mask in listOf(false, true)) {
            val group = LayerNode(LayerKind.Group, maskEnabled = false, maskSelected = mask)
            state.document = state.document.copy(layers = listOf(host.copy(node = group)))
            state.flipbook.display = FrameDisplay().toggleSolo(state.document, 0)
            soloPanel(192).use { panel ->
                assertNull(panel.findControl {
                    it.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == raw } == true
                })
                panel.click(Res.string.layer_solo_exit)
                assertEquals(FrameDisplay(), state.flipbook.display)
            }
        }
    }

    @Test fun maskToolbarAndDetailsDispatchSoloWithoutApplyingTheMask() {
        val layer = host.copy(node = LayerNode(maskEnabled = false, maskSelected = true, maskLocked = true))
        state.document = state.document.copy(layers = listOf(layer))
        val commands = mutableListOf<Command>()
        for (details in listOf(false, true)) {
            val close: (() -> Unit)? = if (details) ({}) else null
            Panel(420, 840) {
                RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
                    StudioLayerPanel(state, commands::add, { fail("Unexpected edit: $it") }, close)
                }
            }.use { panel ->
                panel.click(Res.string.layer_solo_mask)
                assertEquals(Command.SoloLayer, commands.single())
                commands.clear()
            }
        }
    }
}
