// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.model.BrushPanelViewMode
import kotlin.test.*

class StudioBrushLibraryTest {
    private val factory = "b)_Basic-1.kpp"
    private val inkId = "Ink_line.kpp"
    private val state = StudioState().apply {
        presets.names = listOf(inkId, factory)
        presets.select = { id ->
            leavePreset()
            val defaults = StudioPresetSettings(StudioPreset(id, .9f, 0f, .1f), 17f, 1f)
            brushUsePreset(presets.edits[id]?.preset ?: defaults.preset, defaults)
        }
    }
    private val library = state.presets
    private val manager = StudioBrushLibrary(state)

    @Test fun duplicateCopiesSharedEditsWithoutBorrowingTheParentToolsAndSurvivesDeletion() {
        library.select(inkId)
        state.diameter = 23f
        library.active = library.active?.copy(taper = .51f)
        assertTrue(manager.create("First", inkId))
        val first = assertNotNull(state.activePreset).filename
        assertEquals(.51f, state.activePreset?.taper)
        assertEquals(17f, state.diameter)
        state.diameter = 44f
        assertTrue(manager.create("Second", first))
        val second = assertNotNull(state.activePreset).filename
        assertEquals(inkId, library.catalog.source(second))
        assertEquals(17f, library.edits[inkId]?.size)
        assertEquals(23f, library.parameters[StudioPresetKey(StudioTool.Brush, inkId)]?.size)
        assertTrue(manager.rename(second, "Nib 🖌"))
        assertEquals("Nib 🖌", library.catalog.displayName(second))
        assertEquals(17f, library.edits[second]?.size)
        assertEquals(44f, library.parameters[StudioPresetKey(StudioTool.Brush, first)]?.size)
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

    @Test fun iconSelectionIsScopedToTheCurrentBrushAndReferencedByCopies() {
        library.select(factory)
        val icon = "a".repeat(64)
        manager.setIcon(factory, "../bad")
        manager.setIcon(inkId, icon)
        assertTrue(library.catalog.icons.isEmpty())
        manager.setIcon(factory, icon)
        val credits = BrushCredits("Artist", "1.1", "Ink", false)
        assertFalse(manager.saveCredits(factory, credits))
        assertTrue(manager.create("New", factory, "Krita (Copy)"))
        val id = assertNotNull(state.activePreset).filename
        assertEquals("Krita (Copy)", library.catalog.copies[id]?.credits?.author)
        manager.setIcon(factory, "b".repeat(64))
        manager.setIcon(id, "c".repeat(64))
        assertEquals(icon, library.catalog.icons[factory])
        assertEquals("c".repeat(64), library.catalog.icons[id])
        assertTrue(manager.saveCredits(id, credits))
        assertEquals(credits, library.catalog.copies[id]?.credits)
        manager.delete(setOf(id))
        assertEquals(mapOf(factory to icon), library.catalog.icons)
    }

    @Test fun sizeLimitsClampEditingShortcutsAndCopiesAndAreClearedIndependently() {
        state.brushSizeScalesWithCanvas = false
        library.select(factory)
        val snapshot = BrushWorkbenchSnapshot(state)
        manager.setSizeLimits(factory, minimum = 25.0)
        manager.setSizeLimits(factory, maximum = 100.0)
        assertEquals(25f, state.diameter)
        assertTrue(snapshot.changed(state))
        state.diameter = 142f
        assertEquals(100f, state.diameter)
        state.resizeTip(.001f)
        assertEquals(25f, state.diameter)
        state.diameter = Float.NaN
        manager.setSizeLimits(factory, maximum = Double.NaN)
        manager.setSizeLimits(factory, minimum = 75.0)
        assertEquals(25f, state.diameter)
        assertEquals(100.0, state.brushLimits.maximum)
        assertTrue(manager.create("Small", factory))
        val copy = assertNotNull(state.activePreset).filename
        assertEquals(25.0, state.brushLimits.minimum)
        manager.reset(copy)
        assertEquals(17f, state.diameter)
        assertEquals(1.0, state.brushLimits.minimum)
        assertTrue(manager.rename(copy, "Other"))
        library.select(factory)
        assertEquals(25.0, state.brushLimits.minimum)
        snapshot.revert(state)
        assertFalse(snapshot.changed(state))
        assertEquals(17f, state.diameter)
        assertTrue(library.catalog.sizeLimits.isEmpty())
        manager.setSizeLimits(factory, minimum = 50.0, maximum = 50.0)
        state.resizeTip(12f)
        assertEquals(50f, state.diameter)
    }

    @Test fun factoryNamesStayIdenticalToAndroidAndCanBeSearchedWithSpaces() {
        assertEquals("Ink_line", library.catalog.displayName(inkId))
        assertTrue(matchesBrushQuery("Ink_line", "ink", " ink line "))
        assertTrue(matchesBrushQuery("Ink_line", "ink", "ink_line"))
    }

    @Test fun firstVisitStartsAtTheTopAndLocateUsesTheVisibleCategoryOrder() {
        val names = List(12) { "Basic_circle_$it.kpp" }
        library.names = names
        library.select(names[7])
        val group = library.catalog.group(names[7])
        val mode = library.mode
        assertEquals(0, library.positions.restore(group, mode, names.size).index)
        manager.locate(names[7])
        assertEquals(group, library.category)
        assertEquals(7, library.positions.restore(group, mode, names.size).index)
        assertEquals(0, library.positions.restore(group, BrushPanelViewMode.GRID, names.size).index)
        assertEquals(2, library.positions.restore(group, mode, 3).index)
        assertEquals(0, library.positions.restore(group, mode, 0).index)
        manager.locate("nonexistent.kpp")
        assertEquals(group, library.category)
        assertEquals(7, library.positions.restore(group, mode, names.size).index)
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
