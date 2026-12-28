// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientHandleId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudioGradientDraftTest {
    private val state = StudioState()
    private val draft = state.gradientDraft

    private fun create(start: Offset = Offset.Zero, end: Offset = Offset(400f, 0f)) {
        draft.begin(start, GradientHandleId.NONE)
        draft.move(end)
        draft.release(cancel = false)
    }

    private fun stops(vararg positions: Float) = positions.mapIndexed { i, t -> GradientColorStop(t, i) }

    @Test fun newDragIsDiscardedOnCancelAndOnlyShortCreationsGetTheDefaultDiagonal() {
        val point = Offset(-20f, 8f)
        assertEquals(GradientHandleId.NONE, draft.hit(point, 1f))
        draft.begin(point, GradientHandleId.NONE)
        assertTrue(draft.active)
        assertTrue(draft.dragging)
        assertEquals(GradientHandleId.END, draft.handle)
        draft.move(Offset(2048f, -800f))
        draft.release(cancel = true)
        assertFalse(draft.active)
        assertFalse(draft.dragging)
        assertEquals(Offset.Zero, draft.start)
        assertEquals(Offset.Zero, draft.end)

        state.viewport.applyGesture(state.viewport.view.copy(zoom = 2f))
        create(point, point + Offset(3f, 0f))
        assertEquals(point, draft.start)
        assertEquals(point + Offset(75f, 75f), draft.end)
        assertFalse(draft.dragging)
        draft.begin(draft.end, GradientHandleId.END)
        draft.move(point)
        draft.release(cancel = false)
        assertEquals(point, draft.end)
        assertNull(GradientHandleGeometry.stopPosition(point, point, point, false))
        draft.clear()
        create(point, point + Offset(4f, 0f))
        assertEquals(point + Offset(4f, 0f), draft.end)
    }

    @Test fun hitRadiusUsesDensityAndZoomAndTheWholeSegmentTranslatesFromItsInitialAnchor() {
        create()
        state.viewport.applyGesture(state.viewport.view.copy(zoom = 4f))
        assertEquals(GradientHandleId.START, draft.hit(Offset(-13f, 0f), 2f))
        assertEquals(GradientHandleId.END, draft.hit(Offset(400f, 13f), 2f))
        assertEquals(GradientHandleId.NONE, draft.hit(Offset(400f, 14f), 2f))
        val down = Offset(90f, 12f)
        assertEquals(GradientHandleId.NONE, draft.hit(down, 1f))
        assertEquals(GradientHandleId.MID_BODY, draft.hit(down, 2f))
        draft.begin(down, draft.hit(down, 2f))
        draft.move(Offset(300f, 50f))
        draft.move(Offset(50f, -12f))
        assertEquals(Offset(-40f, -24f), draft.start)
        assertEquals(Offset(360f, -24f), draft.end)
        draft.release(cancel = true)
        assertEquals(Offset.Zero, draft.start)
        assertEquals(Offset(400f, 0f), draft.end)
        draft.begin(draft.start, GradientHandleId.START)
        draft.move(Offset(-100f, -200f))
        draft.release(cancel = false)
        assertEquals(Offset(-100f, -200f), draft.start)
        assertEquals(Offset(400f, 0f), draft.end)
        draft.clear()
        assertEquals(GradientHandleId.NONE, draft.hit(Offset.Zero, 1f))
    }

    @Test fun reversedHandlesUseDisplayOrderAndProjectBackOntoTheOriginalRamp() {
        val original = stops(0f, .125f, .625f, 1f)
        state.gradient = StudioGradient(stops = original, reverse = true)
        create(Offset(10f, 20f), Offset(410f, 420f))
        val first = Offset(160f, 170f)
        assertEquals(GradientHandleId.STOP_BASE + 1, draft.hit(first, 1f))
        assertEquals(GradientHandleId.STOP_BASE + 2, draft.hit(Offset(360f, 370f), 1f))
        assertEquals(GradientHandleId.MID_BODY, draft.hit(Offset(60f, 70f), 1f))
        draft.begin(first, draft.hit(first, 1f))
        // An offset perpendicular to the diagonal must not affect the projected position.
        draft.move(Offset(290f, 140f))
        assertEquals(original[2].copy(position = .5f), state.gradient.stops[2])
        assertEquals(original[1], state.gradient.stops[1])
        draft.move(Offset(810f, 820f))
        assertTrue(StudioGradient.validStops(state.gradient.stops))
        assertEquals(.125f + StudioGradient.MIN_GAP, state.gradient.stops[2].position)
        state.gradient = state.gradient.copy(opacity = .3f)
        draft.release(cancel = true)
        assertEquals(original, state.gradient.stops)
        assertEquals(.3f, state.gradient.opacity)
        assertTrue(draft.active)
    }

    @Test fun interiorStopsWinOverEndpointsAndTheMidpointAndCannotCrossTheirNeighbors() {
        state.gradient = StudioGradient(stops = stops(0f, .02f, .5f, .7f, 1f))
        create()
        assertEquals(GradientHandleId.STOP_BASE + 1, draft.hit(Offset.Zero, 1f))
        val middle = Offset(200f, 0f)
        val handle = draft.hit(middle, 1f)
        assertEquals(GradientHandleId.STOP_BASE + 2, handle)
        draft.begin(middle, handle)
        draft.move(Offset(550f, 80f))
        draft.release(cancel = false)
        assertTrue(StudioGradient.validStops(state.gradient.stops))
        assertEquals(.7f - StudioGradient.MIN_GAP, state.gradient.stops[2].position, .000001f)
        assertEquals(.7f, state.gradient.stops[3].position)
        state.gradient = StudioGradient()
        assertEquals(GradientHandleId.MID_BODY, draft.hit(middle, 1f))
        draft.begin(middle, handle)
        assertFalse(draft.dragging)
    }

    @Test fun replacingThePresetDuringDragCannotResurrectOldStops() {
        state.gradient = StudioGradient(stops = stops(0f, .5f, 1f))
        create()
        val middle = Offset(200f, 0f)
        draft.begin(middle, draft.hit(middle, 1f))
        draft.move(Offset(100f, 80f))
        val replacement = StudioGradient(stops = stops(.1f, .8f))
        state.gradient = replacement
        draft.move(middle)
        draft.release(cancel = true)
        assertEquals(replacement, state.gradient)
    }
}
