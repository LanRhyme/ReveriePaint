/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.reverie.paint.studio.PaintingAnchoredCard
import com.reverie.paint.studio.paintingAnchoredCardLayout
import com.reverie.paint.studio.PaintingAnchorPopupState
import com.reverie.paint.studio.rememberPaintingAnchorPopupState
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

internal val PaintingPopupShadowPadH: Dp = 12.dp
internal val PaintingPopupShadowPadV: Dp = 14.dp

internal typealias AnchorPopupState = PaintingAnchorPopupState

@Composable
internal fun rememberAnchorPopupState(expanded: Boolean): AnchorPopupState = rememberPaintingAnchorPopupState(expanded)

/**
 * Computes window position & TransformOrigin for a popup anchored at `(anchorWinX, anchorWinY)`
 * while compensating for outer shadow padding so the visible card hugs the anchor.
 */
internal fun computeAnchoredCardLayout(
    anchorWinX: Int?,
    anchorWinY: Int?,
    preferBelow: Boolean,
    gapPx: Int,
    marginPx: Int,
    shadowPadHPx: Int,
    shadowPadVPx: Int,
    windowSize: IntSize,
    popupContentSize: IntSize,
    centerHorizontallyOnAnchor: Boolean = true,
): Triple<IntOffset, TransformOrigin, Boolean> = paintingAnchoredCardLayout(
    anchorWinX, anchorWinY, preferBelow, gapPx, marginPx, shadowPadHPx, shadowPadVPx,
    windowSize, popupContentSize, centerHorizontallyOnAnchor,
)

@Composable
internal fun FlClashPopupCard(
    state: AnchorPopupState,
    expanded: Boolean,
    modifier: Modifier = Modifier,
    targetCornerBase: Dp = 16.dp,
    startCornerBase: Dp = 8.dp,
    backgroundColor: Color = Morandi.panelHi,
    useHaze: Boolean = false,
    hazeState: HazeState? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val targetCorner = Theme.corner(targetCornerBase)
    val background = if (useHaze && hazeState != null) {
        Modifier.background(backgroundColor.copy(alpha = .88f))
            .hazeEffect(state = hazeState, style = Glass.popupStyle(.88f))
    } else {
        Modifier.background(backgroundColor)
    }
    PaintingAnchoredCard(
        state, expanded, modifier, Theme.corner(startCornerBase).coerceAtMost(targetCorner),
        targetCorner, Morandi.panel.luminance() < .5f, background, content,
    )
}
