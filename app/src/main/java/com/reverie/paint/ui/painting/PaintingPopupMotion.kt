/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.reverie.paint.studio.PaintingAnchorPopupState
import com.reverie.paint.studio.rememberPaintingAnchorPopupState
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import top.reverienook.revo.ui.glassBorder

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
): Triple<IntOffset, TransformOrigin, Boolean> {
    val cardW = (popupContentSize.width - shadowPadHPx * 2).coerceAtLeast(1)
    val cardH = (popupContentSize.height - shadowPadVPx * 2).coerceAtLeast(1)
    val maxCardX = (windowSize.width - cardW - marginPx).coerceAtLeast(marginPx)
    val maxCardY = (windowSize.height - cardH - marginPx).coerceAtLeast(marginPx)

    if (anchorWinX == null || anchorWinY == null) {
        val cardX = ((windowSize.width - cardW) / 2).coerceIn(marginPx, maxCardX)
        val cardY = ((windowSize.height - cardH) / 2).coerceIn(marginPx, maxCardY)
        return Triple(
            IntOffset((cardX - shadowPadHPx).coerceAtLeast(0), (cardY - shadowPadVPx).coerceAtLeast(0)),
            TransformOrigin.Center,
            true,
        )
    }

    val cardX = if (centerHorizontallyOnAnchor) {
        (anchorWinX - cardW / 2).coerceIn(marginPx, maxCardX)
    } else {
        val rightSpace = windowSize.width - anchorWinX - marginPx
        val preferred = if (rightSpace >= cardW) anchorWinX else (anchorWinX - cardW)
        preferred.coerceIn(marginPx, maxCardX)
    }

    val spaceBelow = windowSize.height - anchorWinY - marginPx
    val spaceAbove = anchorWinY - marginPx
    val openBelow = if (preferBelow) {
        spaceBelow >= cardH + gapPx || spaceBelow >= spaceAbove
    } else {
        !(spaceAbove >= cardH + gapPx || spaceAbove >= spaceBelow)
    }

    val rawCardY = if (openBelow) anchorWinY + gapPx else anchorWinY - cardH - gapPx
    val cardY = rawCardY.coerceIn(marginPx, maxCardY)

    val pivotX = ((anchorWinX - cardX).toFloat() / cardW.toFloat()).coerceIn(0.08f, 0.92f)
    val pivotY = when {
        cardY != rawCardY -> ((anchorWinY - cardY).toFloat() / cardH.toFloat()).coerceIn(0.08f, 0.92f)
        openBelow -> 0f
        else -> 1f
    }

    return Triple(
        IntOffset((cardX - shadowPadHPx).coerceAtLeast(0), (cardY - shadowPadVPx).coerceAtLeast(0)),
        TransformOrigin(pivotX, pivotY),
        openBelow,
    )
}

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
    val density = LocalDensity.current
    val isDark = Morandi.panel.luminance() < 0.5f
    val targetCorner = Theme.corner(targetCornerBase)
    val startCorner = Theme.corner(startCornerBase).coerceAtMost(targetCorner)
    val morphFraction = state.progress.value.coerceIn(0f, 1f)
    val effectiveShape = PaintCornerShape(lerp(startCorner, targetCorner, morphFraction))

    Box(
        modifier = Modifier.padding(horizontal = PaintingPopupShadowPadH, vertical = PaintingPopupShadowPadV),
    ) {
        Box(
            modifier = modifier
                .graphicsLayer {
                    alpha = state.surfaceAlpha(expanded)
                    scaleX = state.currentScaleX()
                    scaleY = state.currentScaleY()
                    transformOrigin = state.resolvedOrigin
                }
                .shadow(
                    elevation = 12.dp,
                    shape = effectiveShape,
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f),
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.16f else 0.06f),
                    clip = false,
                )
                .clip(effectiveShape)
                .then(
                    if (useHaze && hazeState != null) {
                        Modifier
                            .background(backgroundColor.copy(alpha = 0.88f))
                            .hazeEffect(state = hazeState, style = Glass.popupStyle(0.88f))
                    } else {
                        Modifier.background(backgroundColor)
                    },
                )
                .glassBorder(effectiveShape),
        ) {
            Box(
                modifier = Modifier.graphicsLayer {
                    alpha = state.contentAlpha(expanded)
                    translationY = state.contentSlideYPx(density)
                },
                content = content,
            )
        }
    }
}
