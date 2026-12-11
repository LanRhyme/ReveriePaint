/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginStrokeEvents.kt - 笔画事件旁路环形缓冲 (零分配, 不进提交热路径)
 *
 * 笔画热路径每帧都会经过这里, 因此:
 * - 写入只碰预分配的基本类型数组, 不 new 对象/字符串 (AGENTS.md §4 热路径零分配)
 * - 事件只入缓冲, 脚本用 host.invoke("stroke.poll") 拉取; 不长驻 JS 线程, 不回调宿主
 * - 32ms 节流: 采样率再高也只保留约 31Hz 的轨迹点, 起笔/抬笔必发
 * - 容量固定 256, 溢出丢最旧 (与 PluginEvents 同策略)
 */
package com.reverie.paint.core.plugin

import org.json.JSONArray
import org.json.JSONObject

internal object PluginStrokeEvents {

    const val TYPE_START = 0
    const val TYPE_MOVE = 1
    const val TYPE_END = 2

    private const val CAP = 256
    private const val THROTTLE_MS = 32L

    private val xs = FloatArray(CAP)
    private val ys = FloatArray(CAP)
    private val ps = FloatArray(CAP)
    private val types = IntArray(CAP)
    private val seqs = LongArray(CAP)

    private val lock = Any()
    private var writeIdx = 0
    private var seq = 0L
    private var lastMoveMs = 0L

    // 抬笔时沿用最后一次位置, 调用方不必再传坐标
    private var lastX = 0f
    private var lastY = 0f
    private var lastP = 0f

    /** 笔画热路径: O(1), 无分配。move 事件自带 32ms 节流 */
    fun post(type: Int, x: Float, y: Float, pressure: Float) {
        if (type == TYPE_MOVE) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastMoveMs < THROTTLE_MS) return
            lastMoveMs = now
        }
        synchronized(lock) {
            seq++
            val i = writeIdx
            xs[i] = x
            ys[i] = y
            ps[i] = pressure
            types[i] = type
            seqs[i] = seq
            writeIdx = if (i + 1 == CAP) 0 else i + 1
            lastX = x
            lastY = y
            lastP = pressure
        }
    }

    fun postStart(x: Float, y: Float, pressure: Float) = post(TYPE_START, x, y, pressure)

    fun postEnd() = post(TYPE_END, lastX, lastY, lastP)

    fun latestSeq(): Long = synchronized(lock) { seq }

    /** 拉取 seq > since 的事件 (最多 max 条, 按序号升序); 在 JS 线程调用, 允许分配 */
    fun poll(sinceSeq: Long, max: Int): JSONArray {
        val out = JSONArray()
        val limit = max.coerceIn(1, CAP)
        val picked = ArrayList<Int>(limit)
        synchronized(lock) {
            for (i in 0 until CAP) {
                if (seqs[i] > sinceSeq) picked.add(i)
            }
        }
        picked.sortBy { seqs[it] }
        for (idx in picked.take(limit)) {
            out.put(
                JSONObject()
                    .put("seq", seqs[idx])
                    .put("type", typeName(types[idx]))
                    .put("x", xs[idx].toDouble())
                    .put("y", ys[idx].toDouble())
                    .put("pressure", ps[idx].toDouble()),
            )
        }
        return out
    }

    private fun typeName(t: Int): String = when (t) {
        TYPE_START -> "start"
        TYPE_END -> "end"
        else -> "move"
    }

    fun clear() {
        synchronized(lock) {
            seqs.fill(0L)
            writeIdx = 0
            seq = 0L
            lastMoveMs = 0L
        }
    }
}
