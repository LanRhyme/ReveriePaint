/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

/**
 * 纯 Kotlin 文本图层命中范围与切换判定策略。
 */
object TextLayerHitPolicy {

    /**
     * 决定文本工具在画布点击时允许参与命中检测的图层索引列表 (从高优先级到低优先级)。
     *
     * 规则:
     * 1. 若当前选中图层本身就是文本图层: 仅在其自身可见 (含祖先组可见) 且未锁定时允许命中自身,
     *    严禁越层命中其他文本图层, 避免误点导致跨层跳转与文本覆盖。
     * 2. 若当前选中图层不是文本图层: 自顶向下扫描可见 (含祖先组可见) 且未锁定的文本图层。
     */
    fun candidateLayerIndicesForHitTest(
        layerCount: Int,
        currentLayerIndex: Int,
        isCurrentLayerText: Boolean,
        isTextLayerAt: (Int) -> Boolean,
        isLockedAt: (Int) -> Boolean,
        isEffectivelyHiddenAt: (Int) -> Boolean,
    ): List<Int> {
        if (layerCount <= 0) return emptyList()
        if (isCurrentLayerText && currentLayerIndex in 0 until layerCount) {
            return if (!isLockedAt(currentLayerIndex) && !isEffectivelyHiddenAt(currentLayerIndex)) {
                listOf(currentLayerIndex)
            } else {
                emptyList()
            }
        }
        val result = ArrayList<Int>()
        for (idx in (layerCount - 1) downTo 0) {
            if (!isTextLayerAt(idx)) continue
            if (isLockedAt(idx) || isEffectivelyHiddenAt(idx)) continue
            result.add(idx)
        }
        return result
    }

    /**
     * 切换当前选中图层时是否需要自动提交或取消正在进行的文本编辑。
     * 无论当前编辑的是已有图层 ([editingTextLayerId] != null) 还是尚未建层的新草稿 (== null),
     * 只要发生了图层切换且目标图层与编辑来源不同, 就必须收敛编辑态。
     */
    fun shouldCommitOrCancelOnLayerSwitch(
        isTypographyEditing: Boolean,
        editingTextLayerId: Long?,
        targetLayerId: Long?,
        layerSwitched: Boolean,
    ): Boolean {
        if (!isTypographyEditing || !layerSwitched) return false
        return editingTextLayerId == null || targetLayerId != editingTextLayerId
    }

    /** 未选中文本块的点击命中外扩容差 (文档像素, 防止低缩放时邻近气泡被大范围误吸)。 */
    fun textHitMarginDocPx(density: Float, currentScale: Float): Float =
        ((6f * density) / maxOf(0.01f, currentScale)).coerceAtMost(28f)

    /** 已选中文本框的平移拖拽命中容差 (文档像素)。 */
    fun activeTextBoxMoveMarginDocPx(density: Float, currentScale: Float): Float =
        ((12f * density) / maxOf(0.01f, currentScale)).coerceAtMost(48f)
}
