// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.workspace

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.setStudioWorkspace
import com.reverie.paint.model.workspace.*
import com.reverie.paint.ui.painting.PaintingRevoTheme
import com.reverie.paint.ui.painting.quickcolor.QuickColorWindow
import com.reverie.paint.ui.painting.quickbrush.QuickBrushWindow
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoFlightHost
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoSelectionTrack
import top.reverienook.revo.ui.RevoTheme

internal fun Modifier.studioTap(label: String? = null, action: () -> Unit) = composed {
    clickable(remember { MutableInteractionSource() }, indication = null, onClickLabel = label, onClick = action)
}

// Claim the hit path even on an empty strip, without pre-empting a child's sliders or pen input.
private fun Modifier.panelInput(vm: PaintViewModel, window: DockWindow?): Modifier =
    pointerInput(window?.root?.items) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (window != null) {
                // Raising on DOWN replaces the frame and cancels the drag recognizer on a lower window.
                val start = vm.studioLayout
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.any { it.pressed })
                if (vm.studioLayout === start) vm.setStudioWorkspace(start.raise(window.root.items.first()))
            }
        }
    }

/** Emitted directly into the painting root so the stationary canvas can interleave with floating windows. */
@Composable
internal fun StudioWorkspace(
    vm: PaintViewModel,
    frame: StudioFrame,
    host: StudioHost,
    content: @Composable (DockItem, Boolean, Int) -> Unit,
) = PaintingRevoTheme(vm) {
    val colors = RevoTheme.colors
    val focused = LocalWindowInfo.current.isWindowFocused
    DisposableEffect(host, focused) {
        onDispose { host.clearModifiers() }
    }
    val drag = remember(frame, focused) { StudioDrag(frame, host, vm::setStudioWorkspace) }
    val files = rememberLayoutFiles(vm)
    val geometry = frame.geometry
    geometry.floating.forEach { (node, box, window) ->
        val z = frame.level(window)
        key("window", node.items) {
            Box(
                Modifier.studioAt(frame, box, z - .05f).followDrag(frame, node, window, box)
                    .shadow(5.dp, PaintCornerShape(RevoTheme.corners.sm))
                    .background(colors.panel).panelInput(vm, window),
            )
            if (node is Split) {
                val title = stringResource(R.string.studio_move)
                Row(
                    Modifier.studioAt(frame, box.copy(h = HANDLE_HEIGHT), z).followDrag(frame, node, window, box)
                        .background(colors.panelHi).panelInput(vm, window),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudioGrip(vm, drag, node, box, files, Modifier.size(28.dp))
                    Text(
                        title, with(drag) { Modifier.weight(1f).move(node, box) },
                        color = colors.subText, fontSize = 11.sp,
                    )
                }
            }
        }
    }
    geometry.cells.forEach { placement ->
        val (node, box, win) = placement
        val z = frame.level(win)
        when (node) {
            EmptyDock -> Box(
                Modifier.studioAt(frame, box, z).background(colors.bg).panelInput(vm, null),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.studio_dock_here),
                    Modifier.background(colors.panelHi, PaintCornerShape(RevoTheme.corners.card))
                        .studioTap { vm.setStudioWorkspace(frame.layout.focus(DockItem.CANVAS)) }
                        .padding(12.dp),
                    color = colors.subText, fontSize = 13.sp,
                )
            }
            is Rail -> key("rail", node.item) {
                val shell = Modifier.studioAt(frame, box, z).followDrag(frame, node, win, box)
                    .clipToBounds().background(colors.panel).panelInput(vm, win)
                val flow = geometry.rails.flow(node, box)
                if (flow.vertical) {
                    Column(shell, horizontalAlignment = Alignment.CenterHorizontally) {
                        StudioGrip(vm, drag, node, box, files, Modifier.fillMaxWidth().height(25.dp))
                        Box(Modifier.weight(1f).width((36 * flow.lanes).dp)) {
                            content(node.item, true, flow.lanes)
                        }
                    }
                } else {
                    Row(shell, verticalAlignment = Alignment.CenterVertically) {
                        StudioGrip(vm, drag, node, box, files, Modifier.fillMaxHeight().width(25.dp))
                        Box(Modifier.weight(1f).height((36 * flow.lanes).dp)) {
                            content(node.item, false, flow.lanes)
                        }
                    }
                }
            }
            is Tabs -> if (node.isBrushStrip && minOf(box.w, box.h) < BRUSH_GRID_MIN) {
                key("brushStrip") {
                    val vertical = box.h > box.w
                    val shell = Modifier.studioAt(frame, box, z).followDrag(frame, node, win, box)
                        .clipToBounds().background(colors.panel).panelInput(vm, win)
                    val inset = if (win?.root == node && !frame.layout.locked) 22.dp else 0.dp
                    val strip = @Composable {
                        QuickBrushWindow(vm, onClose = {}, embedded = true, stripVertical = vertical)
                    }
                    if (vertical) {
                        Column(shell.padding(bottom = inset)) {
                            StudioGrip(vm, drag, node, box, files, Modifier.fillMaxWidth().height(TAB_GRIP.dp))
                            strip()
                        }
                    } else {
                        Row(shell.padding(end = inset)) {
                            StudioGrip(vm, drag, node, box, files, Modifier.fillMaxHeight().width(TAB_GRIP.dp))
                            strip()
                        }
                    }
                }
            } else {
                // 同组重排保留标题图层，面板内容只在切换活动标签时移动。
                val members = remember(node.items) { node.items.toSet() }
                val arrival = key("header", members) {
                    StudioTabs(vm, drag, node, placement, files)
                    key(node.items) { Modifier.studioTabArrival(node) }
                }
                if (node.active != DockItem.CANVAS) key("panel", node.active) {
                    val body = box.copy(y = box.y + HANDLE_HEIGHT, h = (box.h - HANDLE_HEIGHT).coerceAtLeast(0f))
                    Box(
                        Modifier.studioAt(frame, body, z).followDrag(frame, node, win, body)
                            .clipToBounds().background(colors.panel).panelInput(vm, win).then(arrival),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        val density = LocalDensity.current
                        // The existing editors have minimum working widths and a fixed wheel diameter.
                        val minWidth = when (node.active) {
                            DockItem.TIMELINE -> 420f
                            DockItem.BRUSH -> 320f
                            DockItem.QUICK_LAYER -> 160f
                            DockItem.QUICK_COLOR -> 220f
                            DockItem.QUICK_OKLCH -> 260f
                            DockItem.QUICK_ACTION, DockItem.QUICK_BRUSH -> 150f
                            else -> 300f
                        }
                        val minHeight = when (node.active) {
                            DockItem.TIMELINE -> 200f
                            DockItem.COLOR -> 480f
                            DockItem.QUICK_COLOR -> 300f
                            DockItem.QUICK_OKLCH, DockItem.MIXING -> 355f
                            DockItem.QUICK_ACTION, DockItem.QUICK_BRUSH -> 66f
                            else -> 240f
                        }
                        val scale = minOf(body.w / minWidth, body.h / minHeight, 1f).coerceAtLeast(.5f)
                        CompositionLocalProvider(
                            LocalDensity provides Density(density.density * scale, density.fontScale),
                        ) {
                            content(node.active, false, 1)
                        }
                    }
                }
            }
            is Split -> error("Split is not a visible leaf")
        }
    }

    geometry.dividers.forEach { divider ->
        val area = divider.grip
        val window = divider.window
        val hit = if (divider.split.across) area.copy(x = area.x - 3, w = area.w + 6)
        else area.copy(y = area.y - 3, h = area.h + 6)
        Box(
            with(drag) {
                Modifier.studioAt(frame, hit, frame.level(window) + .2f)
                    .followDrag(frame, divider.split, window, hit).split(divider)
            }.panelInput(vm, null),
            contentAlignment = Alignment.Center,
        ) {
            val thickness = if (divider.split.across) Modifier.width(GUTTER.dp).fillMaxHeight()
            else Modifier.height(GUTTER.dp).fillMaxWidth()
            Box(thickness.background(colors.bg), contentAlignment = Alignment.Center) {
                if (frame.layout.locked) return@Box
                val grip = if (divider.split.across) Modifier.size(2.dp, 32.dp) else Modifier.size(32.dp, 2.dp)
                Box(grip.background(colors.subText.copy(alpha = .4f)))
            }
        }
    }
    if (!frame.layout.locked) {
        geometry.floating.forEach { (node, box, win) ->
            val handle = DockRect(box.x + box.w - 22, box.y + box.h - 22, 22f, 22f)
            Box(
                with(drag) {
                    Modifier.studioAt(frame, handle, frame.level(win) + .3f)
                        .followDrag(frame, node, win, handle).resize(checkNotNull(win), box)
                },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.OpenInFull, stringResource(R.string.studio_resize),
                    Modifier.size(12.dp), tint = colors.subText.copy(alpha = .65f),
                )
            }
        }
    }
    // Shortcut palettes never enter the dock tree, even when a layout is saved while the key is down.
    frame.paletteBounds?.let { bounds ->
        val shape = PaintCornerShape(RevoTheme.corners.panel)
        Box(
            Modifier.studioAt(frame, bounds, 25f).shadow(5.dp, shape, clip = true)
                .background(colors.panel).panelInput(vm, null),
        ) {
            QuickColorWindow(
                vm = vm,
                embedded = true,
                onClose = { vm.workspaceWindows = vm.workspaceWindows.dismissTemporaryColor() },
            )
        }
    }
    drag.Overlay()
}

@Composable
private fun StudioTabs(
    vm: PaintViewModel,
    drag: StudioDrag,
    tabs: Tabs,
    placement: Placement,
    files: LayoutFiles,
) {
    val frame = drag.frame
    val colors = RevoTheme.colors
    val rect = placement.bounds
    val header = rect.copy(h = minOf(rect.h, HANDLE_HEIGHT))
    Row(
        Modifier.studioAt(frame, header, frame.level(placement.window))
            .followDrag(frame, tabs, placement.window, header).clipToBounds()
            .background(colors.panelHi).panelInput(vm, placement.window),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StudioGrip(vm, drag, tabs, rect, files, Modifier.size(TAB_GRIP.dp))
        RevoSelectionTrack(
            selectedKey = tabs.active,
            modifier = Modifier.weight(1f).fillMaxHeight(),
            color = colors.accent,
            cornerRadius = 1.dp,
            durationMillis = StudioTabPeriod,
        ) {
            RevoFlightHost(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxSize().selectableGroup()) {
                    tabs.items.forEachIndexed { index, item ->
                        key(item) {
                            val title = if (tabs.items.size > 1) {
                                Modifier.flightItem(item, index, durationMillis = StudioTabPeriod, arcHeight = 6.dp)
                            } else Modifier
                            StudioTab(
                                item, item == tabs.active,
                                modifier = with(drag) { Modifier.weight(1f).fillMaxHeight().move(item.single(), rect) },
                                title = title,
                                underline = Modifier.selectionTarget(item),
                                onSelect = { vm.setStudioWorkspace(frame.layout.focus(item)) },
                            )
                        }
                    }
                }
            }
        }
        if (!frame.layout.locked && tabs.active != DockItem.CANVAS) {
            RevoIconButton(
                description = stringResource(R.string.studio_hide),
                onClick = { vm.setStudioWorkspace(frame.layout.hide(tabs.active)) },
                size = TAB_CLOSE.dp, iconSize = 14.dp,
            ) { tint, size -> Icon(painterResource(R.drawable.ic_x), null, Modifier.size(size), tint) }
        } else Spacer(Modifier.width(TAB_CLOSE.dp))
    }
}

/** 只让文字跨槽移动，拖动手柄和读屏焦点始终使用落下后的标签位置。 */
@Composable
private fun StudioTab(
    item: DockItem,
    selected: Boolean,
    modifier: Modifier,
    title: Modifier,
    underline: Modifier,
    onSelect: () -> Unit,
) {
    val colors = RevoTheme.colors
    val tint by animateColorAsState(
        if (selected) colors.accent else colors.subText, RevoTheme.motion.effects(), label = "studioTabTitle",
    )
    Box(
        modifier.selectable(
            selected = selected,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Tab,
            onClick = onSelect,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            studioTitle(item), modifier = title, fontSize = 12.sp, color = tint,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.align(Alignment.BottomCenter).then(underline).size(width = 28.dp, height = 2.dp))
    }
}
