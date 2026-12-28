// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.model.GradientHandleId
import com.reverie.paint.studio.GradientHandleGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GradientStateTest {
    @Test fun reversedStopDragRestoresOnlyTheCanceledMove() {
        val state = GradientState()
        val original = listOf(
            GradientColorStop(0f, 1), GradientColorStop(.125f, 2),
            GradientColorStop(.625f, 3), GradientColorStop(1f, 4),
        )
        state.setCustomStops(original)
        state.reverse = true
        state.reset(Offset.Zero, Offset(400f, 0f))
        val point = Offset(150f, 0f)
        val handle = GradientHandleGeometry.hit(state.p1, state.p2, point, 1f, 1f, state.stops, state.reverse)
        assertEquals(GradientHandleId.STOP_BASE + 1, handle)
        val next = GradientHandleGeometry.stopPosition(state.p1, state.p2, Offset(200f, 100f), state.reverse)
        for (cancel in listOf(true, false)) {
            state.beginHandleDrag(point, handle)
            state.moveStop(requireNotNull(next))
            assertEquals(original[1], state.stops[1])
            assertEquals(original[2].copy(position = .5f), state.stops[2])
            state.finishHandleDrag(cancel)
            assertEquals(GradientHandleId.NONE, state.activeHandle)
            assertTrue(state.active)
            if (cancel) assertEquals(original, state.stops.toList())
        }
        val saved = state.stops.toList()
        assertEquals(.5f, saved[2].position)
        state.beginHandleDrag(state.p1, GradientHandleId.START)
        state.p1 = Offset(-40f, 70f)
        state.finishHandleDrag(cancel = true)
        assertEquals(Offset.Zero, state.p1)
        assertEquals(saved, state.stops.toList())
    }
}
