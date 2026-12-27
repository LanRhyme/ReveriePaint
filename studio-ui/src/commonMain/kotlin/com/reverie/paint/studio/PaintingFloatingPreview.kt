// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.FloatingUiConfig
import com.reverie.paint.model.PanelAlignment
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.PanelPosition
import com.reverie.paint.model.workspace.FloatingRailSlots
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*
import kotlin.math.roundToInt

internal enum class FloatingPanel(val title: StringResource, val icon: DrawableResource) {
    TOPBAR(Res.string.panel_dock_topbar, Res.drawable.ic_canvas_tab),
    TOOLRAIL(Res.string.panel_dock_toolrail, Res.drawable.ic_brush),
    SLIDERRAIL(Res.string.panel_dock_sliderrail, Res.drawable.ic_eye),
}

internal fun FloatingUiConfig.place(panel: FloatingPanel, target: PanelPosition): FloatingUiConfig {
    val moved = when (panel) {
        FloatingPanel.TOPBAR -> copy(topBarPosition = target)
        FloatingPanel.TOOLRAIL -> copy(toolRailPosition = target)
        FloatingPanel.SLIDERRAIL -> copy(sliderRailPosition = target)
    }
    return moved.copy(panelOrder = panelOrder.filterNot { it == panel.name } + panel.name)
}

private val targets = PanelEdge.entries.flatMap { edge -> PanelAlignment.entries.map { PanelPosition(edge, it) } }

@Composable
private fun PanelPosition.description(): String {
    val side = when (edge) {
        PanelEdge.TOP -> Res.string.style_top
        PanelEdge.BOTTOM -> Res.string.style_bottom
        PanelEdge.LEFT -> Res.string.style_left
        PanelEdge.RIGHT -> Res.string.style_right
    }
    val end = when (alignment) {
        PanelAlignment.START -> if (edge.isHorizontal) Res.string.style_left else Res.string.style_top
        PanelAlignment.END -> if (edge.isHorizontal) Res.string.style_right else Res.string.style_bottom
        PanelAlignment.CENTER -> Res.string.style_middle
    }
    return stringResource(side) + " · " + stringResource(end)
}

@Composable
internal fun FloatingPreview(
    config: FloatingUiConfig,
    canvas: Color,
    active: FloatingPanel,
    select: (FloatingPanel) -> Unit,
    update: (FloatingUiConfig) -> Unit,
    modifier: Modifier,
) {
    val colors = RevoTheme.colors
    val corners = RevoTheme.corners
    val motion = RevoTheme.motion
    val card = RevoSmoothCornerShape(corners.card)
    val body = RevoSmoothCornerShape(corners.md)
    val slotShape = RevoSmoothCornerShape(corners.sm)
    val slots = remember(config) { FloatingRailSlots(config) }
    val bounds = remember { mutableMapOf<PanelPosition, Rect>() }
    var hover by remember { mutableStateOf<PanelPosition?>(null) }
    val place by rememberUpdatedState { panel: FloatingPanel, target: PanelPosition ->
        update(config.place(panel, target))
    }
    Box(
        modifier.clip(card).background(colors.panelHi.copy(alpha = if (RevoTheme.current.dark) .55f else 1f))
            .glassBorder(card).padding(8.dp),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().clip(body).background(canvas).border(1.dp, colors.hairline, body).padding(6.dp),
        ) {
            Box(Modifier.align(Alignment.TopCenter).size(5.dp).background(colors.subText.copy(.35f), CircleShape))
            Box(
                Modifier.align(Alignment.Center).fillMaxSize(.62f).clip(slotShape)
                    .background(colors.panel.copy(alpha = .35f)).border(1.dp, colors.hairline, slotShape),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        painterResource(Res.drawable.ic_canvas_tab), null,
                        Modifier.size(22.dp), colors.subText.copy(.35f),
                    )
                    Text(
                        stringResource(Res.string.panel_tab_canvas),
                        color = colors.subText.copy(.45f), fontSize = 10.sp,
                    )
                }
            }
            // Keep all twelve tap targets separate even where a vertical and horizontal rail meet.
            val width = minOf(78.dp, ((maxWidth - 96.dp) / 3).coerceAtLeast(1.dp))
            val height = minOf(60.dp, ((maxHeight - 24.dp) / 3).coerceAtLeast(1.dp))
            fun position(slot: PanelPosition, layer: Int = 0): Modifier {
                val h = slot.edge.isHorizontal
                val length = if (h) maxWidth - width else maxHeight - height
                val inset = if (h) 44.dp else 8.dp
                val along = when (slot.alignment) {
                    PanelAlignment.START -> inset
                    PanelAlignment.CENTER -> length / 2
                    PanelAlignment.END -> length - inset
                }
                val shift = 6.dp + (if (h) 32.dp else 38.dp) * layer
                val offset = when (slot.edge) {
                    PanelEdge.TOP -> Modifier.absoluteOffset(along, shift)
                    PanelEdge.BOTTOM -> Modifier.absoluteOffset(along, maxHeight - 28.dp - shift)
                    PanelEdge.LEFT -> Modifier.absoluteOffset(shift, along)
                    PanelEdge.RIGHT -> Modifier.absoluteOffset(maxWidth - 34.dp - shift, along)
                }
                return if (h) offset.size(width, 28.dp) else offset.size(34.dp, height)
            }
            for (slot in targets) {
                val hovered = slot == hover
                val occupied = slot in slots.positions.values
                val label = slot.description()
                val fill by animateColorAsState(
                    when {
                        hovered -> colors.accent.copy(.32f)
                        occupied -> colors.accent.copy(.08f)
                        else -> colors.panelHi.copy(.22f)
                    }, motion.colorSpec(),
                )
                val line by animateColorAsState(
                    when {
                        hovered -> colors.accent
                        occupied -> colors.accent.copy(.3f)
                        else -> colors.hairline
                    }, motion.colorSpec(),
                )
                Box(
                    position(slot).onGloballyPositioned { bounds[slot] = it.boundsInRoot() }
                        .semantics { contentDescription = label }
                        .clip(slotShape).background(fill).border(if (hovered) 1.5.dp else 1.dp, line, slotShape)
                        .clickable { place(active, slot) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (!occupied) {
                        val mark = if (slot.edge.isHorizontal) Modifier.size(14.dp, 3.dp)
                        else Modifier.size(3.dp, 14.dp)
                        Box(mark.background(if (hovered) colors.accent else colors.subText.copy(.28f), CircleShape))
                    }
                }
            }
            for (panel in FloatingPanel.entries) {
                val slot = slots.positions.getValue(panel.name)
                FloatingCapsule(
                    panel, slot, active == panel, position(slot, slots.layer(panel.name)),
                    select = { select(panel) },
                    drag = { point -> hover = bounds.entries.firstOrNull { it.value.contains(point) }?.key },
                    finish = { commit ->
                        if (commit) hover?.let { place(panel, it) }
                        hover = null
                    },
                )
            }
        }
    }
}

@Composable
private fun FloatingCapsule(
    panel: FloatingPanel,
    slot: PanelPosition,
    active: Boolean,
    modifier: Modifier,
    select: () -> Unit,
    drag: (Offset) -> Unit,
    finish: (Boolean) -> Unit,
) {
    val colors = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    var center by remember { mutableStateOf(Offset.Zero) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        when { dragging -> 1.06f; active -> 1.02f; else -> 1f },
        RevoTheme.motion.springSpec(dampingRatio = 1f, stiffness = 400f),
    )
    val tint = if (active) colors.onAccent else colors.accent
    val gradient = if (active) listOf(colors.accent, colors.accent.copy(.88f))
    else listOf(colors.panel.copy(.95f), colors.panelHi.copy(.9f))
    val title = stringResource(panel.title)
    Box(
        modifier.onGloballyPositioned { center = it.boundsInRoot().center }
            .absoluteOffset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
            .zIndex(when { dragging -> 100f; active -> 20f; else -> 10f })
            .pointerInput(panel, slot) {
                var origin = Offset.Zero
                fun stop(commit: Boolean) {
                    dragging = false
                    offset = Offset.Zero
                    finish(commit)
                }
                detectDragGestures(
                    onDragStart = { origin = center; dragging = true; select() },
                    onDrag = { change, amount ->
                        change.consume()
                        offset += amount
                        drag(origin + offset)
                    },
                    onDragEnd = { stop(true) }, onDragCancel = { stop(false) },
                )
            }
            .semantics { selected = active }
            .scale(scale).clip(shape).background(Brush.linearGradient(gradient))
            .border(1.dp, if (active) colors.onAccent.copy(.65f) else colors.hairline, shape)
            .clickable(onClick = select).padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        val glyph: @Composable () -> Unit = { Icon(painterResource(panel.icon), title, Modifier.size(12.dp), tint) }
        val label: @Composable () -> Unit = {
            Text(
                title.substringBefore(" "), color = if (active) colors.onAccent else colors.text,
                fontSize = 9.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        if (slot.edge.isHorizontal) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                glyph()
                label()
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                glyph()
                label()
            }
        }
    }
}
