/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginEvents.kt - 粗粒度插件事件总线 (≈Krita Notifier 的 pull 模型 + 节流推送订阅)
 *
 * 主线程钩子 post 事件入环形缓冲; 脚本经 host "events.poll" 拉取 (since 序号),
 * WebView 面板与 manifest.listeners 也可通过内部观察者按节流规则订阅;
 * 缓冲 [CAP] 条, 溢出丢最旧
 */
package com.reverie.paint.core.plugin

import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArrayList

object PluginEvents {

    data class Event(val seq: Long, val type: String, val detail: String)

    internal const val CAP = 512
    private val lock = Any()
    private val buf = ArrayDeque<Event>()
    private var seq = 0L
    private val throttleTimestamps = HashMap<String, Long>()
    private val listeners = CopyOnWriteArrayList<(Event) -> Unit>()

    fun post(type: String, detail: String = "") {
        val posted: Event
        synchronized(lock) {
            seq++
            posted = Event(seq, type, detail)
            buf.addLast(posted)
            while (buf.size > CAP) buf.removeFirst()
        }
        for (listener in listeners) {
            runCatching { listener(posted) }
        }
    }

    /**
     * 高频事件节流写入 (如视图缩放/平移、滑杆调节笔刷大小): 同一 [type] 在 [minIntervalMs] 内合并。
     */
    fun postThrottled(type: String, detail: String = "", minIntervalMs: Long = 100L) {
        val now = SystemClock.uptimeMillis()
        val posted: Event
        synchronized(lock) {
            val prev = throttleTimestamps[type] ?: 0L
            if (now - prev < minIntervalMs) return
            throttleTimestamps[type] = now
            seq++
            posted = Event(seq, type, detail)
            buf.addLast(posted)
            while (buf.size > CAP) buf.removeFirst()
        }
        for (listener in listeners) {
            runCatching { listener(posted) }
        }
    }

    fun latestSeq(): Long = synchronized(lock) { seq }

    /** 拉取 seq > since 的事件 (最多 max 条); since<0 视为 0 */
    fun poll(since: Long, max: Int = 64): List<Event> = synchronized(lock) {
        buf.filter { it.seq > since }.take(max.coerceIn(1, CAP))
    }

    internal fun addListener(listener: (Event) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun clear() {
        synchronized(lock) {
            buf.clear()
            throttleTimestamps.clear()
        }
    }
}
