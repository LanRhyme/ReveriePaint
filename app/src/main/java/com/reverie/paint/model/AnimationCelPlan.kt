/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** 关键帧删除动作: 清空画面 / 仅删除关键帧 / 波纹删除(后续帧左移) */
enum class FrameDeleteAction {
    CLEAR,
    DELETE,
    RIPPLE_DELETE,
}

/** 波纹删除计划: 剩余关键帧原时间、平移后的新时间及新的末帧保持时长 */
data class RippleDeletePlan(
    val remainingOldTimes: List<Int>,
    val remainingNewTimes: List<Int>,
    val newLastHold: Int,
)

/** Edits are bounded before changing pixels, so Krita's held exposure cannot leak to neighbours. */
internal object AnimationCelPlan {
    data class Insertion(val time: Int, val source: Int?)

    /** Native key times are sorted. Resolve the held drawing before skipping occupied slots. */
    fun insertion(times: IntArray, playhead: Int, duplicate: Boolean): Insertion? {
        if (playhead !in 0 until Int.MAX_VALUE) return null
        val index = times.binarySearch(playhead)
        val owner = if (index >= 0) index else -index - 2
        val source = if (duplicate) times.getOrNull(owner) ?: return null else null
        var time = playhead
        var i = index
        while (i in times.indices && times[i] == time) {
            if (time == Int.MAX_VALUE - 1) return null
            time++
            i++
        }
        return Insertion(time, source)
    }

    data class Range(val start: Int, val endExclusive: Int)

    fun range(time: Int, shots: List<StoryboardFrame>): Range {
        require(time in 0 until Int.MAX_VALUE)
        val shot = shots.firstOrNull { time >= it.start && time < it.endExclusive }
        return if (shot != null) Range(shot.start, shot.endExclusive) else Range(time, time + 1)
    }

    sealed interface Edit {
        data class Blank(val time: Int) : Edit
        data class Copy(val from: Int, val to: Int) : Edit
        data class Remove(val time: Int) : Edit
    }

    /**
     * @param protectTail 是否为"被替换的尾部曝光"补边界键。
     *   普通动画轨道在末尾新建帧时没有后续内容需要保护, 补边界会在时间轴上
     *   多出一格, 看起来像一次加了两帧; 这类情况传 false。
     *   字幕分镜 (固定时长) 和中间插入必须保持 true。
     */
    fun edits(
        times: List<Int>,
        range: Range,
        erase: Boolean,
        preserveDrawing: Boolean,
        protectTail: Boolean = true,
    ): List<Edit> {
        require(range.start >= 0 && range.endExclusive > range.start)
        val keys = times.sorted()
        val result = mutableListOf<Edit>()
        if (protectTail && range.endExclusive !in keys) {
            val afterSource = keys.lastOrNull { it < range.endExclusive }
            result += if (afterSource != null) Edit.Copy(afterSource, range.endExclusive)
                else Edit.Blank(range.endExclusive)
        }
        if (erase) {
            // Include internal keys when deleting a stretched storyboard shot, but keep its timing.
            for (key in keys.filter { it >= range.start && it < range.endExclusive }) {
                result += Edit.Remove(key)
                result += Edit.Blank(key)
            }
            if (range.start !in keys) result += Edit.Blank(range.start)
        } else if (range.start !in keys) {
            val source = keys.lastOrNull { it < range.start }
            result += if (preserveDrawing && source != null) Edit.Copy(source, range.start)
                else Edit.Blank(range.start)
        }
        return result
    }

    /**
     * 计算删除 [removeTime] 后的波纹平移计划:
     * - 仅剩 1 帧或目标不在关键帧列表中时返回 null
     * - 删除非末帧时, 后续帧整体左移该帧占用的跨度, [lastHold] 保持不变
     * - 删除末帧时, 其余帧位置不变且新末帧保持时长重置为 1
     */
    fun computeRippleDeletePlan(
        times: List<Int>,
        removeTime: Int,
        lastHold: Int,
    ): RippleDeletePlan? {
        val sorted = times.distinct().sorted()
        if (sorted.size <= 1) return null
        val idx = sorted.indexOf(removeTime)
        if (idx < 0) return null

        if (idx == sorted.lastIndex) {
            val remaining = sorted.subList(0, idx).toList()
            return RippleDeletePlan(
                remainingOldTimes = remaining,
                remainingNewTimes = remaining,
                newLastHold = 1,
            )
        }

        val removedSpan = sorted[idx + 1] - sorted[idx]
        val oldTimes = ArrayList<Int>(sorted.size - 1)
        val newTimes = ArrayList<Int>(sorted.size - 1)
        for (i in sorted.indices) {
            if (i == idx) continue
            val t = sorted[i]
            oldTimes.add(t)
            newTimes.add(if (i > idx) t - removedSpan else t)
        }
        return RippleDeletePlan(
            remainingOldTimes = oldTimes,
            remainingNewTimes = newTimes,
            newLastHold = lastHold.coerceAtLeast(1),
        )
    }
}
