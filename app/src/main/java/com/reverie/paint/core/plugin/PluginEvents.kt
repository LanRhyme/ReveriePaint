/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginEvents.kt - 粗粒度插件事件总线 (≈Krita Notifier 的 pull 模型子集)
 *
 * 主线程钩子 post 事件入环形缓冲; 脚本经 host "events.poll" 拉取 (since 序号),
 * 不长驻 JS 线程、不挂笔画热路径; 缓冲 [CAP] 条, 溢出丢最旧
 */
package com.reverie.paint.core.plugin

object PluginEvents {

    data class Event(val seq: Long, val type: String, val detail: String)

    /**
     * 环形缓冲容量。
     *
     * 容量规划: 单条 net 流上限 32MiB, 每个 chunk 事件对应一批分片, 一条流满载最多发 64 条
     * net.chunk + 1 条 net.done; 4 条并发满载流即 4 × 65 ≈ 260 条 —— 旧的 256 会刚好在第 4 条流
     * 收尾时把最早的 chunk 挤掉 (脚本侧看到"chunk 序号不连续")。取 512 覆盖 4 条满载并发流 + 常规
     * 文档/图层/选区事件, 且仍是 O(1) 内存 (每条仅 type/detail 两个短字符串)。
     * [poll] 的单次拉取上限随之放宽到 [CAP] (调用方仍可传更小的 max)。
     */
    internal const val CAP = 512
    private val lock = Any()
    private val buf = ArrayDeque<Event>()
    private var seq = 0L

    /**
     * 入队一条事件。
     *
     * **不限于主线程**: 文档/图层/滤镜/选区钩子在主线程 post, 但 `net.chunk` / `net.done` /
     * `jobs.fired` 由网络与定时任务的后台线程 post —— 内部靠 [lock] 保证线程安全。
     *
     * 调用方约束: 后台线程 post 之前必须自行确认目标会话仍然有效, **不得往已清空/已切换的新会话里
     * 注入旧事件** ([clear] 换文档时清空缓冲, 迟到的后台 post 会让新文档里的插件读到上一个文档的事件)。
     */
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
