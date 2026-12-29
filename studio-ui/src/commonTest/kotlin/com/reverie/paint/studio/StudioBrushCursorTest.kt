// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.BrushCursorGeometry
import com.reverie.paint.studio.home.CursorPreferences
import kotlin.test.*

class StudioBrushCursorTest {
    @Test fun cursorUsesTheActiveTipAndAddsTheCanvasRotationOnce() {
        val cursor = StudioBrushCursor()
        val state = StudioState()
        fun angle(tool: StudioTool = StudioTool.Brush) = cursor.degrees(state, tool)
        assertEquals(0f, angle())
        state.tip = BrushTip.Krita
        state.autoTip = KritaTip(angle = -30f)
        assertEquals(-30f, angle())
        state.viewport.rotateQuarter(clockwise = true)
        assertEquals(60f, angle())
        val dynamics = PresetDynamics.load("mask=-1\n@TipRotation=25")
        val preset = StudioPreset("test.kpp", 1f, -10f, .1f, dynamics)
        state.activePreset = preset
        assertEquals(105f, angle())
        assertEquals(90f, angle(StudioTool.Liquify))
        assertEquals(90f, angle(StudioTool.Eraser))
        state.eraser.settings = StudioPresetSettings(preset.copy(angle = 15f), 30f, 1f)
        assertEquals(130f, angle(StudioTool.Eraser))
        assertEquals(105f, angle())
    }

    @Test fun directionUsesDocumentDistanceAndOnlyAnEnabledDrawingAngleSensor() {
        val state = StudioState()
        val viewport = state.viewport
        viewport.resize(400, 400, 100, 100, fitToEdges = true)
        viewport.rotateQuarter(clockwise = true)
        val cursor = StudioBrushCursor()
        fun angle() = cursor.degrees(state, StudioTool.Brush)
        fun preset(rotation: String) = StudioPreset(
            "test.kpp", 1f, 10f, .1f, PresetDynamics.load("mask=-1\nRotation|$rotation|1|0,0;1,1;"),
        )
        state.activePreset = preset("1|drawingangle")
        cursor.moveTo(Offset(200f, 200f), viewport, down = true)
        cursor.moveTo(Offset(205f, 200f), viewport, down = false)
        assertEquals(100f, angle(), .001f)
        cursor.moveTo(Offset(208f, 200f), viewport, down = false)
        assertEquals(10f, angle(), .001f)
        cursor.moveTo(Offset(72f, 80f), viewport, down = true)
        assertEquals(10f, angle(), .001f)
        state.activePreset = preset("0|drawingangle")
        assertEquals(100f, angle())
        state.activePreset = preset("1|pressure")
        assertEquals(100f, angle())
    }

    @Test fun drawingAndHoverModesAreIndependentForThePenAndItsEraser() {
        val cursor = StudioBrushCursor()
        val options = CursorPreferences(brushMode = 1, eraserMode = 2)
        assertFalse(cursor.visible(options, StudioTool.Brush))
        assertTrue(cursor.visible(options, StudioTool.Eraser))
        cursor.touching = true
        assertTrue(cursor.visible(options, StudioTool.Brush))
        assertFalse(cursor.visible(options, StudioTool.Eraser))
        cursor.eraser = true
        assertFalse(cursor.visible(options, StudioTool.Brush))
        cursor.clear()
        assertFalse(cursor.eraser)
        assertFalse(cursor.touching)
        assertFalse(BrushCursorGeometry.visible(0, touching = true, hovering = true))
        assertFalse(BrushCursorGeometry.visible(3, touching = false, hovering = false))
        assertTrue(BrushCursorGeometry.visible(3, touching = true, hovering = false))
        assertTrue(BrushCursorGeometry.visible(3, touching = false, hovering = true))
    }

    @Test fun roundDabsAndKritaSizeCurvesReflectMappedPressure() {
        fun preset(size: String) = StudioPreset("test.kpp", 1f, 0f, .1f, PresetDynamics.load("mask=-1\nSize|$size"))
        val full = preset("0|pressure|1|0,0;1,1;")
        val line = preset("1|pressure|1|0,0.2;1,1;")
        val curve = preset("1|pressure|1|0,0;0.5,0.8;1,1;")
        val random = preset("1|fuzzy|1|0,0;1,1;")
        assertEquals(.575f, cursorSizeFraction(.5f, null), 1e-5f)
        assertEquals(.6f, cursorSizeFraction(.5f, line), 1e-5f)
        assertEquals(.8f, cursorSizeFraction(.5f, curve), 1e-5f)
        assertEquals(1f, cursorSizeFraction(.5f, full))
        assertEquals(1f, cursorSizeFraction(.5f, random))
        assertEquals(1f, cursorSizeFraction(Float.NaN, line))
        assertEquals(24f, BrushCursorGeometry.outlineRadius(40f, 2f, .6f, true))
        assertEquals(40f, BrushCursorGeometry.outlineRadius(40f, 2f, .6f, false))
        assertEquals(2f, BrushCursorGeometry.outlineRadius(40f, Float.NaN, .6f, true))
    }
}
