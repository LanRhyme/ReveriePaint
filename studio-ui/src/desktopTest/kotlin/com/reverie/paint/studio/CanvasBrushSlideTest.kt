// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class CanvasBrushSlideTest {
    private val state = StudioState().apply {
        document = StudioDocument(800, 600, emptyList(), -1, false, false, false)
        diameter = 24f
        opacity = .25f
        sampling.brushSlideAdjustEnabled = true
    }
    private val slide = CanvasBrushSlide(state)
    private val preview = state.toolPreview
    private val start = Offset(300f, 200f)

    private fun move(dx: Float, dy: Float, density: Float = 1f) =
        slide.move(start + Offset(dx, dy), density)

    @Test fun strictTenDpThresholdLocksTheFirstAxisAndUsesTheOriginalDiameter() {
        slide.begin(start)
        assertFalse(move(12f, -16f, 2f))
        assertFalse(slide.active || preview.visible)
        assertNull(state.actions.message)
        assertTrue(move(0f, -180f, 2f))
        assertTrue(slide.active && preview.pinned && preview.brushSize)
        assertEquals(48f, state.diameter)
        assertEquals("48", state.actions.argument)
        assertTrue(move(400f, 180f, 2f))
        assertEquals(12f, state.diameter)
        assertEquals(.25f, state.opacity)
        assertTrue(move(0f, 0f, 2f))
        assertEquals(24f, state.diameter)
        slide.finish()
        assertFalse(slide.active || preview.visible)
        assertFalse(move(0f, -90f))
    }

    @Test fun equalAxesAdjustOpacityEvenWithTheFlowSliderSelected() {
        state.quickSliderMode = 1
        val flow = state.brushFlow
        slide.begin(start)
        assertTrue(move(260f, -260f, 2f))
        assertEquals(.75f, state.opacity)
        assertEquals(flow, state.brushFlow)
        assertTrue(preview.pinned && !preview.size && !preview.flow)
        assertEquals(Res.string.toast_brush_opacity, state.actions.message)
        assertEquals(Res.drawable.ic_droplet, state.actions.icon)
        assertEquals(75, state.actions.argument)
        assertTrue(move(-260f, 560f))
        assertEquals(.01f, state.opacity)
        assertEquals(24f, state.diameter)
        assertTrue(move(260f, 0f))
        assertEquals(1f, state.opacity)
    }

    @Test fun opacityFollowsFillAndGradientWithoutChangingTheBrush() {
        for (tool in listOf(StudioTool.Fill, StudioTool.LinearGradient)) {
            state.tool = tool
            state.updateToolOpacity(tool, .75)
            slide.begin(start)
            assertTrue(move(-130f, 0f))
            assertEquals(.25, state.toolOpacity)
            slide.finish()
        }
        assertEquals(.25, state.sampling.fill.opacity)
        assertEquals(.25f, state.gradient.opacity)
        assertEquals(.25f, state.opacity)
    }

    @Test fun slideUsesBrushLimitsEvenOnAShapeWithSeparateStrokeWidth() {
        state.tool = StudioTool.Rectangle
        val width = state.shapeOptions.strokeWidth
        slide.begin(start)
        assertTrue(move(0f, -720f))
        assertEquals(400f, state.diameter)
        assertTrue(preview.brushSize)
        assertEquals(width, state.shapeOptions.strokeWidth)
        assertTrue(move(0f, 180f))
        assertEquals(6f, state.diameter)
        assertEquals(Res.string.toast_brush_size, state.actions.message)
        assertEquals(Res.drawable.ic_brush, state.actions.icon)
        assertEquals("6.0", state.actions.argument)
        assertTrue(move(0f, 720f))
        assertEquals(1f, state.diameter)
    }

    @Test fun liquifySizeUsesHalfTheLongEdgeAndHorizontalSlideLeavesStrengthAlone() {
        state.tool = StudioTool.Liquify
        state.liquify = state.liquify.copy(size = 62.25f, strength = .6f)
        slide.begin(start)
        assertTrue(move(0f, -90f))
        assertEquals(124.5f, state.liquify.size)
        assertEquals("125", state.actions.argument)
        assertTrue(preview.pinned && preview.size && !preview.brushSize)
        assertTrue(move(0f, -360f))
        assertEquals(400f, state.liquify.size)
        assertTrue(move(0f, 360f))
        assertEquals(8f, state.liquify.size)
        assertEquals(24f, state.diameter)
        slide.finish()
        slide.begin(start)
        assertTrue(move(130f, 0f))
        assertEquals(.75f, state.opacity)
        assertEquals(.6f, state.liquify.strength)
        assertEquals(8f, state.liquify.size)
    }

    @Test fun aNewPinnedPreviewOfTheSameKindSurvivesTheOldSlide() {
        slide.begin(start)
        assertTrue(move(130f, 0f))
        val revision = preview.revision
        preview.show(size = false, pinned = true)
        assertNotEquals(revision, preview.revision)
        assertTrue(move(-130f, 0f))
        assertEquals(.75f, state.opacity)
        slide.finish()
        slide.finish()
        assertTrue(preview.visible && preview.pinned)
    }

    @Test fun toolChangeOrDisablingStopsWritesButKeepsTheRemainingTouchesCaptured() {
        slide.begin(start)
        assertTrue(move(0f, -90f))
        state.tool = StudioTool.Liquify
        val original = state.liquify
        assertTrue(move(0f, -180f))
        assertEquals(original, state.liquify)
        state.tool = StudioTool.Brush
        assertTrue(move(0f, -270f))
        assertEquals(48f, state.diameter)
        assertFalse(preview.visible)
        slide.finish()
        slide.begin(start)
        assertTrue(move(0f, 90f))
        state.sampling.brushSlideAdjustEnabled = false
        assertTrue(move(0f, 180f))
        assertTrue(slide.active)
        assertFalse(preview.visible)
        assertEquals(24f, state.diameter)
        slide.finish()
        slide.begin(start)
        assertFalse(move(130f, 0f))
    }

    @Test fun rejectsAnInvalidOrInterruptedStartBeforeTakingOwnership() {
        slide.begin(start)
        state.tool = StudioTool.Fill
        assertFalse(move(130f, 0f))
        slide.begin(start)
        assertFalse(move(0f, 90f, 0f))
        slide.begin(start)
        assertFalse(move(Float.NaN, 90f))
        assertNull(state.actions.message)
        state.toggleTouch()
        val revision = state.actions.revision
        slide.begin(start)
        assertFalse(move(0f, 90f))
        assertFalse(preview.visible || slide.active)
        assertEquals(revision, state.actions.revision)
    }

    @Test fun dismissingOrReplacingParameterizedMessagesClearsTheirArgument() {
        slide.begin(start)
        assertTrue(move(0f, 90f))
        val revision = state.actions.revision
        state.history.notifyAction(redo = false)
        assertEquals(revision + 1, state.actions.revision)
        assertEquals(Res.string.toast_undo, state.actions.message)
        assertNull(state.actions.argument)
        assertTrue(move(0f, -90f))
        assertEquals("48", state.actions.argument)
        state.history.dismiss()
        assertNull(state.actions.message)
        assertNull(state.actions.argument)
    }
}
