// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioPresetEditsTest {
    private val dynamics = PresetDynamics.load("mask=0\nSize|1|pressure|1|0,0;1,1;")
    private val defaults = StudioPresetSettings(StudioPreset("ink.kpp", .7f, 10f, .3f, dynamics), 6f, .6f)
    private val state = StudioState().apply {
        presets.defaults = defaults
        defaults.applyTo(this)
    }

    @Test fun changingToAQuickBrushRetainsThePreviousPresetBeforeReplacingTheSize() {
        assertNull(state.presetEdits("ink.kpp"))
        state.diameter = 196f
        state.opacity = .25f
        val previous = state.presetEdits("ink.kpp")
        assertNotNull(previous)
        state.chooseQuickBrush(BrushTip.Pencil)
        assertEquals(BrushTip.Pencil.diameter, state.diameter)
        assertNull(state.activePreset)
        assertEquals(previous, state.presetEdits("ink.kpp"))
        assertNull(state.presetEdits("other.kpp"))
    }

    @Test fun revertingAWorkbenchSessionRestoresEditsThatPredateTheSession() {
        state.diameter = 120f
        val initial = BrushWorkbenchSnapshot(state)
        val previous = state.currentSettings()
        val smoothing = state.smoothing
        assertFalse(initial.changed(state))
        state.smoothing = smoothing.copy(strength = .9)
        state.presets.active = defaults.preset.copy(flow = .44f, dynamics = dynamics.withMask(true))
        state.opacity = .42f
        assertTrue(initial.changed(state))
        initial.revert(state)
        assertFalse(initial.changed(state))
        assertEquals(previous, state.presets.edits["ink.kpp"])
        assertEquals(smoothing, state.smoothing)
        defaults.applyTo(state)
        state.rememberPresetEdits()
        assertTrue(state.presets.edits.isEmpty())
    }

    @Test fun aDelayedRevertCannotOverwriteANewPreset() {
        val initial = BrushWorkbenchSnapshot(state)
        val other = StudioPresetSettings(defaults.preset.copy(filename = "other.kpp"), 200f, .1f)
        other.applyTo(state)
        initial.revert(state)
        assertEquals(other, state.currentSettings())
    }
}
