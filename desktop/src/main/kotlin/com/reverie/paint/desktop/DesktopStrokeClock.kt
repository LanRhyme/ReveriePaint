// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

/** One clock per preset stroke. Pointer time drives motion. Only stationary dabs use the monotonic clock. */
internal class DesktopStrokeClock(
    private val startMs: Long,
    val intervalMs: Int,
    x: Float,
    y: Float,
    pressure: Float,
    now: Long = System.nanoTime(),
) {
    private var lastTime = now
    private var nextTick = now + intervalMs * NANOS_PER_MS
    var x = x
        private set
    var y = y
        private set
    var pressure = pressure
        private set
    var elapsedMs = 0
        private set

    fun sample(x: Float, y: Float, pressure: Float, time: Long, now: Long = System.nanoTime()): Int {
        this.x = x
        this.y = y
        this.pressure = pressure
        elapsedMs = (time - startMs).coerceIn(elapsedMs.toLong(), Int.MAX_VALUE.toLong()).toInt()
        lastTime = now
        nextTick = now + intervalMs * NANOS_PER_MS
        return elapsedMs
    }

    fun tick(now: Long = System.nanoTime()): Boolean {
        if (intervalMs <= 0 || now < nextTick) return false
        // Carry the remainder across the 8 ms render timer. Avoid bursts after a blocked engine queue.
        val elapsed = (now - lastTime) / NANOS_PER_MS
        elapsedMs = (elapsedMs + elapsed.coerceAtMost(100)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        lastTime += elapsed * NANOS_PER_MS
        val period = intervalMs * NANOS_PER_MS
        nextTick += (1 + (now - nextTick) / period) * period
        return true
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
    }
}
