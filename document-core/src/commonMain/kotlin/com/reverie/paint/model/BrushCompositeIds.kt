// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/**
 * 笔刷混合模式 id 的唯一规范化入口。
 *
 * 笔刷笔触把 `CompositeOp` 原样交给 Krita 的 `KisPainter::setCompositeOpId`；id 不存在时
 * `KoColorSpace::compositeOp`（KoColorSpace.cpp:370-385）会退回 COMPOSITE_OVER 并打 warning，
 * 也就是「悄悄变成正常」。图层/渲染/图案填充路径对 "difference" 做了特判，笔刷路径没有，
 * 所以 UI 或旧数据里的图层别名必须在这里改成 Krita 真 id：
 *  - difference  → diff       （COMPOSITE_DIFF）
 *  - luminosity  → luminize   （COMPOSITE_LUMINIZE）
 * 其余 id 原样返回。读、写、下发引擎三处都经过这里。
 */
object BrushCompositeIds {
    private val ALIASES = mapOf(
        "difference" to "diff",
        "luminosity" to "luminize",
    )

    fun canonical(op: String): String {
        val t = op.trim()
        return ALIASES[t] ?: t
    }

    /**
     * 画笔层不能用的 Porter-Duff 类模式 → 等价安全模式 (issue #260)。
     *
     * Krita 的画笔合成以 dab 的**矩形**为作用域: `copy` / `destination-in` / `destination-atop`
     * 会把矩形内笔尖以外的像素一起改写, 表现为"下笔处一块方形橡皮", 强度还随笔刷不透明度变化。
     * 它们无法按逐 dab 正确表达, 但画笔目录仍镜像 Krita 全量 op (便于显示旧预设/导入物的真实值),
     * 因此在**下发引擎之前**做一次等价降级:
     * - copy            → normal  (按覆盖率加权的 copy 与 over 等价)
     * - destination-atop→ behind  (只在不透明区域之外上色, 与遮罩后的 atop 等价)
     * - destination-in  → normal  (无逐 dab 语义, 仅保证不破坏画面)
     * 图层混合模式不经过这里, 这三种语义在图层上完整保留。
     */
    private val STROKE_UNSAFE_TO_SAFE = mapOf(
        "copy" to "normal",
        "destination-atop" to "behind",
        "destination-in" to "normal",
    )

    /** 画笔选择器里应隐藏的 id (仍保留在目录中, 以正确显示旧预设) */
    val STROKE_UNSUPPORTED: Set<String> = STROKE_UNSAFE_TO_SAFE.keys

    /** 下发引擎前的最后一道闸: 见 [STROKE_UNSAFE_TO_SAFE] */
    fun forStroke(op: String): String = STROKE_UNSAFE_TO_SAFE[op] ?: op
}
