// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.ToolGroup
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

private val ToolGroup.title get() = when (this) {
    ToolGroup.BRUSH -> Res.string.tool_group_brush
    ToolGroup.FILL -> Res.string.tool_group_fill
    ToolGroup.SHAPES -> Res.string.tool_group_shapes
    ToolGroup.SELECTION -> Res.string.tool_group_selection
    ToolGroup.TRANSFORM -> Res.string.tool_group_transform
    ToolGroup.VIEW -> Res.string.tool_group_view
    ToolGroup.OTHER -> Res.string.tool_group_other
}

fun <T> paintingToolGroups(
    tools: List<T>, pinned: List<T>, group: (T) -> ToolGroup,
): Map<ToolGroup, List<T>> {
    val remaining = tools.filterNot { it in pinned }.groupBy(group)
    return ToolGroup.entries.filter { it in remaining }.associateWith { remaining.getValue(it) }
}

internal fun allToolsPlacement(floating: FloatingUiConfig?, leftHand: Boolean): Pair<Alignment, Modifier> {
    if (floating != null) {
        val host = floating.toolRailPosition
        return paintingPopupPlacement(host, floating.popupInwardMarginDp(host).dp, edgeInset = 24.dp)
    }
    val inset = Modifier.padding(vertical = 48.dp)
    return if (leftHand) Alignment.CenterEnd to inset.padding(end = 52.dp)
    else Alignment.CenterStart to inset.padding(start = 52.dp)
}

/** The view group is a single measured target for Android's onboarding overlay. */
@Composable
fun <T> PaintingAllToolsPanel(
    groups: Map<ToolGroup, List<T>>,
    floating: FloatingUiConfig?,
    leftHand: Boolean,
    onDismiss: () -> Unit,
    onCustomize: () -> Unit,
    surface: Modifier,
    modifier: Modifier = Modifier,
    viewGroup: Modifier = Modifier,
    startAtView: Boolean = false,
    extras: LazyListScope.() -> Unit = {},
    cell: @Composable (T, Modifier) -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
    val (align, padding) = allToolsPlacement(floating, leftHand)
    val initial = if (startAtView && ToolGroup.VIEW in groups) {
        groups.entries.takeWhile { it.key != ToolGroup.VIEW }.sumOf { 1 + (it.value.size + 1) / 2 }
    } else 0
    val listState = rememberLazyListState(initial)
    Box(
        modifier.fillMaxSize().clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss,
        ),
    ) {
        Column(
            Modifier.align(align).then(padding).width(236.dp).clip(shape).then(surface)
                .glassBorder(shape).clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                ) {}.padding(10.dp).fillMaxHeight(.82f),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 6.dp, start = 2.dp, end = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(Res.string.tool_all_tools_title), Modifier.weight(1f), colors.text,
                    fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                )
                Box(
                    Modifier.size(36.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).clickable(
                        onClick = onCustomize,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_sliders), stringResource(Res.string.tool_customize_bar),
                        Modifier.size(16.dp), colors.icon,
                    )
                }
            }
            LazyColumn(
                state = listState, modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((group, entries) in groups) {
                    if (group == ToolGroup.VIEW) {
                        item(key = group.name) {
                            Column(viewGroup.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                ToolSectionTitle(stringResource(group.title))
                                entries.chunked(2).forEach { ToolPair(it, cell) }
                            }
                        }
                    } else {
                        paintingToolSection(group.name, { stringResource(group.title) }, entries, cell)
                    }
                }
                extras()
            }
        }
    }
}

fun <T> LazyListScope.paintingToolSection(
    key: String, title: @Composable () -> String, entries: List<T>, cell: @Composable (T, Modifier) -> Unit,
) {
    if (entries.isEmpty()) return
    item(key = key) { ToolSectionTitle(title()) }
    items(entries.chunked(2)) { ToolPair(it, cell) }
}

@Composable
private fun ToolSectionTitle(title: String) {
    Text(
        title, Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp), RevoTheme.colors.subText,
        fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun <T> ToolPair(entries: List<T>, cell: @Composable (T, Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        entries.forEach { cell(it, Modifier.weight(1f)) }
        if (entries.size == 1) Spacer(Modifier.weight(1f))
    }
}

@Composable
fun PaintingToolCell(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    dimmed: Boolean = !enabled,
    description: String? = null,
    icon: @Composable (Color) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    val colors = RevoTheme.colors
    val background = if (selected) colors.accent.copy(alpha = .22f) else colors.panelHi.copy(alpha = .35f)
    val border = if (selected) Modifier.border(.8.dp, colors.accent.copy(alpha = .55f), shape) else Modifier
    val height = if (description == null) Modifier.height(34.dp) else Modifier.heightIn(min = 34.dp)
    Row(
        modifier.then(height).semantics { this.selected = selected }.pressScale(source, pressedScale = .95f)
            .clip(shape).background(background).then(border)
            .liquidHighlight(source, if (selected) colors.accent else Color.Unspecified, radius = 24.dp)
            .clickable(source, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = if (description == null) 0.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon(when {
            selected -> colors.accentHi
            dimmed -> colors.icon.copy(alpha = .35f)
            else -> colors.icon
        })
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label, color = when {
                    selected -> colors.accentHi
                    dimmed && description == null -> colors.text.copy(alpha = .35f)
                    else -> colors.text
                },
                fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (description != null) {
                Text(
                    description, color = if (dimmed) colors.subText.copy(alpha = .5f) else colors.subText,
                    fontSize = 9.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
