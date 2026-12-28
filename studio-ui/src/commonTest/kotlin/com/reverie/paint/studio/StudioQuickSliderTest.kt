// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.PresetSlider
import kotlin.test.*

class StudioQuickSliderTest {
    @Test fun fineStepsRespectTheAndroidThresholdsAndTheActiveLimit() {
        with(PresetSlider.SIZE) {
            assertEquals(4.1, fineStep(4.0, true, .5, 200.0))
            assertEquals(5.5, fineStep(5.0, true, .5, 200.0))
            assertEquals(19.5, fineStep(19.0, true, .5, 200.0))
            assertEquals(21.0, fineStep(20.0, true, .5, 200.0))
            assertEquals(75.5, fineStep(75.0, true, .5, 75.5))
            assertEquals(95.0, fineStep(100.0, false, .5, 200.0))
            assertEquals(.5, fineStep(.5, false, .5, 200.0))
            assertEquals("4.0", formatSlot(4.0))
            assertEquals("20", formatSlot(20.6))
        }
        assertEquals("4.00", quickSliderSize(4.0))
        assertEquals("25.5", quickSliderSize(25.5))
        assertEquals("100", quickSliderSize(100.5))
        assertEquals("38%", PresetSlider.FLOW.formatSlot(.375))
        assertEquals(.01, PresetSlider.FLOW.fineStep(0.0, false))
        assertEquals(1.0, PresetSlider.OPACITY.fineStep(1.0, true))
    }

    @Test fun switchingToolsDoesNotRedirectAQueuedCommit() {
        val state = StudioState()
        val opacity = StudioSliderParameter(state, PresetSlider.OPACITY)
        opacity.update(0.0, false)
        assertEquals(0f, state.opacity)
        state.tool = StudioTool.LinearGradient
        opacity.update(.25, false)
        assertEquals(0f, state.opacity)
        assertEquals(1f, state.gradient.opacity)
        StudioSliderParameter(state, PresetSlider.OPACITY).update(0.0, false)
        assertEquals(.01f, state.gradient.opacity)
        state.tool = StudioTool.Fill
        StudioSliderParameter(state, PresetSlider.OPACITY).update(0.0, false)
        assertEquals(0.0, state.sampling.fill.opacity)
    }

    @Test fun numericValuesAndPresetSlotsRespectShapeAndLiquifyLimits() {
        val state = StudioState().apply { diameter = 10f }
        state.tool = StudioTool.Rectangle
        val width = StudioSliderParameter(state, PresetSlider.SIZE)
        width.update(350.0, false)
        assertEquals(100f, state.shapeOptions.strokeWidth)
        state.tool = StudioTool.Liquify
        val strength = StudioSliderParameter(state, PresetSlider.OPACITY)
        strength.update(0.0, false)
        assertEquals(.05f, state.liquify.strength)
        val size = StudioSliderParameter(state, PresetSlider.SIZE)
        size.update(4000.0, false)
        size.update(Double.NaN, false)
        assertEquals(LiquifyOptions.MAX, state.liquify.size)
        assertEquals(10f, state.diameter)
        assertEquals(1f, state.opacity)
    }
}
