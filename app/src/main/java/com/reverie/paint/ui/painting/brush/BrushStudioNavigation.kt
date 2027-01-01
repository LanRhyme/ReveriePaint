// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import kotlin.math.roundToInt
import top.reverienook.revo.ui.RevoSelectionScope
import top.reverienook.revo.ui.RevoSelectionTrack
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

/** 八个标签放在滚动内容里。高亮和标签使用同一坐标系，手动滚动时不会拖尾。 */
@Composable
internal fun BrushStudioNavigation(
    selected: StudioTab,
    wide: Boolean,
    panel: Color,
    onSelect: (StudioTab) -> Unit,
) = key(wide) {
    val colors = RevoTheme.colors
    val scroll = rememberScrollState()
    val bounds = remember { mutableStateMapOf<StudioTab, IntRange>() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val range = bounds[selected]
    val viewport = scroll.viewportSize
    LaunchedEffect(selected, range, viewport) {
        if (range == null || viewport <= 0) return@LaunchedEffect
        val next = brushTabScroll(scroll.value, viewport, range.first, range.last + 1)
        if (next == scroll.value) return@LaunchedEffect
        if (Motion.enabled) scroll.animateScrollTo(next, Motion.spatial(255)) else scroll.scrollTo(next)
    }
    val tabs: @Composable RevoSelectionScope.() -> Unit = {
        for (tab in StudioTab.entries) {
            val active = tab == selected
            val source = remember(tab) { MutableInteractionSource() }
            val ink by animateColorAsState(
                if (active) colors.accent else colors.text, RevoTheme.motion.effects(), label = "brushTabText",
            )
            val tint by animateColorAsState(
                if (active) colors.accent else colors.subText, RevoTheme.motion.effects(), label = "brushTabIcon",
            )
            Row(
                Modifier.then(if (wide) Modifier.fillMaxWidth() else Modifier)
                    .onPlaced { item ->
                        val origin = item.positionInParent()
                        val extent = if (wide) item.size.height else item.size.width
                        val start = when {
                            wide -> origin.y.roundToInt()
                            rtl -> (item.parentLayoutCoordinates?.size?.width ?: 0) - origin.x.roundToInt() - extent
                            else -> origin.x.roundToInt()
                        }
                        bounds[tab] = start until start + extent
                    }
                    .selectionTarget(tab)
                    .pressScale(source)
                    .clip(PaintCornerShape(RevoTheme.corners.md))
                    .selectable(active, source, indication = null, role = Role.Tab) { onSelect(tab) }
                    .padding(horizontal = 12.dp, vertical = if (wide) 10.dp else 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 5.dp),
            ) {
                Icon(painterResource(tab.iconRes), null, Modifier.size(if (wide) 18.dp else 13.dp), tint)
                Text(
                    stringResource(tab.titleRes), color = ink, fontSize = if (wide) 13.5.sp else 11.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    val frame = if (wide) {
        Modifier.width(148.dp).fillMaxHeight().background(panel).padding(10.dp).verticalScroll(scroll)
    } else {
        Modifier.fillMaxWidth().background(panel).padding(horizontal = 8.dp, vertical = 6.dp)
            .horizontalScroll(scroll)
    }
    Box(frame) {
        RevoSelectionTrack(
            selectedKey = selected,
            color = colors.accent.copy(alpha = if (wide) .14f else .16f),
            itemColor = if (wide) Color.Unspecified else colors.panelHi,
            cornerRadius = RevoTheme.corners.md,
            durationMillis = 260,
        ) {
            val scope = this
            if (wide) {
                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    scope.tabs()
                }
            } else {
                Row(
                    Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { scope.tabs() }
            }
        }
    }
}

@Composable
internal fun StudioOptionGrid(options: List<Pair<Int, Int>>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = RevoTheme.colors
    RevoSelectionTrack(
        selectedKey = selected,
        color = colors.accent.copy(alpha = .16f),
        itemColor = colors.panelHi,
        cornerRadius = RevoTheme.corners.sm,
        durationMillis = 235,
    ) {
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in options.chunked(2)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((id, res) in row) {
                        val active = selected == id
                        val source = remember(id) { MutableInteractionSource() }
                        val ink by animateColorAsState(
                            if (active) colors.accent else colors.subText,
                            RevoTheme.motion.effects(),
                            label = "brushOptionText",
                        )
                        Box(
                            Modifier.weight(1f).selectionTarget(id).pressScale(source)
                                .clip(PaintCornerShape(RevoTheme.corners.sm))
                                .selectable(active, source, indication = null, role = Role.RadioButton) {
                                    onSelect(id)
                                }
                                .padding(vertical = 8.dp, horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(res), color = ink, fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun ScratchpadSwatches(choices: List<String>, selected: String, onPick: (String) -> Unit) {
    val colors = RevoTheme.colors
    RevoSelectionTrack(
        selectedKey = choices.firstOrNull { it.equals(selected, ignoreCase = true) },
        color = colors.accent,
        cornerRadius = 11.dp,
        durationMillis = 215,
    ) {
        Row(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (hex in choices) {
                val swatch = remember(hex) {
                    runCatching { Color(hex.toColorInt()) }.getOrDefault(Color.Black)
                }
                val source = remember(hex) { MutableInteractionSource() }
                Box(
                    Modifier.size(22.dp).selectionTarget(hex).pressScale(source, pressedScale = .9f)
                        .clip(CircleShape)
                        .selectable(hex.equals(selected, ignoreCase = true), source, null, role = Role.RadioButton) {
                            onPick(hex)
                        }
                        .semantics { contentDescription = hex }
                        .padding(2.dp)
                        .background(swatch, CircleShape)
                        .border(.8.dp, colors.text.copy(alpha = .18f), CircleShape),
                )
            }
        }
    }
}
