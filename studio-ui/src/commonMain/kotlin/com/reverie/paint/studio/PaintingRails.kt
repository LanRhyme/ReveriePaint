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
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Bars use the same workspace-dp model as the layout previews. Keep canvas density unchanged. */
@Composable
internal fun PaintingRails(
    state: StudioState,
    labels: Map<DockItem, String>,
    content: @Composable (DockItem, RailFlow) -> Unit,
) {
    val style = state.style
    val display = state.appearance.panels
    val floating = style.mode == WorkspaceMode.FLOATING
    val colors = RevoTheme.colors
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bars = remember(style, maxWidth, maxHeight, display.sliderHeight) {
            paintingBars(
                style.mode, style.floating, style.leftHand, maxWidth.value, maxHeight.value,
                buttons = 5 + style.mode.topBarActions(style.floating).size, sliderLength = display.sliderHeight,
            )
        }
        for ((item, rect) in bars) key(item) {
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
            Box(
                Modifier.dockAt(rect, 1f).shadow(if (floating) 5.dp else 0.dp, shape)
                    .clip(shape).background(colors.panel.copy(alpha = display.mainOpacity)).blockPainting(),
            ) {
                CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale)) {
                    content(item, RailFlow(vertical, 1))
                }
            }
        }
        state.overlay?.let { panel ->
            key(panel) {
                val popup = when (panel) {
                    DockItem.COLOR -> PaintingPopup.Color
                    DockItem.LAYERS -> PaintingPopup.Layers
                    DockItem.BRUSH -> PaintingPopup.Brush
                    else -> null
                }
                if (popup != null) {
                    val (anchor, padding) = popup.placement(style.floating.takeIf { floating }, style.leftHand)
                    val shape = RevoSmoothCornerShape(RevoTheme.corners.panel)
                    val size = when (popup) {
                        PaintingPopup.Brush -> Modifier.fillMaxHeight(.75f)
                        PaintingPopup.Layers -> Modifier.heightIn(max = maxHeight * .75f)
                        PaintingPopup.Color -> Modifier.heightIn(max = 480.dp)
                    }
                    // Outside input dismisses the popup without leaving a stroke on the underlying canvas.
                    Box(
                        Modifier.fillMaxSize().zIndex(1f).clickable(
                            interactionSource = remember { MutableInteractionSource() }, indication = null,
                        ) { state.showPanel(panel, false) },
                    )
                    Box(
                        Modifier.align(anchor).zIndex(2f).then(padding).width(popup.width).then(size)
                            .clip(shape).background(colors.panel.copy(alpha = display.floatingOpacity)).blockPainting(),
                    ) {
                        content(panel, RailFlow(vertical = false, lanes = 1))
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
                            .shadow(8.dp, shape).clip(shape)
                            .background(colors.panel.copy(alpha = display.floatingOpacity)).blockPainting(),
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

// Join hit testing even on panel padding, without consuming child gestures.
private fun Modifier.blockPainting() = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
}
