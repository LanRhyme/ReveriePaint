// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import com.reverie.paint.model.LayerSampling
import kotlin.test.*

class StudioSelectionShortcutsTest {
    private val state = StudioState().apply {
        document = StudioDocument(64, 32, listOf(StudioLayer(1, "Ink", true, false, 255)), 0, false, false, false)
        val imported = assertNotNull(shortcuts.merge(
            "selection_replace\tF4\nselection_add\tF5\nselection_sub\tF6\n" +
                "selection_intersect\tF7\nselection_sample\tF8",
        ))
        shortcuts = StudioShortcuts.decode(imported.encode())
    }

    private fun send(key: Key, release: Boolean = false, drawing: Boolean = false): Boolean {
        val event = KeyEvent(key, if (release) KeyEventType.KeyUp else KeyEventType.KeyDown)
        return studioKey(state, event, drawing, { fail("Unexpected cancel") }) {
            assertTrue(state.applySelectionShortcut(it))
        }
    }

    private fun press(key: Key) {
        assertTrue(send(key))
        send(key, release = true)
    }

    @Test fun importedModesSetTheNextOperationWithoutTouchingMaskOrPolygonVertices() {
        val doc = state.document.copy(selection = CanvasArea(1, 3, 20, 12))
        state.document = doc
        state.tool = StudioTool.SelectPolygon
        assertTrue(state.lasso.addVertex(doc, Offset(1f, 2f)))
        for ((key, mode) in listOf(Key.F5 to 1, Key.F6 to 2, Key.F7 to 3, Key.F4 to 0)) {
            press(key)
            assertEquals(mode, state.selectionMode)
            assertSame(doc, state.document)
            assertEquals(1, state.lasso.count)
            assertEquals(StudioTool.SelectPolygon, state.tool)
        }
        assertFalse(state.applySelectionShortcut(Command.EraseSelection))
    }

    @Test fun samplingUsesTheDocumentReferenceAndDoesNotOverrideOtherToolPreferences() {
        val options = SelectionOptions(tolerance = 42, closeGap = 7, feather = 3)
        state.selectionOptions = options
        press(Key.F8)
        assertEquals(options.copy(sampleLayers = LayerSampling.CURRENT), state.selectionOptions)
        press(Key.F8)
        assertEquals(options, state.selectionOptions)
        assertNull(state.sampling.notice)

        state.sampling.syncReference(1L)
        val fillBefore = state.sampling.fill
        press(Key.F8)
        assertTrue(send(Key.F8))
        assertTrue(send(Key.F8))
        send(Key.F8, release = true)
        assertEquals(options.copy(sampleLayers = LayerSampling.REFERENCE), state.selectionOptions)
        assertEquals(LayerSampling.CURRENT, state.sampling.selectionBase)
        assertEquals(fillBefore, state.sampling.fill)
        press(Key.F8)
        assertEquals(options, state.selectionOptions)
        repeat(2) { press(Key.F8) }
        state.sampling.syncReference(null)
        assertEquals(options.copy(sampleLayers = LayerSampling.CURRENT), state.selectionOptions)
    }

    @Test fun inputAndDrawingGuardsKeepShortcutsFromChangingAnActiveGesture() {
        state.editingText = true
        assertFalse(send(Key.F5))
        state.editingText = false
        state.busy = true
        assertFalse(send(Key.F5))
        state.busy = false
        assertFalse(send(Key.F5, drawing = true))
        state.lasso.start(state.document, Offset(1f, 2f), 10L, 1f) { _, _ -> fail("Unexpected finish") }
        assertFalse(state.available(Command.AddSelection))
        assertFalse(state.applySelectionShortcut(Command.AddSelection))
        assertEquals(0, state.selectionMode)
        assertFalse(StudioState().available(Command.CycleSelectionSample))
    }
}
