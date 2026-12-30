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

    private val native = "mask=0\n@Tip=auto\n@StrokeAuto=0\n@MaskTip=auto\nSize|1|pressure|1|0,0;1,1;"
    private val mapped = PresetDynamics.restore(
        "mask=1\n@Tip=ink.png\n@StrokeAuto=1\n@MaskTip=grain.png\nSize|1|distance|0.7|0.0,0.0;1.0,1.0;",
    )
    private val baseline = settings.copy(preset = settings.preset.copy(angle = 13f, dynamics = mapped))
    private val abr = record.copy(settings = baseline, importedDefaults = baseline)

    @Test fun importedDefaultsAreIndependentOfLiveToolsAndAreNotInheritedByAnOrdinaryDuplicate() {
        library.names = listOf(source)
        assertTrue(manager.receive(BrushTransfer(listOf(abr, abr), approximate = 2, skipped = 1)))
        val (id, other) = library.catalog.copies.keys.toList()
        assertEquals(baseline.forCopy(id), library.importedDefaults[id])
        assertEquals(baseline.forCopy(other), library.importedDefaults[other])
        assertTrue(library.edits.isEmpty())
        val original = baseline.forCopy(id)
        val defaults = original.copy(preset = original.preset.copy(dynamics = PresetDynamics.load(native, mapped)))
        state.brushUsePreset(defaults.preset, defaults)
        state.eraserUsePreset(defaults.preset, defaults)
        state.smudgeUsePreset(id, defaults.preset, defaults)
        assertFalse(state.presetModified(id))
        for ((index, tool) in listOf(StudioTool.Brush, StudioTool.Eraser, StudioTool.Smudge).withIndex()) {
            state.tool = tool
            state.diameter = 47f + index
            state.opacity = .29f
            state.activePreset = defaults.preset.copy(angle = -25f, dynamics = PresetDynamics.load(native))
            state.brushFlow = .19f
        }
        state.rememberPresetEdits()
        assertEquals(3, library.parameters.size)
        assertTrue(state.presetModified(id))
        val workbench = BrushWorkbenchSnapshot(state)
        manager.export(listOf(id), "Edited")
        val frozen = assertIs<BrushPrompt.Export>(manager.prompt).transfer
        assertEquals(original, frozen.brushes.single().importedDefaults)
        assertEquals(-25f, frozen.brushes.single().settings?.preset?.angle)
        assertEquals(0, frozen.approximate)
        assertEquals(0, frozen.skipped)
        manager.reset(id)
        state.rememberPresetEdits()
        assertTrue(library.parameters.isEmpty())
        assertTrue(library.edits.isEmpty())
        assertEquals(defaults, state.smudgeSettings)
        assertEquals(defaults, state.eraser.settings)
        state.tool = StudioTool.Brush
        assertEquals(defaults, state.currentSettings())
        assertFalse(state.presetModified(id))
        // The workbench shares preset edits, while only the active tool reverts its sliders.
        state.tool = StudioTool.Smudge
        workbench.revert(state)
        assertEquals(-25f, state.activePreset?.angle)
        assertEquals(-25f, state.eraser.preset?.angle)
        assertEquals(defaults.parameters(), state.eraser.settings?.parameters())
        assertEquals(.19f, state.smudgeSettings?.preset?.flow)
        manager.reset(id)
        manager.export(listOf(id), "Reset")
        val reset = assertIs<BrushPrompt.Export>(manager.prompt).transfer.brushes.single()
        assertEquals(original, reset.settings)
        assertEquals(original, reset.importedDefaults)
        assertTrue(manager.create("Regular", id))
        val copy = (library.catalog.copies.keys - id - other).single()
        assertEquals(baseline.forCopy(copy), library.edits[copy])
        assertFalse(copy in library.importedDefaults)
        manager.delete(setOf(id))
        assertEquals(setOf(other), library.importedDefaults.keys.toSet())
        assertNull(library.edits[id])
        assertTrue(library.parameters.keys.none { it.filename == id })
        assertTrue(manager.receive(frozen))
        val restored = (library.catalog.copies.keys - copy - other).single()
        assertEquals(baseline.forCopy(restored), library.importedDefaults[restored])
        assertEquals(-25f, library.edits[restored]?.preset?.angle)
        manager.reset(restored)
        assertNull(library.edits[restored])
        assertEquals(baseline.forCopy(restored), library.importedDefaults[restored])
    }

    @Test fun tabResetRestoresOnlyTheImportedTipCurveMaskOrStrokeAndKeepsTheFactoryRelativeEncoding() {
        val imported = PresetDynamics.load(native, mapped)
        var current = PresetDynamics.load(native)
        val tip = current.resetImportedTab(StudioTab.TIP, imported)
        assertEquals("ink.png", tip[PresetField.Tip])
        assertEquals("auto", tip[PresetField.MaskTip])
        assertEquals(current.options, tip.options)
        current = tip.resetImportedTab(StudioTab.DYNAMICS, imported)
        assertEquals("distance", current.options.getValue("Size").sensorId)
        assertEquals(false, current.masking)
        current = current.resetImportedTab(StudioTab.MASKING, imported)
        assertEquals(true, current.masking)
        assertEquals("grain.png", current[PresetField.MaskTip])
        assertEquals("0", current[PresetField.StrokeAuto])
        current = current.resetImportedTab(StudioTab.STROKE, imported)
        assertEquals(imported, current)
        assertEquals(imported, PresetDynamics.load(native, PresetDynamics.restore(current.encoded)))
    }

    @Test fun rejectingAStagedImportLeavesNoTipsCopiesEditsOrResetTargets() {
        library.names = listOf(source)
        val before = library.catalog
        library.select = { fail("Selected a rejected brush") }
        library.acceptsImportedBrushes = { catalog, edits, defaults ->
            assertEquals(2, catalog.copies.size)
            assertEquals(1, edits.size)
            assertEquals(2, defaults.size)
            false
        }
        val brushes = listOf(abr.copy(settings = null), abr.copy(settings = settings))
        val data = BrushTransfer(brushes, mapOf("ink" to "Ink"))
        assertFalse(manager.receive(data))
        assertEquals(before, library.catalog)
        assertTrue(library.edits.isEmpty())
        assertTrue(library.importedDefaults.isEmpty())
        assertTrue(library.customMaskTips.isEmpty())
        library.select = {}
        assertTrue(manager.receive(BrushTransfer(listOf(record))))
    }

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
