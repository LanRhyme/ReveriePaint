// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)

package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import com.reverie.paint.document.LayerKind
import com.reverie.paint.document.LayerNode
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.ic_grid
import com.reverie.paint.studio.resources.shortcut_unavailable
import com.reverie.paint.studio.resources.toast_selection_required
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

    @Test fun unavailableEraseReportsOncePerPressAndDoesNotStealInput() {
        state.shortcuts = StudioShortcuts.decode("selection_erase\tF5")
        state.editingText = true
        assertFalse(send(Key.F5))
        state.editingText = false
        state.busy = true
        assertFalse(send(Key.F5))
        state.busy = false
        assertFalse(send(Key.F5, drawing = true))
        assertNull(state.actions.message)

        val ink = state.document.layers.single()
        val selected = state.document.copy(selection = CanvasArea(0, 1, 12, 3))
        for (doc in listOf(
            state.document, selected.copy(layers = listOf(ink.copy(locked = true))),
            selected.copy(layers = listOf(ink.copy(alphaLocked = true))),
        )) {
            state.document = doc
            val revision = state.actions.revision
            repeat(2) { assertTrue(send(Key.F5)) }
            send(Key.F5, release = true)
            assertEquals(revision + 1, state.actions.revision)
            assertEquals(Res.string.shortcut_unavailable, state.actions.message)
            assertEquals(Res.drawable.ic_grid, state.actions.icon)
            assertSame(doc, state.document)
        }
        state.document = selected
        val calls = mutableListOf<Command>()
        val revision = state.actions.revision
        assertTrue(studioKey(state, KeyEvent(Key.F5, KeyEventType.KeyDown), false, {}, calls::add))
        assertEquals(listOf(Command.EraseSelection), calls)
        assertEquals(revision, state.actions.revision)
    }

    @Test fun vectorShortcutsDispatchOnlySupportedEditsForTheCurrentSelection() {
        val lines = state.document.layers.single().copy(node = LayerNode(LayerKind.Vector))
        state.document = state.document.copy(layers = listOf(lines))
        val calls = mutableListOf<Command>()
        fun invoke(action: Command) {
            state.shortcuts = StudioShortcuts.Default.assign(action, 0, "F6")
            assertTrue(studioKey(state, KeyEvent(Key.F6, KeyEventType.KeyDown), false, {}, calls::add))
            studioKey(state, KeyEvent(Key.F6, KeyEventType.KeyUp), false, {}, calls::add)
        }
        val full = listOf(Command.Clear, Command.FlipLayerH, Command.FlipLayerV, Command.CanvasCW, Command.CanvasCCW)
        full.forEach(::invoke)
        assertEquals(full, calls)
        calls.clear()
        state.document = state.document.copy(selection = CanvasArea(1, 0, 16, 4))
        val partial = listOf(
            Command.Clear, Command.EraseSelection, Command.CopySelectionNew, Command.CutSelectionNew,
            Command.ResizeCanvas, Command.Crop,
        )
        partial.forEach(::invoke)
        for (action in listOf(
            Command.FlipLayerH, Command.FlipLayerV, Command.CopySelectionHere, Command.CutSelectionHere,
            Command.Cut, Command.Transform, Command.ResizeImage,
        )) invoke(action)
        assertEquals(partial, calls)
    }

    @Test fun copyAndCutKeysWithoutASelectionUseTheToolbarNotice() {
        val saved = state.savedSelections
        for (action in listOf(
            Command.CopySelectionNew, Command.CopySelectionHere, Command.CutSelectionNew, Command.CutSelectionHere,
        )) {
            state.shortcuts = StudioShortcuts.Default.assign(action, 0, "F6")
            val serial = saved.serial
            repeat(2) { assertTrue(send(Key.F6)) }
            send(Key.F6, release = true)
            assertEquals(serial + 1, saved.serial)
            assertEquals(Res.string.toast_selection_required, saved.notice)
            assertFalse(saved.open)
        }
        assertTrue(state.lasso.addVertex(state.document, Offset(1f, 2f)))
        val serial = saved.serial
        press(Key.F6)
        assertEquals(serial, saved.serial)
        assertEquals(1, state.lasso.count)
    }

    @Test fun onlyModeKeysCanChangeTheLiveShapeSelection() {
        state.tool = StudioTool.Select
        state.selectionPreview = CanvasArea(0, 0, 8, 8)
        assertFalse(send(Key.F8, drawing = true))
        assertFalse(send(Key.B, drawing = true))
        state.editingText = true
        assertFalse(send(Key.F5, drawing = true))
        state.editingText = false
        state.busy = true
        assertFalse(send(Key.F5, drawing = true))
        state.busy = false
        for (tool in listOf(StudioTool.Move, StudioTool.MagicWand, StudioTool.Lasso, StudioTool.Brush)) {
            state.tool = tool
            assertFalse(send(Key.F5, drawing = true))
        }
        assertEquals(0, state.selectionMode)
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
