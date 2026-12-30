// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.*
import com.reverie.paint.model.workspace.WorkspaceMode
import com.reverie.paint.studio.resources.Res
import com.reverie.paint.studio.resources.ic_x
import top.reverienook.revo.ui.*

data class StudioGuides(
    val config: DrawingGuideConfig = DrawingGuideConfig(),
    val composition: Set<CompositionGuide> = emptySet(),
    val horizon: Float = .5f,
    val linesVisible: Boolean = true,
    // Only the persisted preferences use fractions. All consumers of resolve() see document coordinates.
    val vanishingPoints: List<Point2D> = emptyList(),
) {
    fun resolve(width: Int, height: Int): DrawingGuideConfig {
        if (config.mode != GuideMode.PERSPECTIVE && vanishingPoints.isEmpty()) return config
        val points = vanishingPoints.ifEmpty { listOf(Point2D(.5f, .35f)) }
        return config.copy(perspectiveVanishingPoints = points.map { Point2D(it.x * width, it.y * height) })
    }

    internal fun changed(next: DrawingGuideConfig, width: Int, height: Int): StudioGuides {
        val points = if (width > 0 && height > 0 && next.perspectiveVanishingPoints.isNotEmpty() &&
            (next.mode == GuideMode.PERSPECTIVE || vanishingPoints.isEmpty())
        ) next.perspectiveVanishingPoints.map { Point2D(it.x / width, it.y / height) } else vanishingPoints
        return copy(config = next.copy(perspectiveVanishingPoints = emptyList()), vanishingPoints = points)
    }
}

/** Opening a mode from the keyboard also returns an already open panel to the guide controls. */
fun StudioState.openGuideMode(mode: GuideMode) {
    val width = document.width
    val height = document.height
    val next = guides.resolve(width, height).withMode(mode, width, height)
    guides = guides.changed(next, width, height).copy(linesVisible = true)
    guidePanelRequest++
    guidePanelOpen = true
}

internal fun guidePanelPlacement(style: StudioLayoutStyle): Pair<Alignment, Modifier> {
    if (style.mode == WorkspaceMode.FLOATING) {
        val host = style.floating.toolRailPosition
        return paintingPopupPlacement(host, style.floating.popupInwardMarginDp(host).dp, edgeInset = 24.dp)
    }
    return if (style.leftHand) Alignment.TopStart to Modifier.padding(top = 56.dp, start = 12.dp)
    else Alignment.TopEnd to Modifier.padding(top = 56.dp, end = 12.dp)
}

@Composable
fun StudioGuideOverlay(state: StudioState) {
    val (anchor, insets) = guidePanelPlacement(state.style)
    val motion = RevoTheme.motion
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = state.guidePanelOpen,
            enter = if (motion == RevoMotion.Off) EnterTransition.None else
                fadeIn(motion.enterSpring()) +
                    scaleIn(motion.enterSpring(), initialScale = .92f),
            exit = if (motion == RevoMotion.Off) ExitTransition.None else
                fadeOut(motion.exitTween(150)) + scaleOut(motion.exitTween(150), targetScale = .92f),
            modifier = Modifier.align(anchor).then(insets),
        ) {
            key(state.guidePanelRequest) {
                StudioGuidePanel(state) { state.guidePanelOpen = false }
            }
        }
    }
}

@Composable
internal fun StudioGuidePanel(state: StudioState, dismiss: () -> Unit) {
    val shape = RevoSmoothCornerShape(RevoTheme.corners.lg)
    val width = state.document.width
    val height = state.document.height
    val guides = state.guides
    Box(
        Modifier.width(328.dp).fadeDuringStroke(state, eligible = true, allowStudio = true).clip(shape)
            .background(RevoTheme.colors.panel.copy(alpha = state.appearance.panels.floatingOpacity))
            .glassBorder(shape).blockPainting(state.panelEvasion).padding(14.dp),
    ) {
        PaintingGuideContent(
            guides.resolve(width, height), width, height, guides.linesVisible,
            onGuide = { state.guides = state.guides.changed(it, width, height) },
            onToggleLines = { state.guides = state.guides.copy(linesVisible = !state.guides.linesVisible) },
            onDismiss = dismiss, closeIcon = Res.drawable.ic_x,
        ) {
            PaintingQuickShapeSettings(state.quickShapeOptions, useShift = true) { state.quickShapeOptions = it }
        }
    }
}
