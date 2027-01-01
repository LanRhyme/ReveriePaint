// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.reverie.paint.model.PanelEdge
import com.reverie.paint.model.workspace.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Bars use the same workspace-dp model as the layout previews. Keep canvas density unchanged. */
@Composable
internal fun PaintingRails(
    state: StudioState,
    labels: Map<DockItem, String>,
    content: @Composable (DockItem, RailFlow) -> Unit,
) {
    val tour = state.onboarding
    val style = state.style
    val mode = if (tour.active && style.mode == WorkspaceMode.STUDIO) WorkspaceMode.ATTACHED else style.mode
    // A walkthrough can temporarily use these rails on top of the professional workspace.
    val animate = style.mode != WorkspaceMode.STUDIO && RevoTheme.motion != RevoMotion.Off
    val revealed = !animate || LocalCanvasChromeRevealed.current
    val entrance = rememberPaintingChromeEntrance(revealed)
    if (!revealed) return
    val display = state.appearance.panels
    val floating = style.mode == WorkspaceMode.FLOATING
    val colors = RevoTheme.colors
    val density = LocalDensity.current
    val tracker = rememberPanelEvasion(state)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bars = remember(mode, style, maxWidth, maxHeight, display.sliderHeight) {
            paintingBars(
                mode, style.floating, style.leftHand, maxWidth.value, maxHeight.value,
                buttons = 5 + mode.topBarActions(style.floating).size, sliderLength = display.sliderHeight,
            )
        }
        for ((item, rect) in bars) key(item) {
            // Attached tools and sliders are two parts of Android's single full-height ToolRail.
            val progress = when {
                item == DockItem.TOP -> entrance.topBar
                item == DockItem.SLIDERS && floating -> entrance.sliderRail
                else -> entrance.toolRail
            }
            // An alpha-zero graphics layer still captures pointers during its stagger delay.
            val started by remember(progress) { derivedStateOf { progress.value > 0f } }
            if (!animate || started) {
                val vertical = rect.h > rect.w
                val shape = when {
                    floating -> RoundedCornerShape(50)
                    item == DockItem.TOP && style.leftHand -> RoundedCornerShape(bottomEndPercent = 50)
                    item == DockItem.TOP -> RoundedCornerShape(bottomStartPercent = 50)
                    style.leftHand -> RoundedCornerShape(
                        topStartPercent = 50, bottomStartPercent = if (item == DockItem.TOOLS) 50 else 0,
                    )
                    else -> RoundedCornerShape(
                        topEndPercent = 50, bottomEndPercent = if (item == DockItem.TOOLS) 50 else 0,
                    )
                }
                val scale = (minOf(rect.w, rect.h) / 36f).coerceAtLeast(.1f)
                val edge = when {
                    !floating && item == DockItem.TOP -> PanelEdge.TOP
                    !floating -> if (style.leftHand) PanelEdge.RIGHT else PanelEdge.LEFT
                    item == DockItem.TOP -> style.floating.topBarPosition.edge
                    item == DockItem.TOOLS -> style.floating.toolRailPosition.edge
                    else -> style.floating.sliderRailPosition.edge
                }
                val pivot = if (!floating && item != DockItem.TOP && rect.h > 0f) {
                    TransformOrigin(.5f, ((maxHeight.value + 48f) / 2f - rect.y) / rect.h)
                } else TransformOrigin.Center
                val motion = if (animate) {
                    Modifier.paintingChromeEntrance(progress, edge, ChromeSlideDistance * scale, origin = pivot)
                } else Modifier
                Box(
                    Modifier.dockAt(rect, 0f).tourTarget(tour, item).then(motion)
                        .shadow(if (floating) 5.dp else 0.dp, shape)
                        .clip(shape).background(colors.panel.copy(alpha = display.mainOpacity)).blockPainting(),
                ) {
                    val railDensity = Density(density.density * scale, density.fontScale)
                    CompositionLocalProvider(LocalDensity provides railDensity) {
                        content(item, RailFlow(vertical, 1))
                    }
                }
            }
        }
        if (state.railQuickColorVisible) {
            // Scope the quick window's z-index below pinned panels and the active popup's outside-click target.
            Box(Modifier.fillMaxSize()) {
                QuickColorWindow(state, null, state.quickColorPlacement)
            }
        }
        val panels = when {
            tour.showLayers -> (state.pinnedPanels - DockItem.LAYERS) + DockItem.LAYERS
            else -> state.overlay?.let { state.pinnedPanels + it } ?: state.pinnedPanels
        }
        for (panel in panels) {
            key(panel) {
                val popup = panel.paintingPopup
                if (popup != null) {
                    val (anchor, padding) = popup.placement(style.floating.takeIf { floating }, style.leftHand)
                    val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
                    val size = when (popup) {
                        PaintingPopup.Brush -> Modifier.fillMaxHeight(.75f)
                        PaintingPopup.Layers -> Modifier.heightIn(max = maxHeight * .75f)
                        PaintingPopup.Color -> Modifier.heightIn(max = 480.dp)
                    }
                    // Outside input dismisses the popup without leaving a stroke on the underlying canvas.
                    val pinned = panel in state.pinnedPanels
                    if (!pinned) {
                        Box(
                            Modifier.fillMaxSize().zIndex(1f).clickable(
                                interactionSource = remember { MutableInteractionSource() }, indication = null,
                            ) { state.showPanel(panel, false) },
                        )
                    }
                    val surface = Modifier.tourTarget(tour, panel).clip(shape)
                        .background(colors.panel.copy(alpha = display.floatingOpacity)).blockPainting()
                    if (style.panelPinning) {
                        // At very small sizes keep the grip and both actions reachable ahead of rail insets.
                        val insets = if (maxWidth < 360.dp || maxHeight < 288.dp) Modifier else padding
                        MovablePaintingPanel(
                            state, panel, pinned, anchor,
                            insets.width(popup.width).then(size), surface,
                        ) {
                            content(panel, RailFlow(vertical = false, lanes = 1))
                        }
                    } else {
                        Box(
                            Modifier.align(anchor).zIndex(2f).then(padding).width(popup.width).then(size).then(surface),
                        ) {
                            content(panel, RailFlow(vertical = false, lanes = 1))
                        }
                    }
                } else {
                    val wide = panel == DockItem.TIMELINE
                    val atLeft = if (floating) style.floating.toolRailPosition.edge == PanelEdge.RIGHT else style.leftHand
                    val anchor = when {
                        wide -> Alignment.BottomCenter
                        atLeft -> Alignment.CenterStart
                        else -> Alignment.CenterEnd
                    }
                    val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
                    val size = if (wide) Modifier.fillMaxWidth().height(260.dp) else Modifier.width(324.dp).height(520.dp)
                    Column(
                        Modifier.align(anchor).zIndex(2f).padding(56.dp).then(size)
                            .shadow(8.dp, shape).fadeDuringStroke(state, eligible = !wide).clip(shape)
                            .background(colors.panel.copy(alpha = display.floatingOpacity))
                            .blockPainting(if (wide) null else tracker),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().background(colors.panelHi).padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(labels[panel].orEmpty(), Modifier.weight(1f), color = colors.text, fontSize = 13.sp)
                            ActionIcon(Icons.Rounded.Close, stringResource(Res.string.layout_close)) {
                                state.showPanel(panel, false)
                            }
                        }
                        Box(Modifier.weight(1f)) { content(panel, RailFlow(vertical = false, lanes = 1)) }
                    }
                }
            }
        }
    }
}

// Keep the panel in hit testing. Ignore a second contact there only while the canvas owns a stroke.
@Composable
internal fun Modifier.blockPainting() = blockPainting(null)

@Composable
internal fun Modifier.blockPainting(tracker: StudioPanelEvasion?) = colorDropBarrier().pointerInput(tracker) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (tracker?.active == true) {
                for (i in event.changes.indices) event.changes[i].consume()
            }
        }
    }
}
