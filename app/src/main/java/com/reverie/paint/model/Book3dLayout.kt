/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/** 一个对开: 左页与右页各放一幅作品, [BLANK] 表示这一侧没有作品 */
data class Book3dOpening(val left: Int, val right: Int)

/** 书里的一格是什么 */
enum class Book3dSlotKind {
    /** 这里根本没有纸 (合上的书左右两侧) */
    NONE,

    /** 一张空白纸 */
    BLANK,

    /** 一幅作品 */
    ARTWORK,
}

/** 书里的一格: 空白页 / 一幅作品 ([artworkIndex] 指向作品列表) */
data class Book3dSlot(val kind: Book3dSlotKind, val artworkIndex: Int = -1)

/**
 * 生成整本书的页格序列。
 *
 * 带封面时书从合上的状态开始: `[无纸 | 第一幅作品]` —— 封面就是排在最前面的那幅作品,
 * 页面内容和内页完全一样; 想换封面把那一幅拖到最前面即可。翻到末尾是 `[空白封底 | 无纸]`。
 */
fun bookSlots(artworkCount: Int, withCover: Boolean): List<Book3dSlot> {
    val count = artworkCount.coerceAtLeast(0)
    val slots = ArrayList<Book3dSlot>(count + 4)
    if (withCover) slots += Book3dSlot(Book3dSlotKind.NONE)
    repeat(count) { slots += Book3dSlot(Book3dSlotKind.ARTWORK, it) }
    if (!withCover) return slots
    slots += Book3dSlot(Book3dSlotKind.BLANK)
    slots += Book3dSlot(Book3dSlotKind.NONE)
    // 补一张空白页, 让封底正好落在左页
    if (slots.size % 2 != 0) slots.add(slots.size - 2, Book3dSlot(Book3dSlotKind.BLANK))
    return slots
}

/**
 * 画集 3D 翻页的版式: 一幅作品占一页, 每两个页码组成一个对开。
 *
 * 翻页方向与实体书一致 —— 向后翻是把右页翻到左边, 所以第 0 个对开是 [第0页 | 第1页],
 * 翻过去后落在左边的正是这张纸的背面 (第2页)。
 */
class Book3dLayout(pageCount: Int) {

    val pageCount: Int = pageCount.coerceAtLeast(0)

    val openings: List<Book3dOpening> =
        List((pageCount + 1) / 2) { i ->
            Book3dOpening(
                left = if (2 * i < pageCount) 2 * i else BLANK,
                right = if (2 * i + 1 < pageCount) 2 * i + 1 else BLANK,
            )
        }

    /** 对开 [opening] 的左页或右页 (页码, 没有则为 [BLANK]) */
    fun face(opening: Int, left: Boolean): Int {
        if (opening !in openings.indices) return BLANK
        return if (left) openings[opening].left else openings[opening].right
    }

    /** 与该页同一张纸的另一面: 左页是上一张纸的背面, 右页是下一张纸的正面 */
    fun reverseFace(opening: Int, left: Boolean): Int =
        if (left) face(opening - 1, false) else face(opening + 1, true)

    /** 渲染这个对开 (含翻页动画里会露出的纸背) 需要的全部页码 */
    fun dependencies(opening: Int): List<Int> {
        if (opening !in openings.indices) return emptyList()
        return listOf(
            face(opening, true),
            face(opening, false),
            reverseFace(opening, true),
            reverseFace(opening, false),
        ).filter { it != BLANK }
    }

    companion object {
        const val BLANK = -1

        private const val DEFAULT_PAPER_ASPECT = 1.414f
        private const val MIN_PAPER_ASPECT = 0.25f
        private const val MAX_PAPER_ASPECT = 4f

        /**
         * 整本书统一的纸张高宽比: 取各作品高宽比的中位数, 作品本身按等比居中排在纸面上。
         * 作品尺寸缺失时回落到 A4 比例。
         */
        fun paperAspect(sizes: List<Pair<Int, Int>>): Float {
            val ratios = sizes
                .filter { (w, h) -> w > 0 && h > 0 }
                .map { (w, h) -> h.toFloat() / w.toFloat() }
                .sorted()
            if (ratios.isEmpty()) return DEFAULT_PAPER_ASPECT
            val median = ratios[ratios.size / 2]
            return median.coerceIn(MIN_PAPER_ASPECT, MAX_PAPER_ASPECT)
        }
    }
}
