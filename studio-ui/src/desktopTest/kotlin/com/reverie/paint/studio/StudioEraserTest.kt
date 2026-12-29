// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushGroupIds
import kotlin.test.*

class StudioEraserTest {
    private val state = StudioState()
    private val id = "a)_Eraser_Circle.kpp"
    private val defaults = StudioPresetSettings(StudioPreset(id, .9f, 0f, .1f), 65f, .72f)

    @Test fun defaultEraserFallsBackThroughTheCatalogAndExplicitRoundSurvivesReload() {
        val fallback = "Eraser_circle.kpp"
        val names = listOf("b)_Basic-1.kpp", fallback, id)
        assertEquals(id, state.preferredEraserPreset(names))
        assertEquals(fallback, state.preferredEraserPreset(names.dropLast(1)))
        assertNull(state.preferredEraserPreset(names.take(1)))
        state.eraser.presetId = names.first()
        assertEquals(names.first(), state.preferredEraserPreset(names))
        state.eraserUseBuiltin()
        assertNull(state.preferredEraserPreset(names))
    }

    @Test fun penTailReadsItsOwnPresetAndWorkbenchChangesAreReversible() {
        state.diameter = 12f
        state.eraserUsePreset(defaults.preset, defaults)
        assertEquals(65f, state.diameterFor(StudioTool.Eraser))
        assertEquals(.72f, state.opacityFor(StudioTool.Eraser))
        assertEquals(12f, state.diameter)
        state.tool = StudioTool.Eraser
        assertEquals(BrushGroupIds.ERASER, state.activeCategory)
        assertEquals(defaults, state.activeDefaults)
        val entry = BrushWorkbenchSnapshot(state)
        state.diameter = 43f
        state.opacity = .24f
        state.brushFlow = .37f
        assertTrue(entry.changed(state))
        val edit = state.currentSettings()
        assertEquals(edit?.parameters(), state.snapshotPresetParameters()[StudioPresetKey(StudioTool.Eraser, id)])
        state.tool = StudioTool.Brush
        entry.revert(state)
        assertEquals(12f, state.diameter)
        assertEquals(edit, state.eraser.settings)
        assertNull(state.presetEdits(id))
        state.tool = StudioTool.Eraser
        entry.revert(state)
        assertEquals(defaults, state.currentSettings())
        assertNull(state.snapshotPresetEdits()[id])
        assertTrue(state.snapshotPresetParameters().isEmpty())
    }

    @Test fun samePresetHasOneCatalogEntryAndIndependentLiveControls() {
        state.presets.defaults = defaults
        defaults.applyTo(state)
        state.eraserUsePreset(defaults.preset, defaults)
        state.diameter = 21f
        state.tool = StudioTool.Eraser
        state.diameter = 54f
        val edits = state.snapshotPresetParameters()
        assertEquals(54f, edits[StudioPresetKey(StudioTool.Eraser, id)]?.size)
        state.tool = StudioTool.Brush
        assertEquals(21f, edits[StudioPresetKey(StudioTool.Brush, id)]?.size)
        assertEquals(edits, state.snapshotPresetParameters())
        assertEquals(54f, state.diameterFor(StudioTool.Eraser))
    }
}
