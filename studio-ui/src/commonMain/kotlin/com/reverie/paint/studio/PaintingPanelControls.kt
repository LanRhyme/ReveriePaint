// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.reverienook.revo.ui.*

@Composable
fun PaintingColorHeader(
    title: String,
    foreground: Color,
    secondary: Color,
    swap: Modifier,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), RevoTheme.colors.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        val shape = RevoSmoothCornerShape(RevoTheme.corners.xs)
        Box(Modifier.size(34.dp, 24.dp).then(swap)) {
            Box(Modifier.size(18.dp).align(Alignment.BottomEnd).clip(shape).background(secondary))
            Box(Modifier.size(18.dp).align(Alignment.TopStart).clip(shape).background(foreground))
        }
    }
}

@Composable
fun PaintingLayerActions(
    divider: Color,
    create: @Composable RowScope.() -> Unit,
    properties: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            create()
        }
        Box(Modifier.width(1.dp).height(16.dp).background(divider))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            properties()
        }
    }
}

@Composable
fun BoxScope.LayerSelection(background: Color, accent: Color, selected: Boolean) {
    Box(Modifier.fillMaxSize().padding(start = 32.dp).background(background))
    if (selected) {
        Box(
            Modifier.align(Alignment.CenterStart).padding(start = 32.dp).width(3.dp).height(24.dp)
                .clip(RoundedCornerShape(topEndPercent = 50, bottomEndPercent = 50)).background(accent),
        )
    }
}

@Composable
fun PaintingLayerRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp), content = content,
    )
}

@Composable
fun PaintingLayerThumbnail(
    outline: Color,
    highlighted: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RevoSmoothCornerShape(RevoTheme.corners.sm)
    Box(Modifier.size(36.dp).clip(shape).border(if (highlighted) 2.dp else 1.dp, outline, shape)) {
        LayerPreviewGrid(Modifier.fillMaxSize())
        content()
    }
}

@Composable
fun LayerPreviewGrid(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawRect(Color(0xFFF5F3EF))
        val cell = size.width / 4f
        val line = Color(0xFFDCD8D0)
        for (i in 0..4) {
            val p = i * cell
            drawLine(line, Offset(p, 0f), Offset(p, size.height), strokeWidth = 1f)
            drawLine(line, Offset(0f, p), Offset(size.width, p), strokeWidth = 1f)
        }
    }
}

/** The tab bar stays reachable when the active page needs to scroll. */
@Composable
fun PaintingColorPanel(
    modifier: Modifier,
    embedded: Boolean,
    selectedTab: Int,
    header: @Composable () -> Unit,
    tabs: @Composable () -> Unit,
    page: @Composable (Int) -> Unit,
) {
    val motion = RevoTheme.motion
    Column(if (embedded) modifier.fillMaxSize().padding(8.dp) else modifier) {
        header()
        Spacer(Modifier.height(8.dp))
        Box(if (embedded) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth()) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    (fadeIn(motion.exitTween(110)) togetherWith
                        fadeOut(motion.exitTween(70))) using SizeTransform(clip = false)
                },
                label = "ColorPanelTabAnimation",
            ) { tab -> page(tab) }
        }
        Spacer(Modifier.height(10.dp))
        tabs()
    }
}

@Composable
fun LayerAttributeChip(
    text: String,
    description: String,
    modified: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = RevoTheme.colors
    Box(
        modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.xs))
            .background(colors.panelHi.copy(alpha = .45f))
            .semantics { contentDescription = "$description $text" }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .defaultMinSize(minHeight = 18.dp)
            .padding(horizontal = 5.dp, vertical = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (modified) colors.accent else colors.subText,
            fontSize = 10.sp, lineHeight = 14.sp,
            fontWeight = if (modified) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
    }
}
