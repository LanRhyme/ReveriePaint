// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.reverie.paint.model.CompLayer
import com.reverie.paint.model.LayerComp
import com.reverie.paint.model.LayerComps
import com.reverie.paint.studio.PaintingPanelSceneTest.Panel
import com.reverie.paint.studio.resources.*
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoStyle
import top.reverienook.revo.ui.RevoTheme
import kotlin.test.*

class StudioLayerCompsSceneTest {
    private val state = StudioState().apply {
        val layers = listOf(StudioLayer(1, "Ink", true, false, 255), StudioLayer(2, "Color", true, false, 200))
        document = StudioDocument(64, 32, layers, 1, false, false, false)
    }
    private val comp = LayerComp("Day", mapOf("a" to CompLayer(true), "b" to CompLayer(false)))
    private val edits = mutableListOf<LayerEdit>()

    private fun panel() = Panel(480, 940) {
        RevoTheme(RevoStyle(motion = RevoMotion.Off)) {
            StudioLayers(state, { fail("Unexpected $it") }, edits::add)
        }
    }

    private fun Panel.openComps() {
        click(Res.string.layer_more_types)
        settleDialog()
        click(Res.string.layer_comps)
        settleDialog()
        assertTrue(state.editingText)
    }

    private fun Panel.toggle(label: StringResource) {
        val description = runBlocking { getString(label) }
        val target = control { it.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true }
        val point = target.boundsInRoot.center
        click(point.x, point.y)
    }

    private fun expect(action: CompEdit) {
        assertEquals(LayerEdit.Composition(1, action), edits.single())
        edits.clear()
    }

    @Test fun captureUsesTheNextFreeNameRejectsBlankAndRecordsStyleOnlyWhenRequested() {
        val first = runBlocking { getString(Res.string.comp_default_name, 1) }
        val second = runBlocking { getString(Res.string.comp_default_name, 2) }
        state.layerComps = LayerComps(listOf(comp.copy(name = first)))
        panel().use { panel ->
            panel.openComps()
            panel.click(Res.string.comp_new)
            panel.settleDialog()
            val field = panel.control { SemanticsActions.SetText in it }
            assertEquals(second, field.config[SemanticsProperties.EditableText].text)
            panel.type("  ")
            panel.click(Res.string.common_save)
            assertTrue(edits.isEmpty())
            panel.type(" Dusk ")
            panel.toggle(Res.string.comp_record_style)
            panel.click(Res.string.common_save)
            panel.settleDialog()
            expect(CompEdit.Capture("Dusk", true))
            panel.toggle(Res.string.comp_auto_add)
            expect(CompEdit.IncludeNew(true))
            panel.click(Res.string.common_close)
            panel.settleDialog()
            assertFalse(state.editingText)
        }
    }

    @Test fun applyUsesTheLatestSnapshotAndDismissesEvenWithADelayedPreview() {
        val callbacks = mutableListOf<(ImageBitmap?) -> Unit>()
        state.layerCompPreview = { _, ready -> callbacks.add(ready) }
        state.layerComps = LayerComps(listOf(comp))
        panel().use { panel ->
            panel.openComps()
            val old = callbacks.single()
            val next = comp.copy(name = "Noon")
            state.layerComps = LayerComps(listOf(next))
            panel.settleDialog()
            assertEquals(2, callbacks.size)
            old(ImageBitmap(1, 1))
            callbacks.last()(ImageBitmap(8, 4))
            panel.settleDialog()
            val point = panel.text("Noon").boundsInRoot.center
            panel.click(point.x, point.y)
            panel.settleDialog()
            expect(CompEdit.Apply(next))
            assertFalse(state.editingText)
        }
    }

    @Test fun renameDoesNotRecaptureAndReplacementAndDeletionRequireConfirmation() {
        state.layerComps = LayerComps(listOf(comp))
        panel().use { panel ->
            panel.openComps()
            panel.click(Res.string.common_rename)
            panel.settleDialog()
            panel.type("Night")
            panel.click(Res.string.confirm)
            panel.settleDialog()
            expect(CompEdit.Rename(comp, "Night"))
            panel.click(Res.string.comp_replace)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            panel.click(Res.string.common_save)
            panel.settleDialog()
            expect(CompEdit.Capture("Day", false, comp))
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            panel.click(Res.string.common_cancel)
            panel.settleDialog()
            assertTrue(edits.isEmpty())
            panel.click(Res.string.common_delete)
            panel.settleDialog()
            panel.click(Res.string.common_delete)
            expect(CompEdit.Delete(comp))
        }
    }

    @Test fun soloAndBusyStatesPreventCapturingTheTemporaryView() {
        assertTrue(state.canUseLayerComps())
        state.flipbook.display = FrameDisplay(mode = FrameMode.CURRENT)
        assertFalse(state.canUseLayerComps())
        state.flipbook.display = FrameDisplay()
        state.busy = true
        assertFalse(state.canUseLayerComps())
    }
}
