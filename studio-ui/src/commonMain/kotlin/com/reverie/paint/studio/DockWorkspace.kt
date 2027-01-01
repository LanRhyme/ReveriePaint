// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.home.PaintingPanelDisplay
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.RevoSmoothCornerShape

/**
 * Render a controlled workspace in a bounded area. Only committed changes go to [onWorkspaceChange].
 * [content] fills one panel. For toolbars and compact brush strips [RailFlow] describes the live
 * orientation and lane count. Keep editor state in the host. The canvas stays mounted across
 * tab changes and docking operations, including when its body is temporarily hidden.
 */
@Composable
fun DockWorkspace(
    workspace: Workspace,
    onWorkspaceChange: (Workspace) -> Unit,
    label: (DockItem) -> String,
    modifier: Modifier = Modifier,
    toolCount: Int = 6,
    cursors: DockCursors = DockCursors(),
    canvasOnly: Boolean = false,
    raiseCanvas: Boolean = false,
    panels: PaintingPanelDisplay = PaintingPanelDisplay(),
    temporaryColor: PaletteAnchor? = null,
    content: @Composable (DockItem, RailFlow) -> Unit,
) {
    val latestChange by rememberUpdatedState(onWorkspaceChange)
    val focused = LocalWindowInfo.current.isWindowFocused
    val scale = LocalDensity.current.density
    BoxWithConstraints(
        modifier.fillMaxSize().clipToBounds().background(RevoTheme.colors.bg),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        val layout = if (canvasOnly) remember { Workspace(DockItem.CANVAS.single(), locked = true) } else workspace
        val geometry = remember(layout, maxWidth, maxHeight, toolCount, panels.sliderHeight) {
            DockGeometry(
                layout, maxWidth.value, maxHeight.value,
                rails = RailMetrics(toolCount, panels.sliderHeight, wrapTools = true),
            )
        }
        val input = remember(geometry, scale, focused, cursors) {
            DockInteraction(geometry, focused, cursors) { latestChange(it) }
        }
        DisposableEffect(input) { onDispose { input.dispose() } }
        Box(
            Modifier.fillMaxSize().onGloballyPositioned { input.origin = it.positionInRoot() }
                .onPreviewKeyEvent(input::onKey).focusRequester(input.focus).focusable(),
            contentAlignment = AbsoluteAlignment.TopLeft,
        ) {
            DockSurface(input, label, canvasOnly, raiseCanvas, panels, content)
            temporaryColor?.let { anchor ->
                val bounds = anchor.bounds(geometry.viewport.tabBody, geometry.floatingArea, scale)
                val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
                Box(
                    Modifier.dockAt(bounds, 25f).colorDropBarrier().shadow(5.dp, shape, clip = true)
                        .background(RevoTheme.colors.panel).run { with(input) { panel(null) } },
                ) {
                    content(DockItem.QUICK_COLOR, panelFlow)
                }
            }
            DockOverlay(input, label)
        }
    }
}

// Round the two edges independently so adjacent panels share a pixel boundary at fractional DPI.
internal fun Modifier.dockAt(rect: DockRect, z: Float, visible: Boolean = true): Modifier =
    zIndex(z).absoluteOffset { IntOffset(rect.x.dp.roundToPx(), rect.y.dp.roundToPx()) }
        .layout { measurable, _ ->
            val width = ((rect.x + rect.w).dp.roundToPx() - rect.x.dp.roundToPx()).coerceAtLeast(0)
            val height = ((rect.y + rect.h).dp.roundToPx() - rect.y.dp.roundToPx()).coerceAtLeast(0)
            val child = measurable.measure(Constraints.fixed(width, height))
            layout(width, height) {
                if (visible && width > 0 && height > 0) child.place(0, 0)
            }
        }

private val panelFlow = RailFlow(vertical = false, lanes = 1)

@Composable
private fun DockSurface(
    input: DockInteraction,
    label: (DockItem) -> String,
    canvasOnly: Boolean,
    raiseCanvas: Boolean,
    panels: PaintingPanelDisplay,
    content: @Composable (DockItem, RailFlow) -> Unit,
) = with(input) {
    val colors = RevoTheme.colors
    geometry.floating.forEach { (node, box, window) ->
        key("window", node.items) {
            val z = geometry.level(window)
            Box(
                Modifier.dockAt(box, z - .1f).shadow(7.dp)
                    .background(colors.panel.copy(alpha = panels.floatingOpacity)).panel(window),
            )
            if (node is Split) DockWindowHeader(input, node, box, window, label)
            if (!workspace.locked) {
                val size = minOf(22f, box.w, box.h)
                val handle = DockRect(box.x + box.w - size, box.y + box.h - size, size, size)
                DockResizeHandle(
                    description = stringResource(Res.string.dock_resize),
                    modifier = Modifier.dockAt(handle, z + .3f).resizable(checkNotNull(window), box),
                    iconSize = 13.dp, tint = colors.subText,
                )
            }
        }
    }

    // A single composition slot, independent of the order, floating status and active tab.
    val viewport = geometry.viewport
    val canvasVisible = workspace.visible(DockItem.CANVAS)
    val bounds = if (canvasOnly) DockRect(0f, 0f, geometry.width, geometry.height) else viewport.tabBody
    val level = if (raiseCanvas) 1900f else geometry.level(viewport.window)
    Box(
        Modifier.dockAt(bounds, level, canvasVisible)
            .clipToBounds().colorDropCanvas(geometry, canvasOnly, canvasVisible).panel(viewport.window),
    ) {
        content(DockItem.CANVAS, panelFlow)
    }

    if (canvasOnly) return@with
    geometry.cells.forEach { cell ->
        val (node, box, window) = cell
        val z = geometry.level(window)
        when {
            node === EmptyDock -> {
                Box(Modifier.dockAt(box, z).clipToBounds().background(colors.bg), contentAlignment = Alignment.Center) {
                    if (!workspace.locked) {
                        RevoTextButton(onClick = {
                            edit(workspace.move(DockItem.CANVAS.single(), DockTarget(EmptyDock, Side.TAB), box))
                        }) { Text(stringResource(Res.string.dock_canvas)) }
                    }
                }
            }
            node is Rail || node.isBrushStrip && minOf(box.w, box.h) < BRUSH_GRID_MIN -> {
                val item = node.items.single()
                val flow = if (node is Rail) geometry.rails.flow(node, box) else RailFlow(box.h > box.w, 1)
                key("rail", item) {
                    val background = if (window == null) colors.panel.copy(alpha = panels.mainOpacity)
                    else Color.Transparent
                    DockRail(input, cell, flow, label, background) { content(item, flow) }
                }
            }
            node is Tabs -> {
                val members = remember(node.items) { node.items.toSet() }
                val arrival = key("tabs", members) {
                    DockTabs(input, cell, node, label)
                    key(node.items) { Modifier.studioTabArrival(node) }
                }
                if (node.active != DockItem.CANVAS) key("panel", node.active) {
                    // Floating cells already have a single translucent window surface behind them.
                    val background = if (window == null) colors.panel.copy(alpha = panels.mainOpacity)
                    else Color.Transparent
                    Box(
                        Modifier.dockAt(cell.tabBody, z).clipToBounds().background(background)
                            .panel(window).then(arrival),
                    ) {
                        DockPanelDensity(node.active, cell.tabBody) { content(node.active, panelFlow) }
                    }
                }
            }
        }
    }

    geometry.dividers.forEach { divider ->
        val across = divider.split.across
        val area = divider.grip
        val pad = if (workspace.locked) 0f else 2f
        val hit = if (across) area.copy(x = area.x - pad, w = area.w + 2 * pad)
        else area.copy(y = area.y - pad, h = area.h + 2 * pad)
        DockDividerHandle(
            across = across,
            locked = workspace.locked,
            modifier = Modifier.dockAt(hit, geometry.level(divider.window) + .2f)
                .dividable(divider).panel(divider.window),
            thickness = (if (across) area.w else area.h).dp,
            tint = colors.subText.copy(alpha = .45f),
        )
    }
}

@Composable
private fun DockOverlay(input: DockInteraction, label: (DockItem) -> String) {
    val state = input.highlight ?: return
    val colors = RevoTheme.colors
    val rect = state.bounds
    val target = state.target
    val tint = colors.accent.copy(alpha = if (rect.w <= GUTTER || rect.h <= GUTTER) .85f else .18f)
    val frame = if (target == null) Modifier.dockAt(rect, 90f).clipToBounds().background(tint)
    else Modifier.dockHighlight(rect, 90f, tint)
    Box(
        frame.border(1.dp, colors.accent),
        contentAlignment = Alignment.Center,
    ) {
        val moving = state.moving
        if (moving != null && rect.w > 90f && rect.h > 30f) {
            val text = when {
                target == null -> stringResource(Res.string.dock_float)
                target.node === EmptyDock -> stringResource(Res.string.dock_here)
                state.tabMarker != null && target.node.items.containsAll(moving.items) ->
                    stringResource(Res.string.dock_reorder)
                state.tabMarker != null -> stringResource(Res.string.dock_join)
                moving.items.size > 1 -> stringResource(Res.string.dock_move_group)
                else -> label(moving.items.first())
            }
            RevoSwap(
                text,
                Modifier.background(colors.accent, RevoTheme.current.cardShape).padding(12.dp, 5.dp),
                distance = 5.dp,
            ) { hint ->
                Text(hint, color = colors.onAccent, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    state.tabMarker?.let { marker ->
        Box(Modifier.dockHighlight(marker, 91f, colors.accent.copy(alpha = .35f))) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(colors.accent))
        }
    }
}
