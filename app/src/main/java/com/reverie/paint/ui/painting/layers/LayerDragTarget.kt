/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.collectAttachedMaskIndices

/**
 * 获取指定图层集合在图层树中的所有子孙图层索引 (包含多层嵌套)。
 */
internal fun getAllDescendantIndices(
    indices: Collection<Int>,
    layers: List<PaintViewModel.LayerUiState>,
): Set<Int> {
    val result = mutableSetOf<Int>()
    for (idx in indices) {
        if (idx !in layers.indices) continue
        val l = layers[idx]
        if (!l.isGroup) {
            result.addAll(
                collectAttachedMaskIndices(
                    layers = layers,
                    parentIndex = idx,
                    depth = { it.depth },
                    isMask = { LayerNodeType.isMask(it.nodeType) },
                ),
            )
            continue
        }
        val e = (idx + 1 until layers.size).firstOrNull { layers[it].depth <= l.depth } ?: layers.size
        for (k in (idx + 1 until e)) {
            result.add(k)
        }
    }
    return result
}
