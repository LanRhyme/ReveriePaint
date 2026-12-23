// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

/** Safe-area coordinates in dp, velocities in dp/s. Only the latest finger sample steers the button. */
internal class AprilChaseMotion(
    width: Float,
    height: Float,
    startX: Float,
    startY: Float,
    now: Long,
) {
    private var right = (width - EDGE).coerceAtLeast(EDGE)
    private var bottom = (height - BOTTOM_MARGIN).coerceAtLeast(EDGE)
    private val dockY = startY.coerceIn(EDGE, maxOf(height, EDGE))
    private var leavingDock = false
    var x = startX.coerceIn(EDGE, right)
        private set
    var y = startY.coerceIn(EDGE, bottom)
        private set
    var vx = 0f
        private set
    var vy = 0f
        private set

    private var tick = now
    private var sample = now
    private var touching = false
    private var fingerX = 0f
    private var fingerY = 0f
    private var fingerVx = 0f
    private var fingerVy = 0f
    private var trackedMs = 0L
    private var movedAt = now
    private var anchorX = 0f
    private var anchorY = 0f

    var tracking = false
        private set
    val fraction: Float get() = trackedMs.toFloat() / HOLD_MS
    val caught: Boolean get() = trackedMs >= HOLD_MS
    val moving: Boolean get() = !caught && (touching || vx != 0f || vy != 0f)

    /** Keep the same root-space contact when insets or density change, without sampling a fake swipe. */
    fun resize(width: Float, height: Float, scale: Float = 1f, dx: Float = 0f, dy: Float = 0f) {
        if (width <= 0f || height <= 0f || !width.isFinite() || !height.isFinite()) return
        right = (width - EDGE).coerceAtLeast(EDGE)
        bottom = (height - BOTTOM_MARGIN).coerceAtLeast(EDGE)
        x = (x * scale + dx).coerceIn(EDGE, right)
        val maxY = if (leavingDock) height.coerceAtLeast(EDGE) else bottom
        y = (y * scale + dy).coerceIn(EDGE, maxY)
        if (y <= bottom) leavingDock = false
        if (touching && !caught) {
            fingerX = fingerX * scale + dx
            fingerY = fingerY * scale + dy
            anchorX = anchorX * scale + dx
            anchorY = anchorY * scale + dy
            checkContact(0)
        }
    }

    /** Give the first tap momentum even if DOWN and UP arrive before the first frame. */
    fun launch(horizontalBias: Float) {
        y = dockY
        leavingDock = y > bottom
        vx = horizontalBias.coerceIn(-1f, 1f) * 520f
        vy = -590f
    }

    fun point(px: Float, py: Float, now: Long) {
        if (caught || !px.isFinite() || !py.isFinite()) return
        advance(now)
        if (caught) return
        if (!touching) {
            touching = true
            anchorX = px
            anchorY = py
            movedAt = now
            fingerVx = 0f
            fingerVy = 0f
            // A quick tap also causes a flinch. Don't add another impulse to a fast-moving target.
            if (hypot(x - px, y - py) < 72f && hypot(vx, vy) < 80f) {
                fingerX = px
                fingerY = py
                steer(0.045f)
            }
        } else if (now > sample) {
            val ms = (now - sample).toFloat()
            val blend = ms / (40f + ms)
            fingerVx += (((px - fingerX) * 1000f / ms).coerceIn(-1600f, 1600f) - fingerVx) * blend
            fingerVy += (((py - fingerY) * 1000f / ms).coerceIn(-1600f, 1600f) - fingerVy) * blend
        }
        fingerX = px
        fingerY = py
        sample = now
        if (hypot(px - anchorX, py - anchorY) >= 5f) {
            anchorX = px
            anchorY = py
            movedAt = now
        }
        checkContact(0)
    }

    fun lift() {
        touching = false
        tracking = false
        if (!caught) trackedMs = 0
    }

    fun advance(now: Long) {
        if (caught || now <= tick) return
        // Don't award time while the activity was suspended, or integrate a giant step after a stall.
        if (now - tick > 120) {
            trackedMs = 0
            tracking = false
        }
        tick = maxOf(tick, now - 64)
        while (tick < now && !caught) {
            val ms = minOf(8L, now - tick)
            tick += ms
            val dt = ms / 1000f
            steer(dt)
            if (leavingDock) vy = minOf(vy, -480f)
            x += vx * dt
            y += vy * dt
            if (y <= bottom) leavingDock = false
            if (x < EDGE || x > right) {
                x = x.coerceIn(EDGE, right)
                vx *= -0.65f
            }
            if (!leavingDock && (y < EDGE || y > bottom)) {
                y = y.coerceIn(EDGE, bottom)
                vy *= -0.65f
            }
            if (touching) checkContact(ms)
        }
    }

    private fun checkContact(ms: Long) {
        val distance = hypot(x - fingerX, y - fingerY)
        val near = distance <= if (tracking) 32f else 28f
        if (leavingDock || !near || tick - movedAt > 240L) {
            tracking = false
            trackedMs = 0
            return
        }
        if (tracking) trackedMs = (trackedMs + ms).coerceAtMost(HOLD_MS)
        tracking = true
    }

    private fun steer(dt: Float) {
        val dx = x - fingerX
        val dy = y - fingerY
        val distance = hypot(dx, dy)
        if (!touching || distance >= 156f) {
            val drag = (1f - 4.8f * dt).coerceAtLeast(0f)
            vx *= drag
            vy *= drag
            if (hypot(vx, vy) < 2f) {
                vx = 0f
                vy = 0f
            }
            return
        }

        // Preserve momentum on an exact hit. A fast crossing swipe steers the button sideways.
        val speed = hypot(vx, vy)
        var nx = when {
            distance > 3f -> dx / distance
            speed > 5f -> vx / speed
            else -> if (x > (right + EDGE) / 2f) -1f else 1f
        }
        var ny = when {
            distance > 3f -> dy / distance
            speed > 5f -> vy / speed
            else -> if (y > (bottom + EDGE) / 2f) -1f else 1f
        }
        val freshness = (1f - (tick - sample) / 100f).coerceIn(0f, 1f)
        val cross = ((fingerVx * ny - fingerVy * nx) / 660f).coerceIn(-0.85f, 0.85f) * freshness
        val closing = (fingerVx * nx + fingerVy * ny).coerceIn(0f, 900f) * freshness
        val tangentX = -ny * cross
        ny += nx * cross
        nx += tangentX

        // Turn along walls before hitting them. A corner must not pin the target under a resting finger.
        val wallX = edgePressure(x, right)
        val wallY = edgePressure(y, bottom)
        if (wallX * nx < 0f) {
            nx += wallX * 1.9f
            ny += abs(wallX) * side(ny, vy, y, bottom)
        }
        if (wallY * ny < 0f) {
            ny += wallY * 1.9f
            nx += abs(wallY) * side(nx, vx, x, right)
        }
        val urgency = ((156f - distance) / 120f).coerceIn(0f, 1f)
        val target = (270f + 0.11f * closing) * urgency / hypot(nx, ny).coerceAtLeast(0.1f)
        val response = (8f * dt).coerceAtMost(1f)
        vx += (nx * target - vx) * response
        vy += (ny * target - vy) * response
    }

    private fun edgePressure(position: Float, end: Float): Float =
        (1f - (position - EDGE) / 54f).coerceAtLeast(0f) - (1f - (end - position) / 54f).coerceAtLeast(0f)

    private fun side(direction: Float, velocity: Float, position: Float, end: Float): Float = when {
        abs(direction) > 0.3f -> sign(direction)
        abs(velocity) > 50f -> sign(velocity)
        position < (EDGE + end) / 2f -> 1f
        else -> -1f
    }

    private companion object {
        const val EDGE = 42f
        const val BOTTOM_MARGIN = 110f
        const val HOLD_MS = 1200L
    }
}
