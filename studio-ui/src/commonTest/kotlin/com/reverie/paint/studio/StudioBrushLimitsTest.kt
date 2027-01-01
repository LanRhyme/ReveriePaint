// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCursorGeometry
import kotlin.test.*

class StudioBrushLimitsTest {
    @Test fun theCanvasLimitsDocumentPixelsWhileZoomAndPressureOnlyScaleTheOutline() {
        val state = StudioState()
        assertTrue(state.brushSizeScalesWithCanvas)
        state.diameter = 201f
        state.eraser.diameter = 152f
        val doc = state.document.copy(width = 99, height = 151)
        state.document = doc
        assertEquals(75.5f, state.diameter)
        assertEquals("75.5 px", state.diameterText)
        state.viewport.resize(600, 600, doc.width, doc.height)
        state.viewport.zoom(true)
        state.viewport.mirror()
        state.viewport.rotate(true)
        val scale = state.viewport.scale
        val halfPressure = cursorSizeFraction(.5f, null)
        for (tool in listOf(StudioTool.Brush, StudioTool.Eraser)) {
            state.tool = tool
            assertEquals(75.5f, state.cursorDiameter)
            val radius = BrushCursorGeometry.outlineRadius(state.cursorDiameter, scale, halfPressure, true)
            assertEquals(75.5f * scale * .575f / 2, radius, .001f)
        }
        state.tool = StudioTool.Liquify
        assertEquals(state.liquify.size, state.cursorDiameter)
        state.tool = StudioTool.Line
        state.resizeTip(1.25f)
        assertEquals(201f, state.requestedDiameter)
        state.tool = StudioTool.Brush
        state.document = doc.copy(width = 1, height = 1)
        assertEquals(1.1f, state.diameter)
        state.document = doc.copy(width = 8192)
        assertEquals(201f, state.diameter)
        state.diameter = 900f
        assertEquals(900f, state.diameter)
        state.diameter = 2000f
        assertEquals(1000f, state.diameter)
        state.document = doc
        state.resizeTip(.5f)
        state.document = doc.copy(width = 8192)
        assertEquals(37.75f, state.diameter)
    }

    @Test fun openingSmallDocumentsAndTogglingTheLimitDoNotEditAPreset() {
        val state = StudioState()
        val preset = StudioPreset("Basic.kpp", .7f, 0f, .2f)
        val defaults = StudioPresetSettings(preset, 180f, 1f)
        state.presets.defaults = defaults
        state.document = state.document.copy(width = 80, height = 120)
        defaults.applyTo(state)
        val snapshot = BrushWorkbenchSnapshot(state)
        assertEquals(60f, state.diameter)
        assertFalse(state.presetModified(preset.filename))
        val manager = StudioBrushLibrary(state)
        manager.setSizeLimits(preset.filename, maximum = 90.0)
        assertNull(state.presets.catalog.sizeLimits[preset.filename])
        state.brushSizeScalesWithCanvas = false
        assertEquals(180f, state.diameter)
        assertFalse(snapshot.changed(state))
        state.rememberPresetEdits()
        assertTrue(state.presets.edits.isEmpty())
        state.brushSizeScalesWithCanvas = true
        state.diameter = 35f
        assertTrue(snapshot.changed(state))
        snapshot.revert(state)
        assertEquals(60f, state.diameter)
        state.document = state.document.copy(width = 500)
        assertEquals(180f, state.diameter)
        state.brushSizeScalesWithCanvas = false
        manager.setSizeLimits(preset.filename, maximum = 90.0)
        assertEquals(90f, state.diameter)
        state.brushSizeScalesWithCanvas = true
        state.diameter = 220f
        state.brushSizeScalesWithCanvas = false
        assertEquals(90f, state.diameter)
        state.brushSizeScalesWithCanvas = true
        assertEquals(220f, state.diameter)
        assertEquals(90.0, state.brushLimits.maximum)
    }
}
