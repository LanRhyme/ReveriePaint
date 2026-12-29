// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isFinite
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.document.LayerAlpha
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

/**
 * Computes window position & TransformOrigin for a popup anchored at `(anchorWinX, anchorWinY)`
 * while compensating for outer shadow padding so the visible card hugs the anchor.
 */
fun paintingAnchoredCardLayout(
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

private val ShadowPadH = 12.dp
private val ShadowPadV = 14.dp

/** The Android host supplies its optional haze modifier after the common shadow and clip. */
@Composable
fun PaintingAnchoredCard(
    state: PaintingAnchorPopupState,
    expanded: Boolean,
    modifier: Modifier,
    startCorner: Dp,
    targetCorner: Dp,
    dark: Boolean,
    background: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val shape = RevoSmoothCornerShape(lerp(startCorner, targetCorner, state.progress.value.coerceIn(0f, 1f)))
    Box(Modifier.padding(horizontal = ShadowPadH, vertical = ShadowPadV)) {
        Box(
            modifier.graphicsLayer {
                alpha = state.surfaceAlpha(expanded)
                scaleX = state.currentScaleX()
                scaleY = state.currentScaleY()
                transformOrigin = state.resolvedOrigin
            }.shadow(
                12.dp, shape, clip = false,
                spotColor = Color.Black.copy(alpha = if (dark) .36f else .14f),
                ambientColor = Color.Black.copy(alpha = if (dark) .16f else .06f),
            ).clip(shape).then(background).glassBorder(shape),
        ) {
            Box(
                Modifier.graphicsLayer {
                    alpha = state.contentAlpha(expanded)
                    translationY = state.contentSlideYPx(density)
                },
                content = content,
            )
        }
    }
}

@Composable
fun PaintingLayerHitPopup(
    anchor: Offset?,
    count: Int,
    visible: Boolean,
    onDismiss: () -> Unit,
    rows: @Composable () -> Unit,
) {
    val expanded = visible && count > 0
    val state = rememberPaintingAnchorPopupState(expanded)
    LaunchedEffect(visible, count == 0) {
        if (visible && count == 0) onDismiss()
    }
    if (!state.mounted) return

    val density = LocalDensity.current
    val provider = remember(state, anchor, density) {
        val point = anchor?.takeIf { it.isFinite }?.round()
        val margin = with(density) { 16.dp.roundToPx() }
        val gap = with(density) { 24.dp.roundToPx() }
        val shadowX = with(density) { ShadowPadH.roundToPx() }
        val shadowY = with(density) { ShadowPadV.roundToPx() }
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
            ): IntOffset {
                val (position, origin, below) = paintingAnchoredCardLayout(
                    point?.x, point?.y, false, gap, margin, shadowX, shadowY, windowSize, popupContentSize,
                )
                state.markPositioned(origin, below)
                return position
            }
        }
    }
    Popup(provider, onDismiss, PopupProperties(focusable = true)) {
        val colors = RevoTheme.colors
        val corners = RevoTheme.corners
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        PaintingAnchoredCard(
            state, expanded,
            Modifier.width(240.dp).onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) {
                    onDismiss()
                    true
                } else false
            }.focusRequester(focus).focusable(),
            corners.sm, corners.lg, colors.panel.luminance() < .5f,
            Modifier.background(colors.panel.copy(alpha = .96f)),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 10.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            stringResource(Res.string.layer_select_popup_title), fontSize = 12.sp,
                            fontWeight = FontWeight.Bold, color = colors.subText,
                        )
                        Text(
                            count.toString(), Modifier.clip(RevoSmoothCornerShape(corners.sm))
                                .background(colors.panelHi).padding(horizontal = 6.dp, vertical = 1.dp),
                            fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.accent,
                        )
                    }
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(Res.drawable.ic_x), stringResource(Res.string.common_close),
                            Modifier.size(14.dp), tint = colors.subText,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) { rows() }
            }
        }
    }
}

@Composable
fun PaintingLayerHitRow(
    name: String, preview: ImageBitmap?, selected: Boolean, clipped: Boolean, locked: Boolean, onClick: () -> Unit,
) {
    val colors = RevoTheme.colors
    val corners = RevoTheme.corners
    val row = RevoSmoothCornerShape(corners.sm)
    val thumbnail = RevoSmoothCornerShape(5.dp * corners.scale)
    Row(
        Modifier.fillMaxWidth().height(42.dp).clip(row)
            .background(if (selected) colors.accent.copy(alpha = .16f) else Color.Transparent)
            .then(if (selected) Modifier.border(1.dp, colors.accent.copy(alpha = .4f), row) else Modifier)
            .selectable(selected, onClick = onClick).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(
                Modifier.size(3.dp, 18.dp).clip(RevoSmoothCornerShape(1.5.dp * corners.scale))
                    .background(colors.accent),
            )
            Spacer(Modifier.width(6.dp))
        }
        Box(
            Modifier.size(30.dp).clip(thumbnail).border(.5.dp, colors.hairline, thumbnail),
            contentAlignment = Alignment.Center,
        ) {
            LayerPreviewGrid(Modifier.fillMaxSize())
            if (preview != null) Image(preview, name, Modifier.fillMaxSize())
            else Icon(painterResource(Res.drawable.ic_layers), null, Modifier.size(16.dp), tint = colors.subText)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            name, Modifier.weight(1f), fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.text else colors.subText, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (clipped) {
            Spacer(Modifier.width(4.dp))
            Icon(painterResource(Res.drawable.ic_clip), null, Modifier.size(12.dp), tint = colors.accent)
        }
        if (locked) {
            Spacer(Modifier.width(4.dp))
            Icon(
                painterResource(Res.drawable.ic_lock), stringResource(Res.string.layer_locked),
                Modifier.size(13.dp), tint = colors.subText,
            )
        }
    }
}

@Composable
internal fun StudioLayerHitPopup(state: StudioState, edit: (LayerEdit) -> Unit) {
    val picker = state.layerHit
    val document = state.document
    val hits = remember(document.layers, picker.indices) {
        picker.indices.filter { it in document.layers.indices }
    }
    PaintingLayerHitPopup(picker.anchor, hits.size, picker.visible, picker::dismiss) {
        hits.forEach { index ->
            val layer = document.layers[index]
            PaintingLayerHitRow(
                layer.name.ifBlank { stringResource(Res.string.layer_name) + " " + (index + 1) },
                layer.preview, document.active == index, layer.node.alpha == LayerAlpha.Clip, layer.locked,
            ) {
                if (picker.visible) {
                    picker.dismiss()
                    edit(LayerEdit.Select(index))
                }
            }
        }
    }
}
