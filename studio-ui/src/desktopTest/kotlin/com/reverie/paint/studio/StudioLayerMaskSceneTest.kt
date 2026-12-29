// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import com.reverie.paint.document.LayerNode
import com.reverie.paint.document.NodeAction
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.home.StudioTheme
import com.reverie.paint.studio.resources.*
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioLayerMaskSceneTest {
    private val edits = mutableListOf<LayerEdit>()
    private val host = StudioLayer(
        1, "Ink", true, false, 255,
        node = LayerNode(maskEnabled = true, maskSelected = true, maskName = "Edges"),
    )
    private val state = StudioState().apply {
        document = StudioDocument(64, 64, listOf(host), 0, false, false, false)
    }

    private fun panel() = Panel(400, 720) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioLayers(state, { fail("Unexpected $it") }, edits::add)
        }
    }

    private fun Panel.update(locked: Boolean, mask: Boolean = true, hostLocked: Boolean = false) {
        val layer = host.copy(locked = hostLocked, node = host.node.copy(maskLocked = locked, maskSelected = mask))
        state.document = state.document.copy(layers = listOf(layer))
        settleDialog()
    }

    private fun checkEdit(edit: LayerEdit) {
        assertEquals(edit, edits.single())
        edits.clear()
    }

    @Test fun toolbarAndBadgeAddressOnlyTheSelectedTarget() {
        panel().use { panel ->
            panel.click(Res.string.layer_op_alpha_lock)
            panel.click(Res.string.layer_op_lock_layer)
            checkEdit(LayerEdit.Node(0, NodeAction.LockMask, 1))
            panel.update(true)
            panel.click(Res.string.layer_unlock)
            checkEdit(LayerEdit.Node(0, NodeAction.LockMask, 0))
            panel.click(56f, panel.text("Ink").boundsInRoot.center.y)
            checkEdit(LayerEdit.Select(0))
            panel.update(true, mask = false)
            panel.text("Ink")
            panel.click(Res.string.layer_op_lock_layer)
            checkEdit(LayerEdit.Lock(0, true))
            panel.click(Res.string.layer_op_alpha_lock)
            checkEdit(LayerEdit.AlphaLock(0, true))
        }
    }

    @Test fun doubleClickingTheHostNameWhileMaskSelectedRenamesOnlyTheHost() {
        panel().use { panel ->
            val name = panel.text("Ink").boundsInRoot.center
            repeat(2) { panel.click(name.x, name.y) }
            panel.settleDialog()
            val field = panel.control { SemanticsActions.SetText in it }
            assertEquals("Ink", field.config[SemanticsProperties.EditableText].text)
            panel.type("Lines")
            panel.click(Res.string.confirm)
            checkEdit(LayerEdit.Rename(0, "Lines"))
        }
    }

    @Test fun maskOpacityKeypadEditsOnlyTheSelectedMaskOnConfirmation() {
        val layer = host.copy(opacity = 127, node = host.node.copy(maskOpacity = 203))
        state.document = state.document.copy(layers = listOf(layer))
        Panel(400, 720) {
            StudioTheme(state, painting = true) {
                StudioLayerPanel(state, {}, edits::add, closeQuickDetails = {})
            }
        }.use { panel ->
            fun enter() {
                val readout = panel.text("80%").boundsInRoot.center
                panel.click(readout.x, readout.y)
                panel.settleDialog()
                val digit = panel.text("7").boundsInRoot.center
                panel.click(digit.x, digit.y)
            }
            enter()
            panel.click(Res.string.cancel)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            enter()
            panel.click(Res.string.confirm)
            checkEdit(LayerEdit.Opacity(0, 18, mask = true))
        }
    }

    @Test fun maskDetailsKeepVisibilityAndRenameSeparateFromContentEdits() {
        panel().use { panel ->
            panel.update(true)
            panel.click(Res.string.layer_mask_row_label)
            panel.click(Res.string.layer_op_invert_mask)
            panel.click(Res.string.layer_op_clear_mask)
            panel.click(Res.string.layer_op_apply_mask)
            panel.click(Res.string.layer_op_remove_mask)
            assertTrue(edits.isEmpty())
            panel.click(Res.string.layer_op_mask_enabled)
            checkEdit(LayerEdit.Node(0, NodeAction.EnableMask, 0))
            panel.update(true, hostLocked = true)
            panel.click(Res.string.layer_op_mask_enabled)
            panel.click(Res.string.layer_op_lock_layer)
            checkEdit(LayerEdit.Node(0, NodeAction.LockMask, 0))
            panel.click(Res.string.layer_op_rename)
            panel.settleDialog()
            val field = panel.control { SemanticsActions.SetText in it }
            assertEquals("Edges", field.config[SemanticsProperties.EditableText].text)
            panel.type("Bad\u0001name")
            panel.click(Res.string.confirm)
            assertTrue(edits.isEmpty())
            panel.type("  Soft edges  ")
            panel.click(Res.string.confirm)
            checkEdit(LayerEdit.Node(0, NodeAction.RenameMask, name = "Soft edges"))
        }
    }

    @Test fun lockedMaskDrawerCannotChangePixelsOrRemoveTheMask() {
        panel().use { panel ->
            panel.update(true)
            val start = Offset(210f, panel.text("Ink").boundsInRoot.center.y)
            val end = start - Offset(90f, 0f)
            panel.pointer(PointerEventType.Press, start)
            panel.pointer(PointerEventType.Move, end)
            panel.pointer(PointerEventType.Release, end)
            panel.settleBrushTab()
            panel.click(Res.string.layer_op_invert_mask)
            panel.click(Res.string.layer_op_apply_mask)
            panel.click(Res.string.common_delete)
            assertTrue(edits.isEmpty())
        }
    }

    @Test fun switchingToHostDismissesPendingMaskRenameFromTheMenu() {
        panel().use { panel ->
            panel.click(Res.string.layer_more_types)
            panel.settleDialog()
            panel.click(Res.string.layer_op_rename)
            panel.settleDialog()
            panel.type("Not the host")
            assertTrue(state.editingText)
            panel.update(false, mask = false)
            assertFalse(state.editingText)
            assertNull(panel.findControl { SemanticsActions.SetText in it })
            assertTrue(edits.isEmpty())
        }
    }
}
