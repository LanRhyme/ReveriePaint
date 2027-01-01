// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.commitBrushOrderFromView
import com.reverie.paint.core.isBrushModified
import com.reverie.paint.core.isFavoriteBrush
import com.reverie.paint.core.toggleFavoriteBrush
import com.reverie.paint.model.BrushPanelViewMode
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoFlightScope
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import top.reverienook.revo.ui.pressScale
import top.reverienook.revo.ui.rememberRevoPosition

/** 每一帧只布局一份预设。宿主保留可见的图标与笔迹，网格负责同一排版内的排序和筛选。 */
@Composable
internal fun BrushPresetShelf(
    vm: PaintViewModel,
    presets: List<BrushPresetInfo>,
    state: LazyGridState,
    canReorder: Boolean,
    showGroup: Boolean,
    batch: Boolean,
    checkedIds: Set<String>,
    panel: RevoFlightScope,
    detailIndex: Int?,
    linkDetail: Boolean,
    onClick: (BrushPresetInfo) -> Unit,
    onMenu: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val mode = vm.brushPanelViewMode
    val drag = key(mode) { rememberBrushShelfDrag(state, presets) { it.id } }
    val step by rememberRevoPosition(mode.ordinal.toFloat(), tracking = false, durationMillis = 200)
    val spacing = Arrangement.spacedBy(if (mode == BrushPanelViewMode.TWO_COLUMN) 5.dp else 4.dp)
    val inset = if (mode.isGrid) 6.dp else 8.dp
    Box(modifier) {
        RevoFlightHost(Modifier.fillMaxSize().padding(horizontal = inset).clipToBounds()) {
            val grid = this
            // 换列时避免让旧行按新宽度叠在一起。名字和操作区原位淡入，图片走各自的路径。
            key(mode) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(mode.columns),
                    state = state,
                    userScrollEnabled = drag.pickup == null,
                    horizontalArrangement = spacing,
                    verticalArrangement = spacing,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        alpha = 1f - .64f * kotlin.math.abs(step - mode.ordinal).coerceAtMost(1f)
                    },
                ) {
                    items(drag.items, key = { it.id }) { preset ->
                        val active = preset.index == vm.brushPresetIndex
                        val source = remember { MutableInteractionSource() }
                        val click = { onClick(preset) }
                        val menu = { onMenu(preset.id) }
                        val gesture = if (canReorder) {
                            Modifier.reorderDragGesture(
                                key = preset.id,
                                interaction = source,
                                onTap = click,
                                onLongPressOnly = menu,
                                onDragStart = { drag.start(preset.id) },
                                onDrag = { _, delta -> drag.move(delta) },
                                onDragEnd = {
                                    drag.finish { id, order -> vm.commitBrushOrderFromView(id, order.map { it.id }) }
                                },
                                onDragCancel = drag::cancel,
                            )
                        } else {
                            Modifier.combinedClickable(
                                interactionSource = source,
                                indication = null,
                                onClick = click,
                                onLongClick = if (batch) null else menu,
                            )
                        }
                        val placement = Modifier.brushPickupMotion(this, drag, preset.id)
                        val share = active && linkDetail
                        BrushPresetCell(
                            preset = preset,
                            mode = mode,
                            isSelected = active,
                            favorite = vm.isFavoriteBrush(preset.id),
                            modified = vm.isBrushModified(preset.id),
                            batch = batch,
                            checked = preset.id in checkedIds,
                            subtitle = if (showGroup) brushCategoryDisplayName(preset.group) else null,
                            stroke = if (mode.showsStrokePreview) rememberPresetStrokePreview(vm, preset) else null,
                            host = grid,
                            thumbHost = if (share) panel else grid,
                            thumbVisible = !share || detailIndex != preset.index,
                            onFavorite = { vm.toggleFavoriteBrush(preset.id) },
                            modifier = placement
                                .pressScale(source, pressedScale = if (mode.isGrid) .96f else .984f)
                                .then(gesture),
                        )
                    }
                }
            }
        }
        RevoTopRightScrollIndicator(
            gridState = state, topPadding = 6.dp, endPadding = 4.dp,
            minOverflowRatio = .75f, minOverflowDp = 180.dp,
        )
    }
}
