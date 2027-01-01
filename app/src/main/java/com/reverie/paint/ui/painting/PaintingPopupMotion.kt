/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.lerp
import com.reverie.paint.ui.theme.Glass
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.PaintCornerShape
import com.reverie.paint.ui.theme.Theme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.launch
import top.reverienook.revo.ui.glassBorder

internal val PaintingPopupShadowPadH: Dp = 12.dp
internal val PaintingPopupShadowPadV: Dp = 14.dp

@Stable
internal class AnchorPopupState(initialExpanded: Boolean) {
    var mounted by mutableStateOf(initialExpanded)
    var positioned by mutableStateOf(false)
    var resolvedOrigin by mutableStateOf(TransformOrigin(0.5f, 0f))
    var openBelow by mutableStateOf(true)
    var startScaleX by mutableFloatStateOf(0.45f)
    var startScaleY by mutableFloatStateOf(0.25f)
    val progress = Animatable(if (initialExpanded && !Motion.enabled) 1f else 0f)
    // 已定位的第一帧可能早于 snapTo。关动效时，圆角、缩放与内容必须同时落在终点。
    val expansion: Float get() = if (Motion.enabled) progress.value.coerceIn(0f, 1f) else 1f

    fun markPositioned(
        origin: TransformOrigin,
        isOpenBelow: Boolean,
        anchorScaleX: Float = 0.45f,
        anchorScaleY: Float = 0.25f,
    ) {
        if (resolvedOrigin != origin) resolvedOrigin = origin
        if (openBelow != isOpenBelow) openBelow = isOpenBelow
        if (startScaleX != anchorScaleX) startScaleX = anchorScaleX
        if (startScaleY != anchorScaleY) startScaleY = anchorScaleY
        if (!positioned) positioned = true
    }

    fun surfaceAlpha(expanded: Boolean): Float {
        if (!positioned) return 0f
        if (!Motion.enabled) return if (expanded) 1f else 0f
        return popupOpacity(progress.value, 0f, 0.55f)
    }

    fun contentAlpha(expanded: Boolean): Float {
        if (!positioned) return 0f
        if (!Motion.enabled) return if (expanded) 1f else 0f
        return popupOpacity(progress.value, 0.14f, 0.76f)
    }

    fun currentScaleX(): Float = lerp(startScaleX, 1f, expansion)
    fun currentScaleY(): Float = lerp(startScaleY, 1f, expansion)

    fun contentSlideYPx(density: Density): Float {
        val offsetDp = if (openBelow) -8.dp else 8.dp
        return (1f - expansion) * with(density) { offsetDp.toPx() }
    }
}

// 背景先显现，文字稍后跟上。开合沿同一条路径返回，反向时不会切换透明度公式。
private fun popupOpacity(progress: Float, start: Float, end: Float): Float {
    val t = ((progress - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Composable
internal fun rememberAnchorPopupState(expanded: Boolean): AnchorPopupState {
    val state = remember { AnchorPopupState(expanded) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(expanded, state.positioned, Motion.currentSpeed) {
        if (expanded) state.mounted = true
        if (!state.mounted || (expanded && !state.positioned)) return@LaunchedEffect
        // 让 Animatable 自己接管上一段运动，保留反向时的瞬时速度。
        scope.launch {
            val target = if (expanded) 1f else 0f
            if (Motion.enabled) {
                state.progress.animateTo(target, if (expanded) Motion.popupSpring() else Motion.popupExitSpec())
            } else {
                state.progress.snapTo(target)
            }
            if (!expanded) {
                state.mounted = false
                state.positioned = false
            }
        }
    }

    return state
}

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
    val morphFraction = state.expansion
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
