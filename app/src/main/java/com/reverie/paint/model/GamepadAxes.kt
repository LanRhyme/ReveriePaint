/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** Mutable slots are owned by the UI thread. Readers receive detached copies. */
internal data class GamepadAxes(
    var seq: Long = 0,
    var timeMs: Long = 0,
    var deviceId: Int = -1,
    var leftX: Float = 0f,
    var leftY: Float = 0f,
    var rightX: Float = 0f,
    var rightY: Float = 0f,
    var leftTrigger: Float = 0f,
    var rightTrigger: Float = 0f,
) {
    val neutral: Boolean get() = leftX == 0f && leftY == 0f && rightX == 0f && rightY == 0f &&
        leftTrigger == 0f && rightTrigger == 0f
}

internal data class GamepadBatch(
    val events: List<GamepadAxes>,
    val current: GamepadAxes,
    val dropped: Boolean,
) {
    // Never advance past samples which were truncated by the caller's page size.
    val seq: Long get() = events.lastOrNull()?.seq ?: current.seq
}

/** A single stream, tagged by source. No allocations or calls to plugins on the input path. */
internal class GamepadHistory {
    private val slots = Array(128) { GamepadAxes() }
    private var seq = 0L
    private var count = 0
    private fun slot(n: Long) = slots[(n % slots.size).toInt()]
    private val current: GamepadAxes get() = slot(seq)
    val deviceId: Int get() = current.deviceId
    val neutral: Boolean get() = current.neutral

    private fun Float.axis(min: Float = -1f) = if (isFinite()) coerceIn(min, 1f) else 0f

    fun record(
        timeMs: Long,
        deviceId: Int,
        leftX: Float,
        leftY: Float,
        rightX: Float,
        rightY: Float,
        leftTrigger: Float,
        rightTrigger: Float,
    ): Boolean {
        val last = current
        val x = leftX.axis()
        val y = leftY.axis()
        val rx = rightX.axis()
        val ry = rightY.axis()
        val lt = leftTrigger.axis(0f)
        val rt = rightTrigger.axis(0f)
        if (last.deviceId == deviceId && last.leftX == x && last.leftY == y && last.rightX == rx &&
            last.rightY == ry && last.leftTrigger == lt && last.rightTrigger == rt
        ) return false
        seq++
        count = (count + 1).coerceAtMost(slots.size)
        current.apply {
            this.seq = this@GamepadHistory.seq
            this.timeMs = timeMs
            this.deviceId = deviceId
            this.leftX = x
            this.leftY = y
            this.rightX = rx
            this.rightY = ry
            this.leftTrigger = lt
            this.rightTrigger = rt
        }
        return true
    }

    fun snapshot() = current.copy()

    fun poll(since: Long, max: Int): GamepadBatch {
        val oldest = seq - count
        val cursor = if (since > seq) oldest else since.coerceAtLeast(oldest)
        val size = minOf(seq - cursor, max.coerceIn(1, slots.size).toLong()).toInt()
        return GamepadBatch(List(size) { slot(cursor + it + 1).copy() }, snapshot(), cursor != since)
    }

    /** Invalidate buffered deltas too. A reactivated plugin must not replay a pre-blur flick. */
    fun release(timeMs: Long): Boolean {
        if (deviceId < 0 && neutral) return false
        count = 0
        return record(timeMs, -1, 0f, 0f, 0f, 0f, 0f, 0f)
    }

    fun clear() {
        seq = 0L
        count = 0
        slots[0] = GamepadAxes()
    }
}
