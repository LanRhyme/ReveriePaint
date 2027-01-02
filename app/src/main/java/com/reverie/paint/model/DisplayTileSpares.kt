// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/**
 * 渲染线程独占的显示瓦片后备池。超出预算只丢引用，绝不提前复用或主动回收仍被 HWUI 引用的位图。
 * 每个队列只在建池时分配，换帧直接轮转引用，避免 addAll 在连续运笔时复制临时数组。
 */
internal class DisplayTileSpares<T : Any> {
    private var readyLimit = MAX_READY
    private var coolingLimit = MAX_READY
    private val ready = ArrayList<T>(MAX_READY)
    private var newest = ArrayList<T>(MAX_READY)
    private var middle = ArrayList<T>(MAX_READY)
    private var oldest = ArrayList<T>(MAX_READY)
    private var lastDraw = 0

    fun reset(constrained: Boolean, windowed: Boolean, drawCount: Int) {
        trim(aggressive = true)
        lastDraw = drawCount
        // 一块 516 × 516 的 ARGB 位图约 1 MiB。低内存设备最多保留 12 + 3 × 8 块。
        readyLimit = if (constrained) 12 else MAX_READY
        coolingLimit = if (constrained || windowed) 8 else MAX_READY
    }

    fun retire(tile: T) {
        if (newest.size < coolingLimit) newest.add(tile)
    }

    fun advance(drawCount: Int) {
        // 同一次 UI 绘制之间可能提交多个笔画批次，不能用这些批次抵扣冷却帧数。
        if (drawCount == lastDraw) return
        lastDraw = drawCount
        val cooled = oldest
        for (i in 0 until minOf(cooled.size, readyLimit - ready.size)) ready.add(cooled[i])
        cooled.clear()
        oldest = middle
        middle = newest
        newest = cooled
    }

    inline fun takeMatching(matches: (T) -> Boolean): T? {
        for (i in ready.indices) {
            if (matches(ready[i])) return ready.removeAt(i)
        }
        // 避免边缘尺寸长期占满后备池，使后续常用尺寸无法入池。
        if (ready.size == readyLimit) ready.removeAt(0)
        return null
    }

    fun trim(aggressive: Boolean) {
        ready.clear()
        if (aggressive) {
            newest.clear()
            middle.clear()
            oldest.clear()
        }
    }

    private companion object {
        const val MAX_READY = 24
    }
}
