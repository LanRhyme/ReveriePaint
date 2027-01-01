// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.BrushCursorGeometry
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.home.CursorPreferences
import kotlin.test.*

class StudioBrushCursorTest {
    @Test fun inclinationChangesSizeAndRoundnessIndependentlyOfTheBrushPressureSwitch() {
        val settings = StampPreset(
            24f, 1f, 1f, 0f, 1f, 1f,
            variation = StampVariation(roundnessMinimum = .5f),
            tilt = mapOf(
                StampAxisChannel.Size to DynamicOptionConfig("Size", true, BrushSensor.TILT_ELEVATION.id),
                StampAxisChannel.Ratio to DynamicOptionConfig("Ratio", true, BrushSensor.TILT_X.id),
            ),
        )
        val tilt = PenTilt.of(-30f, 0f)
        assertEquals(1f / 3f, cursorSizeFraction(.5f, null, settings, tilt), .001f)
        assertEquals(.375f, settings.cursorRatio(.5f, tilt))
        assertEquals(.75f, settings.cursorRatio(.5f, PenTilt.of(0f, 30f)))
        val off = settings.copy(input = settings.input.copy(pressureEnabled = false))
        assertEquals(2f / 3f, cursorSizeFraction(.5f, null, off, tilt), .001f)
        assertEquals(.5f, off.cursorRatio(.5f, tilt))
        assertEquals(1f, off.cursorRatio(.5f, PenTilt.Upright))
        assertEquals(1f, cursorSizeFraction(.5f, null, off))
    }

    @Test fun aBarrelCurveUsesThePenRollIndependentlyOfItsTiltDirection() {
        val state = StudioState()
        val cursor = StudioBrushCursor()
        val dynamics = PresetDynamics.load("mask=-1\nRotation|1|rotation|1|0,0;1,1;\nSize|1|rotation|1|0,0;1,1;")
        state.activePreset = StudioPreset("rotate.kpp", 1f, 12f, .1f, dynamics)
        cursor.tilt = PenTilt.of(0f, 0f, 90f)
        assertEquals(-78f, cursor.degrees(state, StudioTool.Brush), .001f)
        assertEquals(.75f, cursorSizeFraction(.4f, state.activePreset, tilt = cursor.tilt))
        cursor.tilt = PenTilt.of(30f, 15f, 90f)
        assertEquals(-78f, cursor.degrees(state, StudioTool.Brush), .001f)
        cursor.tilt = PenTilt.of(0f, 0f, -90f)
        assertEquals(102f, cursor.degrees(state, StudioTool.Brush), .001f)
        assertEquals(.25f, cursorSizeFraction(.4f, state.activePreset, tilt = cursor.tilt))
        cursor.clear()
        assertEquals(PenTilt.Upright, cursor.tilt)
    }

    @Test fun directionUsesScreenAxesAndAnUprightPenKeepsTheStaticAngle() {
        val state = StudioState()
        val cursor = StudioBrushCursor()
        fun angle() = cursor.degrees(state, StudioTool.Brush)
        val dynamics = PresetDynamics.load(
            "mask=-1\nRotation|1|ascension|1|0,0;1,1;\nSize|1|ytilt|1|0,0;1,1;",
        )
        val preset = StudioPreset("test.kpp", 1f, 12f, .1f, dynamics)
        state.activePreset = preset
        assertEquals(12f, angle())
        cursor.tilt = PenTilt.of(-30f, 0f)
        assertEquals(-78f, angle(), .001f)
        cursor.tilt = PenTilt.of(30f, 0f)
        assertEquals(102f, angle(), .001f)
        cursor.tilt = PenTilt.of(30f, 30f)
        assertEquals(147f, angle(), .001f)
        assertEquals(.5f, cursorSizeFraction(1f, preset, tilt = cursor.tilt))
        state.viewport.rotateQuarter(clockwise = true)
        assertEquals(237f, angle(), .001f)
        cursor.clear()
        assertEquals(PenTilt.Upright, cursor.tilt)
        assertEquals(102f, angle())
    }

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
