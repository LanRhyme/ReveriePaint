/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.layers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.reverie.paint.R
import com.reverie.paint.core.PaintViewModel
import com.reverie.paint.core.thumbFor
import com.reverie.paint.model.UiAnimationSpeed
import com.reverie.paint.ui.theme.Morandi
import com.reverie.paint.ui.theme.Motion
import com.reverie.paint.ui.theme.glassBorder

/**
 * Lightweight floating bubble panel displaying layers present under the touch point.
 */
@Composable
fun LayerHitPopup(
    vm: PaintViewModel,
    hitIndices: List<Int>,
    anchor: Offset?,
    onDismiss: () -> Unit,
    onSelectLayer: (Int) -> Unit,
    visible: Boolean = true,
) {
    val layers = remember(vm.layers, hitIndices) {
        hitIndices.mapNotNull { idx -> vm.layers.find { it.index == idx } }
    }

    val visibleState = remember { MutableTransitionState(false) }
    val showPopup = visible && layers.isNotEmpty()
    LaunchedEffect(showPopup) {
        visibleState.targetState = showPopup
    }
    LaunchedEffect(visible, layers.isEmpty()) {
        if (visible && layers.isEmpty()) {
            onDismiss()
        }
    }
    if (!visibleState.currentState && !visibleState.targetState) {
        return
    }

    val density = LocalDensity.current
    val windowInfo = LocalWindowInfo.current
    val screenWidthPx = windowInfo.containerSize.width
    val screenHeightPx = windowInfo.containerSize.height

    val isDark = Morandi.panel.luminance() < 0.5f
    val popupShape = RoundedCornerShape(16.dp)
    val popupWidth = 240.dp
    val popupWidthPx = with(density) { popupWidth.roundToPx() }
    val marginPx = with(density) { 16.dp.roundToPx() }
    val gap24Px = with(density) { 24.dp.roundToPx() }
    val shadowPadHPx = with(density) { 12.dp.roundToPx() }
    val shadowPadVPx = with(density) { 14.dp.roundToPx() }

    // Estimate popup height based on item count
    val estimatedHeightDp = 44.dp + (layers.size.coerceAtMost(6) * 44).dp
    val estimatedHeightPx = with(density) { estimatedHeightDp.roundToPx() }

    val (popupOffset, origin) = remember(
        anchor,
        screenWidthPx,
        screenHeightPx,
        popupWidthPx,
        estimatedHeightPx,
        shadowPadHPx,
        shadowPadVPx,
    ) {
        if (anchor != null) {
            val anchorX = anchor.x.toInt()
            val anchorY = anchor.y.toInt()

            val targetX = (anchorX - popupWidthPx / 2).coerceIn(
                marginPx,
                (screenWidthPx - popupWidthPx - marginPx).coerceAtLeast(marginPx),
            )

            // Prefer placing slightly above touch point, fallback to below, else clamp
            val (targetY, originY) = when {
                anchorY - estimatedHeightPx - gap24Px >= marginPx -> {
                    (anchorY - estimatedHeightPx - gap24Px) to 1f
                }
                anchorY + gap24Px + estimatedHeightPx <= screenHeightPx - marginPx -> {
                    (anchorY + gap24Px) to 0f
                }
                else -> {
                    (anchorY - estimatedHeightPx / 2).coerceIn(
                        marginPx,
                        (screenHeightPx - estimatedHeightPx - marginPx).coerceAtLeast(marginPx),
                    ) to 0.5f
                }
            }
            val pivotX = ((anchorX - targetX).toFloat() / popupWidthPx.coerceAtLeast(1).toFloat())
                .coerceIn(0.1f, 0.9f)

            IntOffset(
                (targetX - shadowPadHPx).coerceAtLeast(0),
                (targetY - shadowPadVPx).coerceAtLeast(0),
            ) to TransformOrigin(pivotX, originY)
        } else {
            val targetX = ((screenWidthPx - popupWidthPx) / 2).coerceAtLeast(marginPx)
            val targetY = ((screenHeightPx - estimatedHeightPx) / 2).coerceAtLeast(marginPx)
            IntOffset(
                (targetX - shadowPadHPx).coerceAtLeast(0),
                (targetY - shadowPadVPx).coerceAtLeast(0),
            ) to TransformOrigin.Center
        }
    }

    Popup(
        offset = popupOffset,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnClickOutside = true,
            dismissOnBackPress = true,
        ),
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = Motion.popupEnterTransition(origin),
            exit = Motion.popupExitTransition(origin),
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 14.dp)
                    .shadow(
                        elevation = 12.dp,
                        shape = popupShape,
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.36f else 0.14f),
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.16f else 0.06f),
                        clip = false,
                    )
                    .clip(popupShape)
                    .background(Morandi.panel.copy(alpha = 0.96f))
                    .glassBorder(popupShape)
                    .width(popupWidth)
                    .padding(vertical = 8.dp, horizontal = 10.dp),
            ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header: Title and count badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.layer_select_popup_title),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Morandi.subText,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Morandi.panelHi)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${layers.size}",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = Morandi.accent,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_x),
                            contentDescription = stringResource(R.string.common_close),
                            tint = Morandi.subText,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                // Scrollable layer items
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    layers.forEach { layer ->
                        val isSelected = layer.index == vm.currentLayerIndex
                        val rowBg = if (isSelected) {
                            Morandi.accent.copy(alpha = 0.16f)
                        } else {
                            Color.Transparent
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(rowBg)
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            BorderStroke(1.dp, Morandi.accent.copy(alpha = 0.4f)),
                                            RoundedCornerShape(8.dp),
                                        )
                                    } else Modifier
                                )
                                .clickable {
                                    onSelectLayer(layer.index)
                                }
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Left accent indicator for current active layer
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 3.dp, height = 18.dp)
                                        .clip(RoundedCornerShape(1.5.dp))
                                        .background(Morandi.accent),
                                )
                                Spacer(Modifier.width(6.dp))
                            }

                            // Layer Thumbnail
                            Box(
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .border(
                                        BorderStroke(0.5.dp, Morandi.hairline),
                                        RoundedCornerShape(5.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                LightCheckerboard(Modifier.fillMaxSize())
                                val thumb = vm.thumbFor(layer.index, layer.name)
                                if (thumb != null && !thumb.isRecycled) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = layer.name,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_layers),
                                        contentDescription = null,
                                        tint = Morandi.subText,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }

                            Spacer(Modifier.width(8.dp))

                            // Layer Name
                            Text(
                                text = layerDisplayName(layer.name),
                                fontSize = 12.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) Morandi.text else Morandi.subText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )

                            // Clipped icon
                            if (layer.clipped) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    painter = painterResource(R.drawable.ic_clip),
                                    contentDescription = null,
                                    tint = Morandi.accent,
                                    modifier = Modifier.size(12.dp),
                                )
                            }

                            // Locked Icon
                            if (layer.locked) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    painter = painterResource(R.drawable.ic_lock),
                                    contentDescription = stringResource(R.string.layer_locked),
                                    tint = Morandi.subText,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
