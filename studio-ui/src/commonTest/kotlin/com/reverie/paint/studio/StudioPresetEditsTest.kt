// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioPresetEditsTest {
    private val dynamics = PresetDynamics.load("mask=0\nSize|1|pressure|1|0,0;1,1;")
    private val defaults = StudioPresetSettings(StudioPreset("ink.kpp", .7f, 10f, .3f, dynamics), 6f, .6f)
    private val key = StudioPresetKey(StudioTool.Brush, defaults.filename)
    private val state = StudioState().apply {
        presets.defaults = defaults
        defaults.applyTo(this)
    }

    @Test fun snapshotIncludesPendingValuesAndResetsWithoutUpdatingTheLibrary() {
        state.diameter = 96f
        val captured = state.snapshotPresetParameters()
        assertTrue(state.presets.parameters.isEmpty())
        assertTrue(state.snapshotPresetEdits().isEmpty())
        state.rememberPresetEdits()
        assertEquals(captured, state.presets.parameters.toMap())
        defaults.applyTo(state)
        assertTrue(state.snapshotPresetParameters().isEmpty())
        assertEquals(captured, state.presets.parameters.toMap())
        state.rememberPresetEdits()
        assertTrue(state.presets.parameters.isEmpty())
        assertEquals(96f, captured.getValue(key).size)
    }

    @Test fun portableFlowAndPresetFlowHaveIndependentWorkbenchHistory() {
        state.portableBrushFlow = .63f
        val initial = BrushWorkbenchSnapshot(state)
        assertEquals(.7f, state.brushFlow)
        state.brushFlow = .22f
        assertEquals(.22f, state.snapshotPresetParameters()[key]?.flow)
        assertFalse(state.presetModified("ink.kpp"))
        initial.revert(state)
        assertEquals(.7f, state.brushFlow)
        state.chooseQuickBrush(BrushTip.Soft)
        val portable = BrushWorkbenchSnapshot(state)
        assertEquals(.63f, state.brushFlow)
        state.brushFlow = Float.NaN
        assertFalse(portable.changed(state))
        state.brushFlow = .14f
        assertTrue(portable.changed(state))
        portable.revert(state)
        assertFalse(portable.changed(state))
        assertEquals(.63f, state.brushFlow)
        assertEquals(.6f, state.opacity)
        assertNull(state.presets.active)
    }

    @Test fun changingToAQuickBrushRetainsThePreviousPresetBeforeReplacingTheSize() {
        assertNull(state.presetEdits("ink.kpp"))
        state.diameter = 196f
        state.opacity = .25f
        val previous = state.snapshotPresetParameters()[key]
        assertNotNull(previous)
        state.chooseQuickBrush(BrushTip.Pencil)
        assertEquals(BrushTip.Pencil.diameter, state.diameter)
        assertNull(state.activePreset)
        assertEquals(previous, state.presets.parameters[key])
        assertNull(state.presetEdits("ink.kpp"))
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
        assertEquals(previous?.parameters(), state.presets.parameters[key])
        assertNull(state.presets.edits["ink.kpp"])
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

    @Test fun rasterSurfaceUsesTheMaskBlendOrderAndResetsOnlyOneTabAtATime() {
        val texture = RasterSurface(
            texture = true, pattern = "Paper.png", scale = 2f, strength = .75f,
            invert = true, brightness = -.2f, contrast = 1.8f, textureMinimum = .37f,
            textureMode = 15, textureSoft = true,
        )
        val both = texture.copy(
            masking = true, maskTip = "Bristles.png", shape = 1, ratio = 2f, spacing = .3f,
            angle = 270f, blend = "subtract", flipX = true, flipY = true, scatter = .75f, scatterBothAxes = false,
            fade = .25f,
        )
        val mask = both.resetTab(StudioTab.TEXTURE)
        assertEquals(-1f, mask.textureMinimum)
        assertEquals(0, mask.textureMode)
        assertFalse(mask.textureSoft)
        assertTrue(mask.masking)
        assertEquals("Bristles.png", mask.maskTip)
        assertTrue(mask.flipX && mask.flipY)
        assertEquals(.75f, mask.scatter)
        assertFalse(mask.scatterBothAxes)
        assertEquals(.25f, mask.fade)
        assertEquals(1f, mask.resetTab(StudioTab.MASKING).fade)
        assertEquals(RasterSurface(), mask.resetTab(StudioTab.MASKING))
        assertEquals(texture, both.resetTab(StudioTab.MASKING))
        val modes = listOf(
            "multiply", "darken", "overlay", "dodge", "burn", "linear_dodge", "linear_burn",
            "hard_mix_photoshop", "hard_mix_softer_photoshop", "subtract",
        )
        modes.forEachIndexed { index, blend -> assertEquals(index, both.copy(blend = blend).blendCode) }
        assertEquals(0, both.copy(blend = "unknown").blendCode)
    }

    @Test fun missingRasterAssetsDisableOnlyTheAffectedOptionAndNeverSubstituteAGeneratedTip() {
        val surface = RasterSurface(
            texture = true, pattern = "Paper.png", masking = true, maskTip = "Bristles.png", shape = 1,
        )
        val patterns = setOf(surface.pattern)
        val tips = setOf(surface.maskTip)
        assertEquals(surface, surface.withAvailableAssets(patterns, tips))
        assertEquals(
            surface.copy(texture = false, pattern = ""),
            surface.withAvailableAssets(emptySet(), tips),
        )
        assertEquals(
            surface.copy(masking = false, maskTip = ""),
            surface.withAvailableAssets(patterns, emptySet()),
        )
        val generated = surface.copy(maskTip = "")
        assertEquals(generated, generated.withAvailableAssets(patterns, emptySet()))
        assertEquals(RasterSurface(), RasterSurface(texture = true).withAvailableAssets(emptySet(), emptySet()))
    }

    @Test fun rasterWorkbenchRevertsBothTabsIndependentlyOfThePresetLibrary() {
        val state = StudioState()
        val before = RasterSurface(texture = true, pattern = "Paper.png", masking = true, shape = 1)
        state.rasterSurface = before
        val initial = BrushWorkbenchSnapshot(state)
        assertFalse(initial.changed(state))
        for (edited in listOf(
            before.copy(textureMinimum = 0f),
            before.copy(textureMode = 5),
            before.copy(textureSoft = true),
            before.copy(fade = 0f),
            before.copy(texture = false, maskTip = "Ink.png"),
        )) {
            state.rasterSurface = edited
            assertTrue(initial.changed(state))
            initial.revert(state)
            assertEquals(before, state.rasterSurface)
        }
        assertFalse(initial.changed(state))
        assertTrue(state.presets.edits.isEmpty())
        state.kritaAvailable = true
        val krita = BrushWorkbenchSnapshot(state)
        state.rasterSurface = RasterSurface()
        assertFalse(krita.changed(state))
        krita.revert(state)
        assertEquals(RasterSurface(), state.rasterSurface)
    }
}
