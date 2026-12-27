// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.reverienook.revo.ui.*

/** Each host supplies only the tabs supported by its brush engine. */
@Composable
fun <T : Any> PaintingBrushTabs(
    tabs: List<T>, current: T, select: (T) -> Unit, vertical: Boolean,
    title: @Composable (T) -> String, icon: @Composable (T) -> Painter,
) {
    val colors = RevoTheme.colors
    @Composable
    fun Tab(tab: T) {
        val active = tab == current
        val interaction = remember { MutableInteractionSource() }
        val background = when {
            active -> colors.accent.copy(alpha = if (vertical) .14f else .16f)
            vertical -> Color.Transparent
            else -> colors.panelHi
        }
        Row(
            (if (vertical) Modifier.fillMaxWidth() else Modifier)
                .pressScale(interaction)
                .clip(RevoSmoothCornerShape(RevoTheme.corners.md)).background(background)
                .semantics { selected = active }
                .clickable(interactionSource = interaction, indication = null) { select(tab) }
                .padding(horizontal = 12.dp, vertical = if (vertical) 10.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (vertical) 10.dp else 5.dp),
        ) {
            Icon(
                icon(tab), null, Modifier.size(if (vertical) 18.dp else 13.dp),
                if (active) colors.accent else colors.subText,
            )
            Text(
                title(tab), color = if (active) colors.accent else colors.text,
                fontSize = if (vertical) 13.5.sp else 11.5.sp,
                lineHeight = if (vertical) 19.sp else 16.sp, maxLines = 1,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
    if (vertical) {
        Column(
            Modifier.width(148.dp).fillMaxHeight().background(colors.panel)
                .verticalScroll(rememberScrollState()).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEach { Tab(it) }
        }
    } else {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = tabs.indexOf(current).coerceAtLeast(0))
        LaunchedEffect(current, tabs) {
            val index = tabs.indexOf(current)
            if (index < 0) return@LaunchedEffect
            val layout = list.layoutInfo
            val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
            if (item == null || item.offset < layout.viewportStartOffset ||
                item.offset + item.size > layout.viewportEndOffset
            ) {
                list.requestScrollToItem(index)
            }
        }
        LazyRow(
            Modifier.fillMaxWidth().background(colors.panel), state = list,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { items(tabs) { Tab(it) } }
    }
}
