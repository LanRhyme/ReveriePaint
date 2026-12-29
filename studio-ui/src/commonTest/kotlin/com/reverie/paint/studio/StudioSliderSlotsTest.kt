// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.*
import kotlin.test.*

class StudioSliderSlotsTest {
    private val state = StudioState()
    private val library = state.presets
    private val manager = StudioBrushLibrary(state)
    private val source = "Ink.kpp"
    private val flow = PresetSlider.FLOW
    private val size = PresetSlider.SIZE
    private val opacity = PresetSlider.OPACITY

    init {
        library.names = listOf(source)
        library.select = { library.active = StudioPreset(it, .5f, 0f, .2f) }
    }

    @Test fun globalBanksUseTheAndroidDefaultsAndOnlyAcceptValidEdits() {
        assertNull(state.sliderBrushId)
        assertEquals(listOf(2.0, 5.0, 10.0, 20.0, 40.0, 80.0, 120.0, 200.0, 350.0), state.sliderSlots(size))
        assertEquals(listOf(.1, .25, .4, .5, .65, .75, .85, .95, 1.0), state.sliderSlots(opacity))
        assertEquals(listOf(.1, .2, .3, .4, .5, .6, .75, .9, 1.0), state.sliderSlots(flow))
        state.editSlot(flow, -1, .456)
        assertEquals(.46, state.sliderSlots(flow)[0])
        state.editSlot(flow, 4, null)
        state.editSlot(flow, -1, 0.0)
        assertEquals(0.0, state.sliderSlots(flow)[4])
        for (value in listOf(-.01, 1.01, Double.NaN, Double.POSITIVE_INFINITY)) state.editSlot(flow, 0, value)
        state.editSlot(flow, 9, .2)
        state.editSlot(flow, -1, null)
        assertEquals(.46, state.sliderSlots(flow)[0])
        assertEquals(setOf(flow), state.globalSliderSlots.keys)
        assertEquals(flow.defaults, StudioState().sliderSlots(flow))
    }

    @Test fun localSlotsInheritEachGlobalBankUntilItsFirstEditAndIgnoreStaleOwners() {
        library.select(source)
        state.setSlotScope(source, true)
        assertTrue(state.useLocalSlots)
        state.editSlot(size, 0, 9.8)
        state.tool = StudioTool.Fill
        assertNull(state.sliderBrushId)
        assertFalse(state.useLocalSlots)
        state.setSlotScope(source, false)
        state.editSlot(size, 0, 26.0)
        state.editSlot(flow, 1, .27)
        state.tool = StudioTool.Eraser
        assertFalse(state.useLocalSlots)
        assertEquals(26.0, state.sliderSlots(size)[0])
        val preset = assertNotNull(library.active)
        state.eraserUsePreset(preset, StudioPresetSettings(preset, 48f, 1f))
        assertTrue(state.useLocalSlots)
        assertEquals(9.8, state.sliderSlots(size)[0])
        assertEquals(.27, state.sliderSlots(flow)[1])
        state.setSlotScope(source, false)
        assertEquals(26.0, state.sliderSlots(size)[0])
        state.setSlotScope(source, true)
        assertEquals(9.8, state.sliderSlots(size)[0])
        assertEquals(512.0, state.brushLimits.maximum)
        library.names = emptyList()
        assertNull(state.sliderBrushId)
        assertEquals(26.0, state.sliderSlots(size)[0])
    }

    @Test fun copiesKeepTheirOwnSlotsAndAnEmptyImportedBankNeverFallsBackToGlobal() {
        val blank = List<Double?>(9) { null }
        val input = BrushCopyInput(.1f, .2f, null, useLocalSlots = true, slots = mapOf(flow to blank))
        val brush = PortableBrush(BrushCopy("Imported", source, input), null, "ink")
        assertTrue(manager.receive(BrushTransfer(listOf(brush))))
        val original = assertNotNull(state.sliderBrushId)
        assertTrue(state.useLocalSlots)
        assertEquals(blank, state.sliderSlots(flow))
        state.editSlot(flow, -1, .36)
        assertEquals(input, library.catalog.copies.getValue(original).input)
        assertTrue(manager.create("Duplicate", original))
        val duplicate = assertNotNull(state.sliderBrushId)
        assertEquals(.36, state.sliderSlots(flow)[0])
        state.editSlot(flow, 0, null)
        assertFalse(duplicate in library.catalog.slotOverrides)
        library.select(original)
        assertEquals(.36, state.sliderSlots(flow)[0])
        manager.export(listOf(original), "Export")
        val saved = assertIs<BrushPrompt.Export>(manager.prompt).transfer
        manager.delete(setOf(original))
        assertFalse(original in library.catalog.slotOverrides)
        assertTrue(manager.receive(saved))
        assertEquals(.36, state.sliderSlots(flow)[0])
        state.setSlotScope(assertNotNull(state.sliderBrushId), false)
        assertEquals(flow.defaults, state.sliderSlots(flow))
    }
}
