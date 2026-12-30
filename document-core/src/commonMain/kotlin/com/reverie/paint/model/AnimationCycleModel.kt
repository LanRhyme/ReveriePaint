/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 曝光循环段 (TVPaint / Harmony 的 cycle 语义): 闭区间 [startFrame, endFrame]
 * 的画面在播放与导出时重复 [plays] 次 (含首次)。与播放模式 (循环/往返/单次) 正交:
 * 播放模式控制整段序列的首尾行为, cycle 控制序列内部某段的重复曝光。
 */
data class AnimationCycle(
    val startFrame: Int,
    val endFrame: Int,
    val plays: Int,
)

/** 纯 Kotlin 曝光循环段编解码 / 规整 / 序列展开 (无 Android 依赖, 可单测) */
object AnimationCycleModel {
    /** REVP 文档资源名 (与前景/背景标记同命名空间) */
    const val ASSET_NAME = "reverie.anim.cycles"

    const val MAX_CYCLES = 64
    const val MAX_PLAYS = 99

    /** Desktop REVP bounds. Legacy Android playback can keep using expand() independently. */
    const val MAX_TIME = 1_000_000
    const val MAX_EXPOSURES = 10_000

    /** 紧凑文本编码: `start,end,plays;...` (空列表 → 空串) */
    fun encode(cycles: List<AnimationCycle>): String =
        cycles.joinToString(";") { "${it.startFrame},${it.endFrame},${it.plays}" }

    /** 解码并规整; 损坏字段跳过, 不抛异常 */
    fun decode(text: String?): List<AnimationCycle> {
        if (text.isNullOrBlank()) return emptyList()
        val out = ArrayList<AnimationCycle>()
        for (part in text.split(';')) {
            val f = part.split(',')
            if (f.size != 3) continue
            val s = f[0].trim().toIntOrNull() ?: continue
            val e = f[1].trim().toIntOrNull() ?: continue
            val p = f[2].trim().toIntOrNull() ?: continue
            if (s < 0 || e < s || p < 2) continue
            out += AnimationCycle(s, e, p.coerceAtMost(MAX_PLAYS))
            if (out.size >= MAX_CYCLES) break
        }
        return normalize(out)
    }

    /**
     * 规整: 按起点排序, 夹到 [0, length), 重叠段保留先出现者 (后段起点被推到前段终点之后,
     * 推不出空间则丢弃)。plays 夹到 [2, MAX_PLAYS]。
     */
    fun normalize(cycles: List<AnimationCycle>, length: Int = Int.MAX_VALUE): List<AnimationCycle> {
        if (cycles.isEmpty() || length <= 0) return emptyList()
        val out = ArrayList<AnimationCycle>()
        var cursor = 0
        for (c in cycles.sortedBy { it.startFrame }) {
            val s = c.startFrame.coerceAtLeast(cursor)
            val e = c.endFrame.coerceAtMost(length - 1)
            if (e < s || c.plays < 2) continue
            out += AnimationCycle(s, e, c.plays.coerceAtMost(MAX_PLAYS))
            cursor = e + 1
            if (out.size >= MAX_CYCLES) break
        }
        return out
    }

    /** Count a normalized sequence without allocating frames. Saturate on malformed, overlapping input. */
    fun expandedLength(start: Int, end: Int, cycles: List<AnimationCycle>): Long {
        if (end < start) return 0L
        var length = end.toLong() - start + 1
        for (i in cycles.indices) {
            val cycle = cycles[i]
            if (cycle.plays < 2) continue
            val left = maxOf(start, cycle.startFrame)
            val right = minOf(end, cycle.endFrame)
            if (right < left) continue
            // Even the entire Int domain times Int.MAX_VALUE - 1 fits in a Long.
            val extra = (right.toLong() - left + 1) * (cycle.plays - 1)
            if (extra > Long.MAX_VALUE - length) return Long.MAX_VALUE
            length += extra
        }
        return length
    }

    /**
     * 把基础帧区间 [start, end] 按循环段展开成实际播放/导出序列。
     * 无循环段时等价于 start..end 的逐帧数组。循环段与区间求交后展开,
     * 段外帧原样保留。
     */
    fun expand(start: Int, end: Int, cycles: List<AnimationCycle>): IntArray {
        if (end < start) return IntArray(0)
        val active = cycles
            .filter { it.plays >= 2 && it.startFrame <= end && it.endFrame >= start }
            .sortedBy { it.startFrame }
        val length = expandedLength(start, end, active)
        require(length <= Int.MAX_VALUE)
        val size = length.toInt()
        val out = IntArray(size)
        var i = 0
        var f = start
        var ci = 0
        while (f <= end) {
            val c = active.getOrNull(ci)
            val cs = c?.startFrame?.coerceAtLeast(start) ?: Int.MAX_VALUE
            if (c != null && f == cs) {
                val e = c.endFrame.coerceAtMost(end)
                repeat(c.plays) {
                    for (k in cs..e) out[i++] = k
                }
                if (e == end) break
                f = e + 1
                ci++
            } else {
                out[i++] = f
                if (f == end) break
                f++
                while (ci < active.size && active[ci].endFrame < f) ci++
            }
        }
        return if (i == size) out else out.copyOf(i)
    }

    /** 覆盖 [frame] 的循环段下标; 无则 -1 */
    fun cycleAt(cycles: List<AnimationCycle>, frame: Int): Int {
        for (i in cycles.indices) {
            val c = cycles[i]
            if (frame in c.startFrame..c.endFrame) return i
        }
        return -1
    }
}
