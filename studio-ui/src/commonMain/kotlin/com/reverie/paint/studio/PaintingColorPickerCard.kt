// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTextButton
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.glassBorder

@Composable
fun PaintingLayerFillColor(color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    PaintingLayerColorRow(
        color, stringResource(Res.string.layer_fill_color), stringResource(Res.string.layer_fill_change),
        enabled, onClick,
    )
}

@Composable
fun PaintingLayerBackgroundColor(
    color: Color, enabled: Boolean = true, editable: Boolean = enabled, onClick: () -> Unit,
) {
    PaintingLayerColorRow(color, stringResource(Res.string.layer_bg_color), color.paletteHex(), enabled, onClick) {
        // Android keeps this action clickable so a guest can see why the host owns the background.
        val colors = RevoTheme.colors
        Text(
            stringResource(Res.string.layer_bg_pick_color), color = if (editable) colors.accent else colors.subText,
            fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 88.dp),
        )
    }
}

@Composable
internal fun PaintingLayerColorRow(
    color: Color, title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit,
    action: @Composable () -> Unit = {},
) {
    val colors = RevoTheme.colors
    val swatch = RevoSmoothCornerShape(RevoTheme.corners.sm)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RevoSmoothCornerShape(RevoTheme.corners.md)).background(colors.panelHi)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(24.dp).clip(swatch).background(color).border(.75.dp, colors.hairline, swatch))
        Column(Modifier.weight(1f)) {
            Text(
                title, color = colors.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
            Text(subtitle, color = colors.subText, fontSize = 11.sp)
        }
        action()
        Icon(
            painterResource(Res.drawable.ic_chevron), null, Modifier.size(14.dp),
            tint = if (enabled) colors.icon else colors.subText.copy(alpha = .45f),
        )
    }
}

/** Hosts provide dialog placement, the local selection and the actions available on each color page. */
@Composable
fun PaintingColorPickerCard(
    title: String,
    original: Color,
    current: Color,
    activeTab: Int,
    onOriginal: () -> Unit,
    onHex: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    tabs: @Composable () -> Unit,
    onReset: (() -> Unit)? = null,
    resetLabel: String = "",
    page: @Composable (Int) -> Unit,
) {
    val colors = RevoTheme.colors
    val motion = RevoTheme.motion
    val card = RevoSmoothCornerShape(RevoTheme.corners.dialog)
    val chip = RevoSmoothCornerShape(RevoTheme.corners.sm)
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val bodyMaxHeight = (maxHeight - 170.dp).coerceIn(180.dp, 420.dp)
        val popupWidth = minOf(292.dp, (maxWidth - 24.dp).coerceAtLeast(220.dp))
        Column(
            Modifier.width(popupWidth)
                .clickable(interactionSource = null, indication = null) {}
                .clip(card).background(colors.panel).glassBorder(card).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    title, Modifier.weight(1f), color = colors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Row(Modifier.size(34.dp, 22.dp).clip(chip).border(1.dp, colors.hairline, chip)) {
                    Box(Modifier.weight(1f).fillMaxHeight().background(original).clickable(onClick = onOriginal))
                    Box(Modifier.weight(1f).fillMaxHeight().background(current))
                }
                Text(
                    current.paletteHex(), color = colors.text, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(chip).background(colors.panelHi).clickable(onClick = onHex)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
                Box(
                    Modifier.size(26.dp).clip(CircleShape).background(colors.panelHi).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Close, stringResource(Res.string.common_close),
                        Modifier.size(16.dp), tint = colors.subText,
                    )
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = bodyMaxHeight)) {
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = {
                        (fadeIn(motion.exitTween(110)) togetherWith
                            fadeOut(motion.exitTween(70))) using SizeTransform(clip = false)
                    },
                    label = "ColorPickerTab",
                ) { page(it) }
            }
            tabs()
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onReset != null) {
                    RevoTextButton(onClick = { onReset(); onDismiss() }, contentColor = colors.subText) {
                        Text(resetLabel, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                RevoTextButton(onClick = onDismiss, contentColor = colors.subText) {
                    Text(stringResource(Res.string.common_cancel), fontSize = 12.sp)
                }
                RevoTextButton(onClick = { onConfirm(); onDismiss() }, primary = true) {
                    Text(stringResource(Res.string.common_confirm), fontSize = 12.sp)
                }
            }
        }
    }
}
