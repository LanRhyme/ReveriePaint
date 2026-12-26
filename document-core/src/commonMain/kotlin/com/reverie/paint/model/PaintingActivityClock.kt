// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Per-document active painting time. Hosts supply millisecond ticks and own the saved total. */
class PaintingActivityClock {
    private var lastActivity = 0L
    private var lastTick = 0L
    private var fraction = 0L

    fun activity(now: Long) {
        if (lastActivity == 0L || now - lastActivity > IDLE_MS) lastTick = now
        lastActivity = now
    }

    /** Skip long scheduler pauses (including sleep), retaining fractional seconds across ordinary ticks. */
    fun tick(now: Long): Long {
        val delta = now - lastTick
        val active = lastActivity > 0L && now - lastActivity <= IDLE_MS && lastTick > 0L
        lastTick = now
        if (!active || delta !in 1L..2000L) return 0L
        fraction += delta
        val seconds = fraction / 1000L
        fraction %= 1000L
        return seconds
    }

    fun reset() {
        lastActivity = 0L
        lastTick = 0L
        fraction = 0L
    }

    private companion object {
        const val IDLE_MS = 60_000L
    }
}
