// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting.brush

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.R
import com.reverie.paint.core.BrushPresetInfo
import com.reverie.paint.model.BrushPanelViewMode
import com.reverie.paint.ui.components.CardSelectionBadge
import com.reverie.paint.ui.theme.PaintCornerShape
import top.reverienook.revo.ui.RevoFlightScope
import top.reverienook.revo.ui.RevoIconButton
import top.reverienook.revo.ui.RevoMotion
import top.reverienook.revo.ui.RevoSwap
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.rememberRevoPosition
import top.reverienook.revo.ui.revoBounce
import top.reverienook.revo.ui.revoTraceBorder

/** 五种视图共用选中、批选和笔刷图标。列表和网格仅决定内部排版。 */
@Composable
internal fun BrushPresetCell(
    preset: BrushPresetInfo,
    mode: BrushPanelViewMode,
    isSelected: Boolean,
    favorite: Boolean,
    modified: Boolean,
    batch: Boolean,
    checked: Boolean,
    subtitle: String?,
    stroke: Bitmap?,
    host: RevoFlightScope,
    thumbHost: RevoFlightScope,
    thumbVisible: Boolean,
    onFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    val shape = PaintCornerShape(RevoTheme.corners.sm)
    val active = isSelected && !batch
    val restAlpha = when (mode) {
        BrushPanelViewMode.GRID -> .45f
        BrushPanelViewMode.TWO_COLUMN -> .38f
        else -> .35f
    }
    val background by animateColorAsState(
        when {
            batch && checked -> colors.accent.copy(alpha = .28f)
            active -> Color.Transparent
            else -> colors.panelHi.copy(alpha = restAlpha)
        },
        RevoTheme.motion.effects(120), label = "brushSurface",
    )
    val row = modifier.fillMaxWidth().clip(shape).background(background)
        .semantics { selected = if (batch) checked else active }
    Box(
        if (batch) row.revoTraceBorder(checked, shape, colors.accent.copy(alpha = .65f)) else row,
    ) {
        if (active) {
            val fill = if (mode == BrushPanelViewMode.GRID) .32f else .30f
            BrushSelection(host, preset.id to mode, shape, fill, 1.5.dp)
        }
        val thumb: @Composable (Modifier, Float) -> Unit = { bounds, zoom ->
            val flight = Modifier.brushThumb(thumbHost, preset.id, mode, thumbVisible)
            val badge = modified && !(mode == BrushPanelViewMode.GRID && batch)
            BrushThumbnail(preset, badge, zoom, flight.then(bounds))
        }
        when (mode) {
            BrushPanelViewMode.GRID -> GridBrush(preset, thumb, active, batch, checked)
            BrushPanelViewMode.TWO_COLUMN -> CompactBrush(
                preset, thumb, active, favorite, batch, checked, stroke, host,
            )
            else -> ListBrush(
                preset, mode, thumb, active, modified, favorite, batch, checked, subtitle, stroke, host, onFavorite,
            )
        }
    }
}

@Composable
private fun BrushThumbnail(preset: BrushPresetInfo, modified: Boolean, scale: Float, modifier: Modifier) {
    val image = rememberPresetThumb(preset)
    val zoom by rememberRevoPosition(scale, tracking = false, durationMillis = 205, label = "brushThumbnail")
    val shape = PaintCornerShape(RevoTheme.corners.xs)
    Box(modifier, contentAlignment = Alignment.Center) {
        if (image != null) {
            Image(
                image.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom }.clip(shape),
            )
        } else {
            Box(Modifier.fillMaxSize().background(RevoTheme.colors.panel.copy(alpha = .5f), shape))
        }
        if (modified) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(2.dp).size(5.dp)
                    .background(RevoTheme.colors.accent, CircleShape),
            )
        }
    }
}

@Composable
private fun GridBrush(
    preset: BrushPresetInfo,
    thumb: @Composable (Modifier, Float) -> Unit,
    active: Boolean,
    batch: Boolean,
    checked: Boolean,
) {
    val colors = RevoTheme.colors
    val tint by animateColorAsState(
        when {
            active -> colors.accent
            batch && checked -> colors.text
            else -> colors.subText
        }, RevoTheme.motion.effects(), label = "gridBrushName",
    )
    Column(Modifier.fillMaxWidth().padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(PaintCornerShape(RevoTheme.corners.xs))
                .background(colors.panel.copy(alpha = .5f)),
        ) {
            thumb(Modifier.fillMaxSize(), if (active) 1.04f else 1f)
            CardSelectionBadge(
                batch, checked, colors.accent, colors.onAccent, Modifier.align(Alignment.TopStart).padding(3.dp),
                size = 16.dp,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            preset.name, color = tint, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 1.dp),
            fontWeight = if (active || batch && checked) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RowScope.BatchMark(batch: Boolean, checked: Boolean, size: Dp, gap: Dp) {
    BrushInlineReveal(batch) {
        CardSelectionBadge(
            true, checked, RevoTheme.colors.accent, RevoTheme.colors.onAccent, Modifier.padding(end = gap), size,
        )
    }
}

@Composable
internal fun RowScope.BrushInlineReveal(visible: Boolean, content: @Composable () -> Unit) {
    val motion = RevoTheme.motion
    AnimatedVisibility(
        visible,
        enter = if (motion == RevoMotion.Off) EnterTransition.None else {
            expandHorizontally(motion.spatial(215), expandFrom = Alignment.Start) + fadeIn(motion.effects(115))
        },
        exit = if (motion == RevoMotion.Off) ExitTransition.None else {
            shrinkHorizontally(motion.spatial(195), shrinkTowards = Alignment.Start) + fadeOut(motion.effects(95))
        },
    ) {
        if (motion != RevoMotion.Off || visible) content()
    }
}

@Composable
private fun StrokePreviewStrip(image: Bitmap?, tint: Color, modifier: Modifier) {
    val colors = RevoTheme.colors
    val ink by animateColorAsState(tint, RevoTheme.motion.effects(120), label = "strokePreviewInk")
    Box(
        modifier.fillMaxWidth().clip(PaintCornerShape(RevoTheme.corners.xs))
            .background(colors.panel.copy(alpha = .16f)),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(
                image.asImageBitmap(), contentDescription = null,
                contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(ink),
                modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp, vertical = 1.dp),
            )
        } else {
            Box(Modifier.fillMaxWidth(.55f).height(2.dp).background(colors.subText.copy(alpha = .14f), CircleShape))
        }
    }
}

@Composable
private fun CompactBrush(
    preset: BrushPresetInfo,
    thumb: @Composable (Modifier, Float) -> Unit,
    active: Boolean,
    favorite: Boolean,
    batch: Boolean,
    checked: Boolean,
    stroke: Bitmap?,
    host: RevoFlightScope,
) {
    val colors = RevoTheme.colors
    val ink = if (active) colors.accent else colors.text
    Column(
        Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            BatchMark(batch, checked, 14.dp, 4.dp)
            thumb(Modifier.size(20.dp), 1f)
            Spacer(Modifier.width(5.dp))
            Text(
                preset.name, color = ink, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1f),
            )
            if (favorite && !batch) {
                Spacer(Modifier.width(3.dp))
                Icon(painterResource(R.drawable.ic_star_filled), null, Modifier.size(10.dp), tint = colors.accent)
            }
        }
        val strip = Modifier.brushStroke(host, preset.id, BrushPanelViewMode.TWO_COLUMN)
        StrokePreviewStrip(stroke, ink, strip.weight(1f))
    }
}

/** 星标始终只有一个触摸目标。切换图案时读屏描述直接更新。 */
@Composable
private fun FavoriteButton(favorite: Boolean, compact: Boolean, onFavorite: () -> Unit) {
    val colors = RevoTheme.colors
    RevoIconButton(
        description = stringResource(if (favorite) R.string.brush_fav_remove else R.string.brush_fav_add),
        onClick = onFavorite,
        size = if (compact) 18.dp else 28.dp,
        iconSize = if (compact) 12.dp else 15.dp,
        selected = favorite, tint = if (favorite) colors.accent else colors.subText.copy(alpha = .35f),
    ) { tint, size ->
        RevoSwap(favorite, Modifier.revoBounce(favorite), distance = 3.dp, contentAlignment = Alignment.Center) {
            Icon(
                painterResource(if (it) R.drawable.ic_star_filled else R.drawable.ic_star),
                null, Modifier.size(size), tint = tint,
            )
        }
    }
}

@Composable
private fun ListBrush(
    preset: BrushPresetInfo,
    mode: BrushPanelViewMode,
    thumb: @Composable (Modifier, Float) -> Unit,
    active: Boolean,
    modified: Boolean,
    favorite: Boolean,
    batch: Boolean,
    checked: Boolean,
    subtitle: String?,
    stroke: Bitmap?,
    host: RevoFlightScope,
    onFavorite: () -> Unit,
) {
    val colors = RevoTheme.colors
    val showStroke = mode.showsStrokePreview
    val icon = mode.showsPresetIcon
    val ink = if (active) colors.accent else colors.text
    val sub = if (active) colors.accent.copy(alpha = .82f) else colors.subText.copy(alpha = .74f)
    val weight = if (active) FontWeight.Bold else FontWeight.Medium
    val translated = BrushPresetTranslations.getTranslatedDisplayName(LocalContext.current, preset.name)
    val inUse = if (active) stringResource(R.string.brush_in_use_hint) else null
    val caption = remember(translated, inUse, subtitle) {
        listOfNotNull(translated, inUse, subtitle).joinToString(" · ").ifEmpty { null }
    }
    val vertical = if (showStroke) 4.dp else 3.dp
    Row(
        Modifier.fillMaxWidth().height(if (showStroke) 50.dp else 40.dp)
            .padding(if (icon) 5.dp else 8.dp, vertical, if (showStroke) 6.dp else 4.dp, vertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BatchMark(batch, checked, 18.dp, 6.dp)
        if (icon) {
            thumb(Modifier.size(if (showStroke) 40.dp else 34.dp), if (active) 1.05f else 1f)
            Spacer(Modifier.width(if (showStroke) 7.dp else 8.dp))
        }
        if (showStroke) {
            val title = remember(preset.name, caption, ink, sub, weight) {
                buildAnnotatedString {
                    withStyle(SpanStyle(color = ink, fontSize = 11.5.sp, fontWeight = weight)) { append(preset.name) }
                    if (caption != null) {
                        withStyle(SpanStyle(color = sub, fontSize = 9.5.sp, fontWeight = FontWeight.Normal)) {
                            append("  ")
                            append(caption)
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth().height(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!icon && modified) {
                        Box(Modifier.padding(end = 4.dp).size(5.dp).background(colors.accent, CircleShape))
                    }
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (!batch) FavoriteButton(favorite, compact = true, onFavorite)
                }
                StrokePreviewStrip(stroke, ink, Modifier.brushStroke(host, preset.id, mode).weight(1f))
            }
        } else {
            Column(Modifier.weight(1f)) {
                Text(
                    preset.name, color = ink, fontSize = 11.5.sp, fontWeight = weight,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (caption != null) {
                    Text(caption, color = sub, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!batch) FavoriteButton(favorite, compact = false, onFavorite)
        }
    }
}
