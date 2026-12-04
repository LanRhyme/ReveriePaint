/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginEvents.kt - 粗粒度插件事件总线 (≈Krita Notifier 的 pull 模型子集)
 *
 * 主线程钩子 post 事件入环形缓冲; 脚本经 host "events.poll" 拉取 (since 序号),
 * 不长驻 JS 线程、不挂笔画热路径; 缓冲 256 条, 溢出丢最旧
 */
package com.reverie.paint.core.plugin

object PluginEvents {

    data class Event(val seq: Long, val type: String, val detail: String)

    private const val CAP = 256
    private val lock = Any()
    private val buf = ArrayDeque<Event>()
    private var seq = 0L

    /** 仅主线程调用 (文档/图层/滤镜/选区钩子) */
    fun post(type: String, detail: String = "") {
        synchronized(lock) {
            seq++
            buf.addLast(Event(seq, type, detail))
            while (buf.size > CAP) buf.removeFirst()
        }
    }

    fun latestSeq(): Long = synchronized(lock) { seq }

    /** 拉取 seq > since 的事件 (最多 max 条); since<0 视为 0 */
    fun poll(since: Long, max: Int = 64): List<Event> = synchronized(lock) {
        buf.filter { it.seq > since }.take(max.coerceIn(1, CAP))
    }

    fun clear() {
        synchronized(lock) { buf.clear() }
    }
}