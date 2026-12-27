// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.PickerAfterAction
import kotlin.test.*

class StudioSamplingTest {
    @Test fun resetsManualSourcesEvenIfAnotherDocumentReusesTheSameLayerId() {
        with(StudioSampling()) {
            selection = selection.copy(sampleLayers = LayerSampling.CURRENT)
            syncReference(7)
            picker = LayerSampling.REFERENCE
            selection = selection.copy(sampleLayers = LayerSampling.REFERENCE)
            fill = fill.copy(sampleLayers = LayerSampling.ALL)
            syncReference(7)
            assertEquals(LayerSampling.ALL, fill.sampleLayers)
            syncReference(7, reset = true)
            assertEquals(LayerSampling.ALL, picker)
            assertEquals(LayerSampling.CURRENT, selection.sampleLayers)
            assertEquals(LayerSampling.REFERENCE, fill.sampleLayers)
            syncReference(null)
            assertEquals(LayerSampling.ALL, fill.sampleLayers)
            assertNull(notice)
            picker = LayerSampling.REFERENCE
            assertNotNull(notice)
            assertEquals(LayerSampling.ALL, picker)
        }
    }

    @Test fun cancellingAFillDragPreservesBothIndependentTolerances() {
        val state = StudioState()
        val drag = state.toleranceDrag
        drag.begin(Offset.Zero, state.sampling.fill.tolerance, fill = true)
        drag.move(Offset(15f, 0f), 1f, state)
        drag.move(Offset(93f, 0f), 1f, state)
        assertEquals(47, state.sampling.fill.tolerance)
        assertEquals(24, state.selectionOptions.tolerance)
        drag.cancel(state)
        assertEquals(16, state.sampling.fill.tolerance)
        assertEquals(24, state.selectionOptions.tolerance)
        assertFalse(drag.visible)
    }

    @Test fun pickerRestoresThePreviousToolOnlyWhenRequested() {
        val state = StudioState()
        state.tool = StudioTool.Fill
        state.tool = StudioTool.Picker
        with(state.sampling) {
            assertNull(afterPick(false, StudioTool.Picker))
            assertEquals(StudioTool.Eraser, afterPick(true, StudioTool.Eraser))
            after = PickerAfterAction.CONTINUE
            assertEquals(StudioTool.Picker, afterPick(true, StudioTool.Eraser))
            after = PickerAfterAction.PREVIOUS
            assertEquals(StudioTool.Fill, afterPick(false, StudioTool.Picker))
            after = PickerAfterAction.BRUSH
            assertEquals(StudioTool.Brush, afterPick(true, StudioTool.Eraser))
        }
    }
}
