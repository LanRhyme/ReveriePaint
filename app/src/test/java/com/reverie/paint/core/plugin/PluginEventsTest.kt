/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginEventsTest.kt - 插件事件总线环形缓冲单元测试 (溢出丢弃/拉取窗口/序号单调)
 */
package com.reverie.paint.core.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PluginEventsTest {

    /** 直接用实现常量, 避免容量调整时测试镜像值漂移 */
    private val cap = PluginEvents.CAP

    @Before
    fun reset() {
        PluginEvents.clear()
    }

    @Test
    fun `ring buffer overflow drops the oldest events`() {
        val base = PluginEvents.latestSeq()
        repeat(cap + 10) { PluginEvents.post("e$it") }
        val all = PluginEvents.poll(base, cap)
        assertEquals(cap, all.size)
        // 最旧的 10 条 (e0..e9) 已被丢弃
        assertEquals("e10", all.first().type)
        assertEquals("e${cap + 9}", all.last().type)
        assertEquals(base + 11, all.first().seq)
        assertEquals(base + cap + 10, all.last().seq)
        // 缓冲内序号连续无缺口
        assertEquals((base + 11..base + cap + 10).toList(), all.map { it.seq })
    }

    @Test
    fun `poll returns only events after since`() {
        val base = PluginEvents.latestSeq()
        PluginEvents.post("a")
        PluginEvents.post("b")
        PluginEvents.post("c")
        val tail = PluginEvents.poll(base + 1)
        assertEquals(listOf("b", "c"), tail.map { it.type })
        assertEquals(listOf(base + 2, base + 3), tail.map { it.seq })
        // since 已追上最新序号 → 空
        assertTrue(PluginEvents.poll(base + 3).isEmpty())
        assertTrue(PluginEvents.poll(base + 99).isEmpty())
        // since 为负时按 seq > since 过滤 → 等价于取回缓冲内全部
        assertEquals(3, PluginEvents.poll(-1).size)
    }

    @Test
    fun `poll max is coerced into 1 until cap`() {
        val base = PluginEvents.latestSeq()
        repeat(5) { PluginEvents.post("e$it") }
        // 0 与负数被夹到 1
        assertEquals(1, PluginEvents.poll(base, 0).size)
        assertEquals(1, PluginEvents.poll(base, -7).size)
        // 正常 max 截断
        assertEquals(3, PluginEvents.poll(base, 3).size)
        PluginEvents.clear()
        val base2 = PluginEvents.latestSeq()
        repeat(cap + 44) { PluginEvents.post("f$it") }
        // 超大 max 被夹到 cap
        assertEquals(cap, PluginEvents.poll(base2, Int.MAX_VALUE).size)
        assertEquals(cap, PluginEvents.poll(base2, cap + 1).size)
    }

    @Test
    fun `latest seq is monotonic across posts`() {
        val start = PluginEvents.latestSeq()
        var prev = start
        repeat(4) {
            PluginEvents.post("m$it")
            val now = PluginEvents.latestSeq()
            assertTrue(now > prev)
            assertEquals(prev + 1, now)
            prev = now
        }
        assertEquals(start + 4, PluginEvents.latestSeq())
        // 事件自身的 seq 与 latestSeq 对齐
        assertEquals(start + 4, PluginEvents.poll(start + 3).single().seq)
    }

    @Test
    fun `clear empties buffer but keeps seq monotonic`() {
        val base = PluginEvents.latestSeq()
        repeat(10) { PluginEvents.post("e$it") }
        assertEquals(10, PluginEvents.poll(base).size)
        PluginEvents.clear()
        assertTrue(PluginEvents.poll(base).isEmpty())
        // 序号不回落
        assertEquals(base + 10, PluginEvents.latestSeq())
        PluginEvents.post("after")
        val ev = PluginEvents.poll(base + 10).single()
        assertEquals("after", ev.type)
        assertEquals(base + 11, ev.seq)
        assertEquals(base + 11, PluginEvents.latestSeq())
    }

    @Test
    fun `post defaults detail to empty string`() {
        val base = PluginEvents.latestSeq()
        PluginEvents.post("plain")
        PluginEvents.post("rich", "layer=3")
        val all = PluginEvents.poll(base)
        assertEquals(2, all.size)
        assertEquals("plain", all[0].type)
        assertEquals("", all[0].detail)
        assertEquals("rich", all[1].type)
        assertEquals("layer=3", all[1].detail)
    }
}
