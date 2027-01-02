// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

/**
 * UI 写入，渲染线程顺序消费。一笔用一个批缓冲和投递任务，直到上一笔的 END 执行完才复用。
 * 若下一笔抢先落下，仅该次连笔需要额外缓冲。时间基准和终点标记不会跨笔共享。
 */
internal class StrokeSampleBatch(
    private val capacity: Int,
    private val consume: (StrokeSampleBatch) -> Unit,
) : Runnable {
    private val coords = FloatArray(capacity * STRIDE)
    private val times = LongArray(capacity)
    private var baseMs = 0L
    private var firstQueued = 0L
    private var terminal = false
    private var released = true

    @Volatile
    var queued = false
        private set
    @Volatile
    var count = 0
        private set

    // 和输出数组一样，由渲染线程独占，直到下次 take。
    var takenEndsStroke = false
        private set
    var takenQueuedMs = 0L
        private set

    @Synchronized
    fun begin(startMs: Long): StrokeSampleBatch {
        if (!released || queued || count != 0) return StrokeSampleBatch(capacity, consume).begin(startMs)
        released = false
        baseMs = startMs
        return this
    }

    @Synchronized
    fun release() {
        released = true
    }

    @Synchronized
    fun clear() {
        count = 0
        terminal = false
    }

    @Synchronized
    fun markQueued(): Boolean {
        if (queued || count == 0) return false
        queued = true
        return true
    }

    override fun run() {
        queued = false
        consume(this)
    }

    /** 队列满时替换末点，保留真实终点。返回是否完整保留了此前的点。 */
    @Synchronized
    fun push(
        x: Float, y: Float, p: Float, tiltX: Float, tiltY: Float, rotation: Float,
        inputMs: Long, queuedMs: Long, end: Boolean,
    ): Boolean {
        if (terminal) return false
        if (count == 0) firstQueued = queuedMs
        val room = count < capacity
        val index = if (room) count else count - 1
        val o = index * STRIDE
        coords[o] = x
        coords[o + 1] = y
        coords[o + 2] = p
        coords[o + 3] = tiltX
        coords[o + 4] = tiltY
        coords[o + 5] = rotation
        times[index] = inputMs
        terminal = end
        if (room) count++
        return room
    }

    @Synchronized
    fun take(limit: Int, out: FloatArray, timestamps: LongArray, onlyWhole: Boolean = false): Int {
        takenEndsStroke = false
        takenQueuedMs = firstQueued
        if (count == 0 || limit <= 0 || (onlyWhole && count > limit)) return 0
        val n = minOf(count, limit)
        coords.copyInto(out, endIndex = n * STRIDE)
        times.copyInto(timestamps, endIndex = n)
        if (baseMs <= 0L && times[0] > 0L) baseMs = times[0]
        for (i in 0 until n) {
            val ms = times[i]
            out[capacity * STRIDE + i] = if (baseMs > 0L && ms >= baseMs) (ms - baseMs) / 1000f else -1f
        }
        val remaining = count - n
        if (remaining > 0) {
            coords.copyInto(coords, startIndex = n * STRIDE, endIndex = count * STRIDE)
            times.copyInto(times, startIndex = n, endIndex = count)
        } else {
            takenEndsStroke = terminal
            terminal = false
        }
        count = remaining
        return n
    }

    private companion object {
        const val STRIDE = PaintViewModel.STROKE_SAMPLE_STRIDE
    }
}
