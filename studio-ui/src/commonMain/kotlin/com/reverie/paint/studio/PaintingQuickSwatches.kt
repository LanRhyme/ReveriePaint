// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme

/** Shared between the wheel, square and harmony pages. Hosts own the palette and recent history. */
@Composable
fun PaintingQuickSwatches(
    recentLabel: String,
    paletteLabel: String,
    clearLabel: String,
    saveLabel: String,
    recent: List<String>,
    colors: List<String>,
    selected: String,
    resolve: (String) -> Color,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    var palette by remember { mutableStateOf(false) }
    val theme = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.xs)
    @Composable
    fun tab(text: String, active: Boolean, modifier: Modifier, select: () -> Unit) {
        Text(
            text, modifier.clip(shape).clickable(onClick = select).padding(horizontal = 2.dp, vertical = 1.dp),
            color = if (active) theme.text else theme.subText,
            fontSize = 11.sp, lineHeight = 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tab(recentLabel, !palette, Modifier) { palette = false }
                Text("|", color = theme.subText.copy(alpha = .4f), fontSize = 10.sp, lineHeight = 14.sp)
                tab(paletteLabel, palette, Modifier.weight(1f, fill = false)) { palette = true }
            }
            val action = if (palette) onAdd else onClear
            if (action != null) {
                Text(
                    if (palette) saveLabel else clearLabel,
                    Modifier.clip(shape).clickable(onClick = action).padding(horizontal = 4.dp, vertical = 2.dp),
                    color = if (palette) theme.accent else theme.subText, fontSize = 11.sp, lineHeight = 14.sp,
                    fontWeight = if (palette) FontWeight.Medium else FontWeight.Normal,
                )
            }
        }
        PaintingSwatchGrid(
            if (palette) colors else recent, selected, resolve, onSelect,
            onEmptySlotClick = if (palette) onAdd else null,
        )
    }
}

@Composable
fun PaintingSwatchGrid(
    colors: List<String>,
    selected: String?,
    resolve: (String) -> Color,
    onSelect: (String) -> Unit,
    onLongPress: ((Int) -> Unit)? = null,
    onEmptySlotClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    emptySlotLabel: String? = null,
) {
    val columns = 8
    val rows = (maxOf(16, colors.size) + columns - 1) / columns
    val theme = RevoTheme.colors
    val shape = RevoSmoothCornerShape(RevoTheme.corners.xs)
    Column(
        Modifier.fillMaxWidth().clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).background(theme.panelHi)
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        repeat(rows) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(columns) { column ->
                    val index = row * columns + column
                    val hex = colors.getOrNull(index)
                    val active = hex != null && hex.equals(selected, ignoreCase = true)
                    val background = if (hex == null) theme.panel.copy(alpha = .6f) else resolve(hex)
                    val input = when {
                        hex != null -> Modifier.semantics { contentDescription = hex }.combinedClickable(
                            enabled = enabled, onClick = { onSelect(hex) },
                            onLongClick = onLongPress?.let { { it(index) } },
                        )
                        onEmptySlotClick != null -> Modifier.semantics {
                            if (emptySlotLabel != null) contentDescription = emptySlotLabel
                        }.clickable(enabled = enabled, onClick = onEmptySlotClick)
                        else -> Modifier
                    }
                    Box(
                        Modifier.weight(1f).height(16.dp).clip(shape).background(background)
                            .then(if (active) Modifier.border(1.5.dp, theme.accent, shape) else Modifier)
                            .then(input),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (index == colors.size && onEmptySlotClick != null) {
                            Text("+", color = theme.subText.copy(alpha = .5f), fontSize = 10.sp, lineHeight = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
