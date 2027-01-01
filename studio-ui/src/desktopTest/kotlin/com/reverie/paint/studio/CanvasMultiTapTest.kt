// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import com.reverie.paint.model.GestureTrigger
import kotlin.test.Test
import kotlin.test.assertEquals

class CanvasMultiTapTest {
    private data class Point(
        val id: Long,
        val x: Float,
        val y: Float = 0f,
        val pressed: Boolean = true,
        val type: PointerType = PointerType.Touch,
        val consumed: Boolean = false,
    ) {
        val up get() = copy(pressed = false)
        val position get() = Offset(x, y)
    }

    private val a = Point(1, 0f)
    private val b = Point(2, 40f)
    private val c = Point(3, 80f)
    private val d = Point(4, 120f)
    private val e = Point(5, 160f)

    private class Stream(first: Point, private val density: Float = 1f) {
        private val tap = CanvasMultiTap()
        val trigger get() = tap.releaseTrigger
        private var previous = mapOf(first.id to first)
        private var time = 0L

        fun frame(now: Long, vararg points: Point): Int {
            val changes = points.map { point ->
                val old = previous[point.id]
                PointerInputChange(
                    PointerId(point.id), now, point.position, point.pressed, 1f,
                    time, old?.position ?: point.position, old?.pressed == true, point.consumed, point.type,
                )
            }
            time = now
            previous = points.associateBy { it.id }
            return tap.update(PointerEvent(changes), density)
        }
    }

    @Test fun onlyTheFinalLiftReportsThePeakDespiteReorderedContactsAndExtraFingers() {
        val tap = Stream(a)
        assertEquals(0, tap.frame(10, a, b))
        assertEquals(0, tap.frame(20, c, b, a))
        assertEquals(0, tap.frame(30, a, b, c, d))
        assertEquals(0, tap.frame(40, e, a, b, c, d))
        assertEquals(0, tap.frame(50, e, a.up, b, c, d))
        assertEquals(0, tap.frame(60, c, d.up, e.up, b))
        assertEquals(0, tap.frame(70, c.up, b))
        assertEquals(4, tap.frame(80, b.up))
        assertEquals(0, tap.frame(90, a, b))
        assertEquals(0, tap.frame(100, a.up, b.up))
    }

    @Test fun secondFingerStartsThePairClockAndThirdFingerRestartsTheTripleClock() {
        fun two(duration: Long) = Stream(a).run {
            assertEquals(0, frame(500, a, b))
            frame(500 + duration, a.up, b.up)
        }
        fun three(duration: Long) = Stream(a).run {
            assertEquals(0, frame(500, a, b))
            assertEquals(0, frame(600, a, b, c))
            assertEquals(0, frame(700, a, b, c.up))
            frame(600 + duration, a.up, b.up)
        }
        assertEquals(2, two(359))
        assertEquals(0, two(360))
        assertEquals(3, three(420))
        assertEquals(0, three(421))
    }

    @Test fun fourFingerTimeAndFirstContactDistanceUseTheInitialPair() {
        fun four(duration: Long, spacing: Float, density: Float = 1f) = Stream(a, density).run {
            val second = b.copy(x = spacing)
            assertEquals(0, frame(10, a, second))
            assertEquals(0, frame(100, a, second, c, d))
            frame(10 + duration, d.up, a.up, c.up, second.up)
        }
        assertEquals(4, four(549, 71f))
        assertEquals(0, four(550, 71f))
        assertEquals(0, four(549, 72f))
        assertEquals(4, four(549, 72f, 2f))
    }

    @Test fun crossingPanOrSpreadToleranceCannotBeUndoneByReturningToOrigin() {
        fun pair(x1: Float, x2: Float) = Stream(a, density = 2f).run {
            assertEquals(0, frame(10, a, b))
            assertEquals(0, frame(20, a.copy(x = x1), b.copy(x = x2)))
            frame(30, a.up, b.up)
        }
        assertEquals(2, pair(12f, 52f))
        assertEquals(0, pair(12.1f, 52.1f))
        assertEquals(2, pair(-6f, 46f))
        assertEquals(0, pair(-6.1f, 46.1f))
    }

    @Test fun rotationUsesTheMinimumRadiusAndWrapsAcrossTheAngleSeam() {
        val tap = Stream(a)
        assertEquals(0, tap.frame(10, a, b))
        assertEquals(0, tap.frame(20, a.copy(y = -2f), b.copy(y = 2f)))
        assertEquals(0, tap.frame(30, a.up, b.up))
        val seam = Stream(b)
        assertEquals(0, seam.frame(10, b, a.copy(y = .25f)))
        assertEquals(2, seam.frame(20, b.up, a.up.copy(y = -.25f)))
    }

    @Test fun tripleChecksEachFingerThroughTheFinalLiftWithoutApplyingPairTolerances() {
        fun three(y: Float) = Stream(a, density = 2f).run {
            assertEquals(0, frame(10, a, b))
            assertEquals(0, frame(20, a, b, c))
            assertEquals(0, frame(30, c.up, b.up, a))
            frame(40, a.up.copy(y = y))
        }
        assertEquals(3, three(20f))
        assertEquals(0, three(20.1f))
    }

    @Test fun addingAFingerOrReturningAfterAJumpCannotRecoverAMovingGroup() {
        fun peak(vararg points: Point) = Stream(a).run {
            assertEquals(0, frame(10, *points))
            assertEquals(0, frame(20, *points.dropLast(1).toTypedArray(), points.last().copy(y = 50f)))
            assertEquals(0, frame(30, a, b, c, d))
            frame(40, a.up, b.up, c.up, d.up)
        }
        assertEquals(0, peak(a, b))
        assertEquals(0, peak(a, b, c))
        assertEquals(0, peak(a, b, c, d))
    }

    @Test fun pairRejectsTheRemainingFingersPanAndReplacementContacts() {
        fun tail(vararg points: Point) = Stream(a).run {
            assertEquals(0, frame(10, a, b))
            assertEquals(0, frame(20, a, b.up))
            frame(30, *points)
        }
        assertEquals(2, tail(a.up.copy(x = 2f)))
        assertEquals(2, tail(a.up.copy(x = 6f)))
        assertEquals(0, tail(a.up.copy(x = 6.1f)))
        val tap = Stream(a)
        assertEquals(0, tap.frame(10, a, b))
        assertEquals(0, tap.frame(20, a, b.up))
        assertEquals(0, tap.frame(30, a, c))
        assertEquals(0, tap.frame(40, a.up, c.up))
    }

    @Test fun quickPinchRequiresDistanceRatioSpeedAndFinalLiftWithinTheWindow() {
        fun pinch(duration: Long, initial: Float = 200f, final: Float = 40f, density: Float = 1f, tail: Float = 0f) =
            Stream(a, density).run {
                frame(100, a, b.copy(x = initial))
                frame(134, a, b.copy(x = final))
                frame(150, a, b.up.copy(x = final))
                assertEquals(null, trigger)
                assertEquals(0, frame(100 + duration, a.up.copy(x = tail)))
                trigger
            }
        assertEquals(GestureTrigger.QUICK_PINCH, pinch(60))
        assertEquals(GestureTrigger.QUICK_PINCH, pinch(250))
        assertEquals(null, pinch(59))
        assertEquals(null, pinch(251))
        assertEquals(null, pinch(100, initial = 130f))
        assertEquals(null, pinch(100, final = 90f))
        assertEquals(null, pinch(250, final = 50f))
        assertEquals(null, pinch(100, density = 2f))
        assertEquals(null, pinch(100, tail = 2.5f))
    }

    @Test fun swipeRequiresThreeStableIdsThroughRecognitionThenWaitsForLastLift() {
        fun swipe(y: Float, time: Long, lag: Float = y, replacement: Boolean = false) = Stream(a).run {
            frame(0, a, b)
            frame(10, a, b, c)
            frame(time, c.copy(y = y), a.copy(y = y), b.copy(y = lag))
            assertEquals(null, trigger)
            frame(time + 10, c.up.copy(y = y), b.copy(y = lag), a.copy(y = y))
            assertEquals(null, trigger)
            if (replacement) frame(time + 15, a, b, d)
            assertEquals(0, frame(time + 20, a.up, b.up))
            trigger
        }
        assertEquals(GestureTrigger.THREE_FINGER_SWIPE_DOWN, swipe(28f, 660))
        assertEquals(null, swipe(28f, 661))
        assertEquals(null, swipe(-30f, 60))
        assertEquals(null, swipe(55f, 60, lag = 9f))
        assertEquals(null, swipe(35f, 60, replacement = true))
    }

    @Test fun incompleteCanceledOrInvalidSequencesNeverFire() {
        fun invalid(vararg points: Point, now: Long = 20) = Stream(a).run {
            assertEquals(0, frame(10, a, b))
            assertEquals(0, frame(now, *points))
            assertEquals(0, frame(30, a.up, b.up))
        }
        invalid(a)
        invalid(a, c)
        invalid(a, a, b)
        invalid(a, b.copy(consumed = true))
        invalid(a, b.copy(type = PointerType.Stylus))
        invalid(a, b.copy(x = Float.NaN))
        invalid(a, b, now = 9)
    }
}
