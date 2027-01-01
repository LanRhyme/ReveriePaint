// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import com.reverie.paint.model.GestureTrigger
import com.reverie.paint.model.SwipeDirection
import com.reverie.paint.model.ThreeFingerSwipe
import com.reverie.paint.model.TwoFingerGesturePolicy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** One contact group, starting with the second finger. Observe before the canvas consumes the event. */
internal class CanvasMultiTap(private val slide: CanvasBrushSlide? = null) {
    private class Finger(val id: PointerId, val start: Offset) {
        var current = start
        var down = true
        var seen = true
    }

    // Keep lifted contacts at their last position. A smaller surviving group cannot become another tap.
    private val fingers = ArrayList<Finger>(4)
    private var startedAt = 0L
    private var lastTime = 0L
    private var centroid = Offset.Zero
    private var spacing = 0f
    private var angle = 0.0
    private var three: ThreeFingerSwipe? = null
    private var releasing = false
    private var ended = false
    private var moved = false
    private var lastSpacing = 0f
    val holdingCount get() = if (ended || releasing || moved) 0 else fingers.size
    val awaitingPairMotion get() = !ended && fingers.size == 2 && !moved
    var anchor = Offset.Zero
        private set
    var releaseTrigger: GestureTrigger? = null
        private set

    fun cancel() {
        ended = true
        slide?.finish()
    }

    private fun tripleCenter() = (fingers[0].current + fingers[1].current + fingers[2].current) / 3f

    fun update(event: PointerEvent, density: Float): Int {
        if (ended) return 0
        val changes = event.changes
        if (changes.isEmpty() || event.type == PointerEventType.Exit || event.type == PointerEventType.Scroll ||
            !density.isFinite() || density <= 0f
        ) return reject()
        val previousCount = fingers.size
        for (i in fingers.indices) fingers[i].seen = false
        var now = 0L
        var pressed = 0
        for (i in changes.indices) {
            val change = changes[i]
            val point = change.position
            if (change.isConsumed || change.type != PointerType.Touch || !point.isFinite || change.uptimeMillis < 0L) {
                return reject()
            }
            now = maxOf(now, change.uptimeMillis)
            if (change.pressed) pressed++
            var index = 0
            while (index < fingers.size && fingers[index].id != change.id) index++
            if (index == fingers.size) {
                if (releasing || !change.pressed || previousCount != 0 && change.previousPressed) return reject()
                fingers.add(Finger(change.id, point))
            } else {
                val finger = fingers[index]
                if (!finger.down || finger.seen || !change.previousPressed) return reject()
                if (releasing && previousCount == 2) {
                    // Once pinching, a separate pan must still cancel the quick-pinch action.
                    if (moved && (point - finger.current).getDistance() > 2f) return reject()
                    if (!moved && !TwoFingerGesturePolicy.deferViewport(
                            previousCount, false, false, density, (point - finger.start).getDistance(),
                        )
                    ) moved = true
                }
                finger.current = point
                finger.down = change.pressed
                finger.seen = true
            }
        }
        if (now < lastTime || fingers.size < 2) return reject()
        lastTime = now
        for (i in 0 until previousCount) if (fingers[i].down && !fingers[i].seen) return reject()
        val wasReleasing = releasing
        if (pressed < fingers.size) {
            if (fingers.size != previousCount) return reject()
            releasing = true
        }

        if (previousCount == 0) {
            startedAt = now
            val vector = fingers[1].start - fingers[0].start
            centroid = (fingers[0].start + fingers[1].start) * .5f
            spacing = vector.getDistance().coerceAtLeast(1f)
            if (!spacing.isFinite() || !centroid.isFinite) return reject()
            angle = atan2(vector.y.toDouble(), vector.x.toDouble())
            lastSpacing = spacing
            anchor = centroid
        } else if (previousCount == 2) {
            if (!wasReleasing) {
                lastSpacing = (fingers[1].current - fingers[0].current).getDistance()
                if (!lastSpacing.isFinite()) return reject()
                if (pairMoved(density)) moved = true
            }
            if (moved && fingers.size > 2) return reject()
        }
        if (previousCount < 3 && fingers.size == 3) {
            anchor = tripleCenter()
            slide?.begin(anchor)
            three = ThreeFingerSwipe().apply {
                begin(now, density)
                for (i in 0..2) {
                    val point = fingers[i].current
                    setStart(i, point.x, point.y)
                }
            }
        } else if (previousCount == 3) {
            val tracker = checkNotNull(three)
            for (i in 0..2) {
                val point = fingers[i].current
                tracker.update(i, point.x, point.y)
            }
            if (tracker.moved) moved = true
            if (fingers.size > 3) {
                slide?.finish()
                if (moved) return reject()
            } else if (!wasReleasing) {
                if (!releasing && slide?.move(tripleCenter(), density) == true) {
                    tracker.reject()
                    moved = true
                } else {
                    tracker.evaluate(now)
                }
                if (releasing) slide?.finish()
            }
        }
        if (fingers.size >= 4) {
            for (i in fingers.indices) {
                val finger = fingers[i]
                if ((finger.current - finger.start).getDistance() >= 36f * density) return reject()
            }
        }
        if (pressed != 0) return 0
        ended = true
        val duration = now - startedAt
        // Freeze the last pair distance at the first lift, but time the gesture to the final lift.
        releaseTrigger = when {
            fingers.size == 2 && duration in 60L..250L && spacing > 130f * density &&
                lastSpacing < spacing * .45f && (spacing - lastSpacing) / duration > .60f * density ->
                GestureTrigger.QUICK_PINCH
            fingers.size == 3 && three?.swipeDirection == SwipeDirection.DOWN ->
                GestureTrigger.THREE_FINGER_SWIPE_DOWN
            else -> null
        }
        if (moved || releaseTrigger != null) return 0
        return when (fingers.size) {
            2 -> if (duration < 360L) 2 else 0
            3 -> if (three?.isTap(now) == true) 3 else 0
            else -> {
                val distance = (fingers[0].current - centroid).getDistance()
                if (now - startedAt < 550L && distance < 36f * density) 4 else 0
            }
        }
    }

    private fun pairMoved(density: Float): Boolean {
        val a = fingers[0].current
        val b = fingers[1].current
        val vector = b - a
        val distance = vector.getDistance().coerceAtLeast(1f)
        val turn = abs(atan2(vector.y.toDouble(), vector.x.toDouble()) - angle)
        val degrees = (minOf(turn, 2.0 * PI - turn) * (180.0 / PI)).toFloat()
        val radius = TwoFingerGesturePolicy.rotationRadiusPx(spacing, density)
        return TwoFingerGesturePolicy.isMotion(
            centroidMovedPx = ((a + b) * .5f - centroid).getDistance(),
            spreadMovedPx = abs(distance - spacing) * .5f,
            rotationArcPx = TwoFingerGesturePolicy.rotationArcPx(degrees, radius),
            moveTolerancePx = TwoFingerGesturePolicy.PAN_TOLERANCE_DP * density,
            spreadTolerancePx = 3f * density,
            arcTolerancePx = 3f * density,
        )
    }

    private fun reject(): Int {
        cancel()
        return 0
    }
}
