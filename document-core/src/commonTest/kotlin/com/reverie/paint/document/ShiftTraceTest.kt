// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.LayerPose
import com.reverie.paint.model.Point2D
import kotlin.test.*

class ShiftTraceTest {
    @Test fun neighborsAreStrictSelectedKeyTimesIndependentOfHoldsAndPlaybackRange() {
        val track = RasterTrack(7, listOf(RasterKeyframe(2), RasterKeyframe(9), RasterKeyframe(12)), lastHold = 4)
        val other = RasterTrack(1, listOf(RasterKeyframe(7)), onion = true)
        val source = RasterTimeline(24, 8, 10, 9, listOf(other, track), customRange = true)
        fun at(time: Int) = source.copy(current = time).shiftTraceFrames(7)
        assertEquals(ShiftTraceFrames(null, 2), at(0))
        assertEquals(ShiftTraceFrames(null, 9), at(2))
        assertEquals(ShiftTraceFrames(2, 9), at(8))
        assertEquals(ShiftTraceFrames(2, 12), at(9))
        assertEquals(ShiftTraceFrames(9, null), at(12))
        assertEquals(ShiftTraceFrames(12, null), at(30))
        assertEquals(ShiftTraceFrames(7, null), source.shiftTraceFrames(1))
        assertEquals(ShiftTraceFrames(), source.shiftTraceFrames(0))
        assertEquals(ShiftTraceFrames(), source.copy(current = 7).shiftTraceFrames(1))
        val pose = LayerPose(2, px = 0f, py = 0f)
        val motionOnly = source.copy(tracks = emptyList(), motion = mapOf(7 to listOf(pose)))
        assertEquals(ShiftTraceFrames(), motionOnly.shiftTraceFrames(7))
    }

    @Test fun alignmentsAreIndependentAndSurviveClosingWithoutRetainingCanvasGestureMode() {
        val state = ShiftTraceState()
        assertEquals(state, state.adjust(1f, 3f))
        val first = state.toggle().adjust(1f, 3f, -10f, .8f)
        val both = first.copy(target = ShiftTraceTarget.NEXT).adjust(-2f, 4f, 5f, 1.25f)
        assertEquals(ShiftTransform(Point2D(1f, 3f), -10f, .8f), both.previous)
        assertEquals(ShiftTransform(Point2D(-2f, 4f), 5f, 1.25f), both.selected)
        val move = both.copy(gestureMode = ShiftTraceGestureMode.MOVE_CANVAS)
        assertEquals(move, move.adjust(4f, 2f, -2f, .9f))
        assertFalse(move.toggle().active)
        assertEquals(both, move.toggle().toggle())
        assertEquals(first.copy(target = both.target), both.reset(both.target))
        assertEquals(ShiftTransform(), both.reset(ShiftTraceTarget.PREV).previous)
        assertEquals(both.next, both.reset(ShiftTraceTarget.PREV).next)
        assertEquals(state.copy(active = true, target = both.target), both.reset())
    }

    @Test fun rotationWrapsAcrossTheSeamAndPinchesHavePerSampleAndTotalLimits() {
        val start = ShiftTraceState(active = true, previous = ShiftTransform(rotation = 179f))
        val wrapped = start.adjust(rotationDelta = -358f)
        assertEquals(-179f, wrapped.selected.rotation)
        assertEquals(start, wrapped.adjust(rotationDelta = 358f))
        val step = wrapped.adjust(rotationDelta = 60f, zoom = 50f)
        assertEquals(-164f, step.selected.rotation)
        assertEquals(1.4f, step.selected.scale)
        assertEquals(.7f, start.adjust(zoom = .01f).selected.scale)
        var current = start
        repeat(30) { current = current.adjust(zoom = 2f) }
        assertEquals(20f, current.selected.scale)
        repeat(30) { current = current.adjust(zoom = .5f) }
        assertEquals(.05f, current.selected.scale)
    }

    @Test fun invalidPointerDeltasCannotPoisonLaterGestures() {
        val state = ShiftTraceState(active = true)
        assertEquals(state, state.adjust(dx = Float.NaN, dy = 2f))
        assertEquals(state, state.adjust(dx = 1f, dy = Float.POSITIVE_INFINITY))
        assertEquals(state, state.adjust(rotationDelta = Float.NEGATIVE_INFINITY))
        assertEquals(state, state.adjust(zoom = Float.NaN))
        assertEquals(state, state.adjust(dx = 1f, zoom = 0f))
        assertEquals(Point2D(5f, 7f), state.adjust(5f, 7f).selected.translation)
        assertFailsWith<IllegalArgumentException> { ShiftTransform(scale = 0f) }
        assertFailsWith<IllegalArgumentException> { ShiftTransform(rotation = Float.NaN) }
    }
}
