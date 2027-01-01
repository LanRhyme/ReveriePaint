// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoTopRightScrollIndicator
import top.reverienook.revo.ui.pressScale

@Composable
internal fun BrushCategoryRail(
    categories: List<String>,
    current: String,
    state: LazyGridState,
    onSelect: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
    menu: @Composable (String, Boolean, () -> Unit) -> Unit,
) {
    val pinned = remember { BrushGroupIds.PINNED.toSet() }
    val drag = rememberBrushShelfDrag(state, categories, pinned) { it }
    var menuTarget by remember { mutableStateOf<String?>(null) }
    val colors = RevoTheme.colors
    RevoFlightHost(Modifier.width(88.dp).fillMaxHeight().clipToBounds()) {
        val rail = this
        LazyVerticalGrid(
            columns = GridCells.Fixed(1),
            state = state,
            userScrollEnabled = drag.pickup == null,
            modifier = Modifier.fillMaxSize().background(colors.panelHi.copy(alpha = .35f)),
        ) {
            items(drag.items, key = { it }) { category ->
                val active = category == current
                val icon = when (category) {
                    BrushGroupIds.FAVORITE -> R.drawable.ic_star
                    BrushGroupIds.RECENT -> R.drawable.ic_clock
                    else -> null
                }
                val source = remember { MutableInteractionSource() }
                val select = { if (!active) onSelect(category) }
                val openMenu = { menuTarget = category }
                val gesture = if (category in pinned) {
                    Modifier.combinedClickable(
                        interactionSource = source, indication = null, onClick = select, onLongClick = openMenu,
                    )
                } else {
                    Modifier.reorderDragGesture(
                        key = category, interaction = source,
                        onTap = select, onLongPressOnly = openMenu,
                        onDragStart = { drag.start(category) },
                        onDrag = { _, delta -> drag.move(delta) },
                        onDragEnd = { drag.finish { _, order -> onReorder(order) } },
                        onDragCancel = drag::cancel,
                    )
                }
                val shape = PaintCornerShape(RevoTheme.corners.sm)
                val ink by animateColorAsState(
                    if (active) colors.accent else colors.subText, RevoTheme.motion.effects(), label = "brushCategory",
                )
                Box(
                    modifier = Modifier.brushPickupMotion(this, drag, category)
                        .fillMaxWidth().padding(horizontal = 5.dp, vertical = 2.dp).height(38.dp)
                        .pressScale(source, pressedScale = .97f).clip(shape)
                        .semantics { selected = active }.then(gesture),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (active) BrushSelection(rail, category, shape, .16f)
                    Row(
                        Modifier.padding(start = 12.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (icon != null) Icon(painterResource(icon), null, Modifier.size(14.dp), tint = ink)
                        Text(
                            brushCategoryDisplayName(category), color = ink, fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    menu(category, menuTarget == category) { menuTarget = null }
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            RevoTopRightScrollIndicator(
                gridState = state, topPadding = 4.dp, endPadding = 2.dp,
                minOverflowRatio = .75f, minOverflowDp = 180.dp,
            )
        }
    }
}
