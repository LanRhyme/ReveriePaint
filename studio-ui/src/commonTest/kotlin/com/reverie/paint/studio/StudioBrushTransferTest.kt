// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushCredits
import com.reverie.paint.model.BrushGroupIds
import kotlin.test.*

class StudioBrushTransferTest {
    private val state = StudioState()
    private val manager = StudioBrushLibrary(state)
    private val library = state.presets
    private val source = "Fine.kpp"
    private val credits = BrushCredits("Painter", "2", "Original", true)
    private val item = BrushCopy("Fine", source, credits = credits)
    private val settings = StudioPresetSettings(StudioPreset(source, .65f, 0f, .11f), 39f, .5f)
    private val record = PortableBrush(item, settings, "Drawing")

    @Test fun importReservesUniqueIdsAndExistingFolderAndBatchExportFreezesMembership() {
        library.names = listOf(source)
        assertTrue(manager.folder("Drawing"))
        val folder = library.category
        var selected: String? = null
        library.select = { selected = it }
        val data = BrushTransfer(listOf(record, record))
        assertTrue(manager.receive(data))
        val ids = library.catalog.copies.keys.toList()
        assertEquals(ids.first(), selected)
        assertEquals(1, library.catalog.folders.size)
        assertEquals(listOf("Fine (2)", "Fine (3)"), ids.map(library.catalog::displayName))
        for (id in ids) {
            assertEquals(folder, library.catalog.group(id))
            assertEquals(id, library.edits[id]?.filename)
            assertEquals(39f, library.edits[id]?.size)
        }
        library.favorites = ids.toSet()
        manager.exportGroup(BrushGroupIds.FAVORITE, "Saved")
        val frozen = assertIs<BrushPrompt.Export>(manager.prompt).transfer
        library.favorites = emptySet()
        manager.delete(ids.toSet())
        assertEquals(listOf("Fine (2)", "Fine (3)"), frozen.brushes.map { it.copy.name })
        assertTrue(frozen.brushes.all { it.copy.credits == credits })
    }

    @Test fun importedBaseSurvivesLocalSliderEditsAndRoundTripWithoutExportingToolMemory() {
        library.names = listOf(source)
        assertTrue(manager.receive(BrushTransfer(listOf(record))))
        val id = library.catalog.copies.keys.single()
        val imported = library.edits.getValue(id)
        val factory = StudioPresetSettings(StudioPreset(id, .8f, 0f, .1f), 48f, .9f)
        state.brushUsePreset(imported.preset, factory)
        assertEquals(imported, state.currentSettings())
        state.diameter = 101f
        state.opacity = .12f
        state.brushFlow = .75f
        state.eraserUsePreset(imported.preset, factory)
        state.tool = StudioTool.Eraser
        assertEquals(imported, state.currentSettings())
        state.diameter = 90f
        state.brushFlow = .42f
        state.activePreset = assertNotNull(state.activePreset).copy(taper = .5f)
        state.rememberPresetEdits()
        assertEquals(.5f, state.presets.active?.taper)
        assertEquals(.75f, state.presets.active?.flow)
        manager.export(listOf(id), "Export")
        val outgoing = assertIs<BrushPrompt.Export>(manager.prompt).transfer
        assertEquals(imported.copy(preset = imported.preset.copy(taper = .5f)), outgoing.brushes.single().settings)
        state.eraserUseBuiltin()
        state.eraserUsePreset(library.edits.getValue(id).preset, factory)
        assertEquals(90f, state.diameter)
        assertEquals(.42f, state.brushFlow)
        state.tool = StudioTool.Brush
        assertEquals(101f, state.diameter)
        assertEquals(.12f, state.opacity)
        assertTrue(manager.receive(outgoing))
        val second = (library.catalog.copies.keys - id).single()
        assertTrue(library.parameters.keys.none { it.filename == second })
        assertEquals(settings.parameters(), library.edits.getValue(second).parameters())
    }

    @Test fun ownerLockSurvivesEditsRevertAndTransferWhileDuplicateIsEditable() {
        library.names = listOf(source)
        library.select = { library.active = StudioPreset(it, .5f, 0f, .1f) }
        val icon = "a".repeat(64)
        assertFalse(manager.receive(BrushTransfer(listOf(record.copy(icon = "../invalid")))))
        assertTrue(manager.receive(BrushTransfer(listOf(record.copy(icon = icon)))))
        val id = assertNotNull(state.activePreset).filename
        val snapshot = BrushWorkbenchSnapshot(state)
        assertFalse(manager.saveCredits(id, credits.copy(author = "Other")))
        assertFalse(manager.saveCredits(id, credits.copy(locked = false)))
        assertFalse(manager.saveCredits(id, credits.copy(version = "  ")))
        assertFalse(manager.saveCredits(id, credits.copy(description = "a".repeat(BrushCredits.DESCRIPTION_LIMIT + 1))))
        assertFalse(snapshot.changed(state))
        val revised = credits.copy(version = "3", description = "Pencil")
        assertTrue(manager.saveCredits(id, revised))
        assertTrue(snapshot.changed(state))
        manager.export(listOf(id), "Test")
        val frozen = assertIs<BrushPrompt.Export>(manager.prompt).transfer.brushes.single()
        assertEquals(icon, frozen.icon)
        assertEquals(revised, frozen.copy.credits)
        snapshot.revert(state)
        assertFalse(snapshot.changed(state))
        assertEquals(credits, library.catalog.copies[id]?.credits)
        assertTrue(manager.create("Edited", id))
        val copy = assertNotNull(state.activePreset).filename
        assertFalse(manager.saveCredits(id, revised))
        assertTrue(manager.saveCredits(copy, revised.copy(author = "New author", locked = false)))
        manager.delete(setOf(id))
        assertEquals(mapOf(copy to icon), library.catalog.icons)
    }

    @Test fun invalidLastEntryDoesNotPublishAnyPartOfTheBatch() {
        library.names = listOf(source)
        val invalid = record.copy(copy = item.copy(source = "missing.kpp"))
        val data = BrushTransfer(listOf(record, invalid), mapOf("tip" to "Ink"))
        assertFalse(manager.receive(data))
        val invalidName = record.copy(copy = item.copy(name = "\uD800bad"))
        assertFalse(manager.receive(BrushTransfer(listOf(invalidName))))
        assertTrue(library.catalog.folders.isEmpty())
        assertTrue(library.catalog.copies.isEmpty())
        assertTrue(library.edits.isEmpty())
        assertTrue(library.customMaskTips.isEmpty())
    }
}
