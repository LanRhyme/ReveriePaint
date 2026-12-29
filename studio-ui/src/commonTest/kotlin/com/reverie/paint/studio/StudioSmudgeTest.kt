// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushGroupIds
import com.reverie.paint.model.BrushSizeLimits
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.studio.home.CursorPreferences
import kotlin.test.*

class StudioSmudgeTest {
    private val basic = "k)_Blender_Basic.kpp"
    private val other = "k)_Blender_Soft.kpp"
    private val ink = "b)_Basic-1.kpp"
    private val brush = StudioPresetSettings(StudioPreset(ink, .4f, 0f, .1f), 75f, .51f)
    private val blender = StudioPresetSettings(
        StudioPreset(basic, .85f, 0f, .2f, PresetDynamics.load("mask=-1\n@SmudgeMode=1")), 63f, .67f,
    )
    private val state = StudioState()

    @Test fun defaultPinsAndShortcutMatchAndroidWhileCustomBindingsSurvive() {
        assertEquals(listOf("brush", "eraser", "smudge", "fill", "lasso"), defaultToolPins)
        assertEquals(listOf("smudge", "picker"), restoreToolPins("smudge,picker"))
        assertEquals(listOf("tool_smudge"), supportedTopBarActions(listOf("tool_smudge", "tool_smudge")))
        assertEquals(StudioTool.Smudge, StudioShortcuts.Default.owner("S"))
        val old = StudioShortcuts.decode("tool_brush\tS")
        assertEquals(StudioTool.Brush, old.owner("S"))
        assertTrue(old.keys(StudioTool.Smudge).isEmpty())
        assertEquals(StudioTool.Brush, StudioShortcuts.decode(old.encode()).owner("S"))
    }

    @Test fun builtInParametersStaySeparateDuringTemporaryToolsAndSizeDragCancel() {
        state.diameter = 17f
        state.opacity = .35f
        state.brushFlow = .55f
        val previous = StudioSliderParameter(state, PresetSlider.OPACITY)
        state.tool = StudioTool.Smudge
        assertTrue(state.smudgeActive)
        assertFalse(state.canEditRasterSurface)
        assertNull(state.activePreset)
        state.diameter = 53f
        state.opacity = .74f
        state.brushFlow = .2f
        previous.update(.8, false)
        state.keyboard.beginSizeDrag(0f, 1f)
        state.keyboard.dragSize(35f)
        assertTrue(state.diameter > 53f)
        state.cancelShortcutInput()
        assertEquals(53f, state.smudgeDiameter)
        assertEquals(.74f, state.smudgeOpacity)
        assertEquals(.2f, state.smudgeFlow)
        assertEquals(17f, state.diameterFor(StudioTool.Brush))
        assertEquals(48f, state.diameterFor(StudioTool.Eraser))
        state.tool = StudioTool.Picker
        state.finishPicker(StudioTool.Picker, StudioTool.Smudge)
        assertEquals(53f, state.cursorDiameter)
        state.tool = StudioTool.Brush
        assertEquals(17f, state.diameter)
        assertEquals(.35f, state.opacity)
        assertEquals(.55f, state.brushFlow)
        val cursor = StudioBrushCursor()
        val options = CursorPreferences(brushMode = 1, eraserMode = 2)
        assertFalse(cursor.visible(options, StudioTool.Smudge))
        cursor.touching = true
        assertTrue(cursor.visible(options, StudioTool.Smudge))
    }

    @Test fun preferBasicThenAvailableBlendersAndAllowAnExplicitBuiltInChoice() {
        assertNull(state.preferredSmudgePreset(listOf(ink)))
        assertEquals(other, state.preferredSmudgePreset(listOf(ink, other)))
        assertEquals(basic, state.preferredSmudgePreset(listOf(other, basic)))
        state.smudgePresetId = other
        assertNull(state.preferredSmudgePreset(listOf(ink, basic)))
        assertEquals(other, state.preferredSmudgePreset(listOf(ink, basic, other)))
        state.smudgeUseBuiltin()
        assertNull(state.preferredSmudgePreset(listOf(ink, basic, other)))
    }

    @Test fun loadedSmudgeUsesIndependentPresetCategoryLimitsAndUndoableWorkbenchEdits() {
        state.kritaAvailable = true
        val library = state.presets
        library.names = listOf(ink, other, basic)
        library.defaults = brush
        brush.applyTo(state)
        state.diameter = 100f
        state.smudgeDiameter = 38f
        var loads = 0
        library.select = { id ->
            assertEquals(basic, id)
            loads++
            state.smudgeUsePreset(id, blender.preset, blender)
        }
        state.tool = StudioTool.Smudge
        assertEquals(1, loads)
        assertTrue(assertNotNull(state.activePreset).dynamics.smudgeActive)
        assertEquals(BrushGroupIds.BLEND, state.activeCategory)
        StudioBrushLibrary(state).setCategory(BrushGroupIds.RECENT)
        assertEquals(BrushGroupIds.ALL, library.category)
        assertEquals(basic, state.sliderBrushId)
        assertEquals(ink, state.presetFor(StudioTool.Brush)?.filename)
        assertNull(state.presetFor(StudioTool.Eraser))
        state.setSlotScope(basic, true)
        state.editSlot(PresetSlider.FLOW, 0, .36)
        val initial = BrushWorkbenchSnapshot(state)
        state.diameter = 48f
        state.opacity = .22f
        state.brushFlow = .9f
        assertTrue(initial.changed(state))
        initial.revert(state)
        assertEquals(blender, state.currentSettings())
        assertFalse(initial.changed(state))
        state.diameter = 71f
        state.opacity = .21f
        state.brushFlow = .3f
        state.tool = StudioTool.Eraser
        assertNull(state.sliderBrushId)
        assertEquals(48f, state.diameter)
        assertEquals(1f, state.opacity)
        assertEquals(1f, state.brushFlow)
        state.tool = StudioTool.Brush
        assertEquals(ink, state.sliderBrushId)
        assertEquals(100f, state.diameter)
        assertEquals(.51f, state.opacity)
        assertEquals(.4f, state.brushFlow)
        state.rememberPresetEdits()
        assertEquals(71f, library.parameters[StudioPresetKey(StudioTool.Smudge, basic)]?.size)
        assertEquals(100f, library.parameters[StudioPresetKey(StudioTool.Brush, ink)]?.size)
        state.tool = StudioTool.Smudge
        assertEquals(1, loads)
        assertEquals(.36, state.sliderSlots(PresetSlider.FLOW)[0])
        assertEquals(BrushGroupIds.RECENT, state.activeCategory)
        assertEquals(.21f, state.opacity)
        assertEquals(.3f, state.brushFlow)
        state.brushSizeScalesWithCanvas = false
        library.catalog = library.catalog.copy(
            sizeLimits = mapOf(ink to BrushSizeLimits(1.0, 80.0), basic to BrushSizeLimits(1.0, 56.0)),
        )
        assertEquals(56f, state.diameterFor(StudioTool.Smudge))
        assertEquals(80f, state.diameterFor(StudioTool.Brush))
        assertEquals(48f, state.diameterFor(StudioTool.Eraser))
        assertEquals(71f, state.requestedDiameter)
        StudioBrushLibrary(state).reset(basic)
        assertEquals(blender, state.currentSettings())
        assertFalse(state.presetModified(basic))
        state.smudgeUseBuiltin()
        assertNull(state.activePreset)
        assertEquals(38f, state.diameter)
        state.tool = StudioTool.Brush
        state.tool = StudioTool.Smudge
        assertEquals(1, loads)
        assertEquals(brush.preset, library.active)
    }
}
