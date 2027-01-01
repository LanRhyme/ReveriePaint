// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.components.transition

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.ui.Modifier
import com.reverie.paint.ui.theme.Motion

/** 拖动的卡片和为它让位的行使用同一周期。直接跟手的行不做位移插值。 */
internal const val RowPlacementMillis = 235

internal fun Modifier.reorderableRowMotion(
    scope: LazyItemScope,
    dragging: Boolean = false,
    fade: Boolean = true,
): Modifier {
    if (!Motion.enabled || dragging) return this
    return with(scope) {
        this@reorderableRowMotion.animateItem(
            fadeInSpec = if (fade) Motion.effects(125) else null,
            placementSpec = Motion.spatial(RowPlacementMillis),
            fadeOutSpec = if (fade) Motion.effects(105) else null,
        )
    }
}

/** 有稳定键的网格在筛选和重排时跟随列表的动效设置。 */
internal fun Modifier.reorderableGridMotion(scope: LazyGridItemScope): Modifier {
    if (!Motion.enabled) return this
    return with(scope) {
        this@reorderableGridMotion.animateItem(
            fadeInSpec = Motion.effects(120),
            placementSpec = Motion.spatial(RowPlacementMillis),
            fadeOutSpec = Motion.effects(95),
        )
    }
}
