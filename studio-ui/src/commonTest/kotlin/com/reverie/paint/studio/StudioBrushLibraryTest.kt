// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushGroupIds
import kotlin.test.*

class StudioBrushLibraryTest {
    private val factory = "b)_Basic-1.kpp"
    private val inkId = "Ink_line.kpp"
    private val state = StudioState().apply {
        presets.names = listOf(inkId, factory)
        presets.select = { id ->
            leavePreset()
            val defaults = StudioPresetSettings(StudioPreset(id, .9f, 0f, .1f), 17f, 1f)
            presets.defaults = defaults
            (presets.edits[id] ?: defaults).applyTo(this)
        }
    }
    private val library = state.presets
    private val manager = StudioBrushLibrary(state)

    @Test fun duplicateSnapshotsTheCurrentSettingsAndSurvivesDeletionOfItsParent() {
        library.select(inkId)
        state.diameter = 23f
        library.active = library.active?.copy(taper = .51f)
        assertTrue(manager.create("First", inkId))
        val first = assertNotNull(state.activePreset).filename
        assertEquals(.51f, state.activePreset?.taper)
        assertEquals(23f, state.diameter)
        state.diameter = 44f
        assertTrue(manager.create("Second", first))
        val second = assertNotNull(state.activePreset).filename
        assertEquals(inkId, library.catalog.source(second))
        assertEquals(23f, library.edits[inkId]?.size)
        assertTrue(manager.rename(second, "Nib 🖌"))
        assertEquals("Nib 🖌", library.catalog.displayName(second))
        assertEquals(44f, library.edits[second]?.size)
        manager.favorites(setOf(first, second, inkId))
        library.recent = listOf(second, first, inkId)
        manager.delete(setOf(first, inkId))
        assertEquals(second, state.activePreset?.filename)
        assertEquals(inkId, library.catalog.source(second))
        assertFalse(first in library.edits)
        manager.delete(setOf(second))
        assertEquals(inkId, state.activePreset?.filename)
        assertEquals(setOf(inkId), library.favorites)
        assertEquals(listOf(inkId), library.recent)
        assertEquals(23f, state.diameter)
        manager.reset(inkId)
        assertEquals(17f, state.diameter)
        assertTrue(library.edits.isEmpty())
    }

    @Test fun batchSelectionMovesFactoryAndUserBrushesAndOnlyDeletesCopies() {
        assertTrue(manager.folder("Line work"))
        val folder = library.category
        assertTrue(manager.create("Nib"))
        val copy = assertNotNull(state.activePreset).filename
        assertEquals(factory, library.catalog.source(copy))
        assertTrue(manager.folder("Drawing", folder))
        assertEquals(folder, library.catalog.group(copy))
        assertEquals("Drawing", library.catalog.folders[folder])
        manager.manage(BrushGroupIds.ALL)
        manager.selectAll(library.catalog.entries(library.names))
        manager.toggle(factory)
        assertEquals(setOf(copy, inkId), manager.selection)
        manager.move(manager.selection, folder)
        assertFalse(manager.batch)
        assertTrue(manager.selection.isEmpty())
        assertEquals(folder, library.catalog.group(inkId))
        manager.deleteFolder(folder, deleteBrushes = true)
        assertEquals(BrushGroupIds.ALL, library.category)
        assertTrue(library.catalog.copies.isEmpty())
        assertEquals(BrushGroupIds.INK, library.catalog.group(inkId))
        assertEquals(factory, state.activePreset?.filename)
    }

    @Test fun invalidEditsDoNotChangeTheCatalogAndRemovingOnlyTheFolderKeepsCopies() {
        assertTrue(manager.folder("Custom group"))
        val folder = library.category
        assertTrue(manager.create("Soft"))
        val before = library.catalog
        assertFalse(manager.folder("CUSTOM GROUP"))
        assertFalse(manager.folder("all"))
        assertFalse(manager.create("soft"))
        assertFalse(manager.create(" "))
        assertFalse(manager.create("long".repeat(21)))
        assertFalse(manager.create("brush\nname"))
        assertFalse(manager.create("Ghost", "missing.kpp"))
        assertFalse(manager.rename(factory, "Changed"))
        state.busy = true
        manager.deleteFolder(folder, deleteBrushes = true)
        assertEquals(before, library.catalog)
        state.busy = false
        manager.deleteFolder(folder, deleteBrushes = false)
        assertTrue(library.catalog.folders.isEmpty())
        assertEquals(before.copies, library.catalog.copies)
    }
}
