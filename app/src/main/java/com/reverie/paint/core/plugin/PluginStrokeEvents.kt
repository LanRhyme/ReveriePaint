/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginStrokeEvents.kt - 笔画事件旁路环形缓冲 (零分配, 不进提交热路径)
 *
 * 笔画热路径每帧都会经过这里, 因此:
 * - 写入只碰预分配的基本类型数组, 不 new 对象/字符串 (AGENTS.md §4 热路径零分配)
 * - 事件只入缓冲, 脚本用 host.invoke("stroke.poll") 拉取; 不长驻 JS 线程, 不回调宿主
 * - 32ms 节流: 采样率再高也只保留约 31Hz 的轨迹点, 起笔/抬笔必发
 * - 容量固定 256, 溢出丢最旧 (与 PluginEvents 同策略)
 *
 * 线程约定:
 * - 写入方 (postStart / post / postEnd) 必须在**同一个线程**上按笔画顺序调用 —— 宿主侧统一放进
 *   runCore{} (渲染线程), 否则 start/move/end 的入队顺序会被打乱 (快速点按时 end 先于 start)。
 * - 读取方 (poll / latestSeq) 可在任意线程; 锁内只做基本类型拷贝, 锁外才组装 JSON。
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

    // 上一条 move 的时间戳: 读写都在锁内 (armeabi-v7a 上 long 非原子, 锁外读写会拿到撕裂值)
    private var lastMoveMs = 0L

    // 抬笔时沿用最后一次位置, 调用方不必再传坐标; 读取同样在锁内 (锁外读会拿到别的笔画的坐标)
    private var lastX = 0f
    private var lastY = 0f
    private var lastP = 0f

    /** 笔画热路径: O(1), 无分配。move 事件自带 32ms 节流 */
    fun post(type: Int, x: Float, y: Float, pressure: Float) {
        synchronized(lock) {
            if (type == TYPE_MOVE) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastMoveMs < THROTTLE_MS) return
                lastMoveMs = now
            }
            writeLocked(type, x, y, pressure)
        }
    }

    /** 起笔: 顺带重置 move 节流窗口, 否则新一笔头 32ms 的轨迹会被上一笔的窗口吞掉 */
    fun postStart(x: Float, y: Float, pressure: Float) {
        synchronized(lock) {
            lastMoveMs = 0L
            writeLocked(TYPE_START, x, y, pressure)
        }
    }

    /** 抬笔: 在锁内取最后一次位置写入, 与 start/move 同一把锁同一口径 */
    fun postEnd() {
        synchronized(lock) {
            val x = lastX
            val y = lastY
            val p = lastP
            writeLocked(TYPE_END, x, y, p)
        }
    }

    /** 调用方必须已持锁: 写一个槽位并推进游标 (纯基本类型, 零分配) */
    private fun writeLocked(type: Int, x: Float, y: Float, pressure: Float) {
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

    fun latestSeq(): Long = synchronized(lock) { seq }

    /**
     * 拉取 seq > sinceSeq 的事件 (最多 max 条, 按序号升序); 在 JS 线程调用, 允许分配。
     *
     * 选中槽位的 seq/类型/坐标**在锁内整体拷出**, 锁外才组装 JSON —— 否则扫描之后渲染线程
     * 可能已经覆盖该槽, 出现 seq 与坐标对不上的撕裂事件。
     */
    fun poll(sinceSeq: Long, max: Int): JSONArray {
        val limit = max.coerceIn(1, CAP)
        // 空槽的 seq 是 0, 负数 since 会把空槽当事件吐出去 —— 这里兜底夹到 0
        val since = sinceSeq.coerceAtLeast(0L)
        val pickedSeq = LongArray(limit)
        val pickedType = IntArray(limit)
        val pickedX = FloatArray(limit)
        val pickedY = FloatArray(limit)
        val pickedP = FloatArray(limit)
        var n = 0
        synchronized(lock) {
            // 从 writeIdx (最旧槽) 起绕一圈天然就是序号升序, 不需要排序
            var i = writeIdx
            var scanned = 0
            while (scanned < CAP && n < limit) {
                val s = seqs[i]
                if (s > since) {
                    pickedSeq[n] = s
                    pickedType[n] = types[i]
                    pickedX[n] = xs[i]
                    pickedY[n] = ys[i]
                    pickedP[n] = ps[i]
                    n++
                }
                i = if (i + 1 == CAP) 0 else i + 1
                scanned++
            }
        }
        val out = JSONArray()
        for (k in 0 until n) {
            out.put(
                JSONObject()
                    .put("seq", pickedSeq[k])
                    .put("type", typeName(pickedType[k]))
                    .put("x", pickedX[k].toDouble())
                    .put("y", pickedY[k].toDouble())
                    .put("pressure", pickedP[k].toDouble()),
            )
        }
        return out
    }

    private fun typeName(t: Int): String = when (t) {
        TYPE_START -> "start"
        TYPE_END -> "end"
        else -> "move"
    }

    /** 清空缓冲 (换文档/重置插件运行时); seq 归零, 客户端遇到 latest 变小应视为缓冲已重置 */
    fun clear() {
        synchronized(lock) {
            seqs.fill(0L)
            writeIdx = 0
            seq = 0L
            lastMoveMs = 0L
            lastX = 0f
            lastY = 0f
            lastP = 0f
        }
    }
}
