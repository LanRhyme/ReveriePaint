// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCursorGeometry
import com.reverie.paint.studio.home.CursorPreferences
import kotlin.test.*

class StudioBrushCursorTest {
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
