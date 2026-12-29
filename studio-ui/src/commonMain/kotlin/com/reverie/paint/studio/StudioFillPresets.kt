// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.model.FillGradientPreset
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
internal fun StudioFillPresets(state: StudioState, resetSelection: () -> Unit) {
    val library = state.fillPresets
    val actions = library.actions
    var custom by remember(state) { mutableStateOf(false) }
    fun apply(stops: List<GradientColorStop>) {
        state.gradient = state.gradient.copy(stops = stops)
        resetSelection()
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (actions != null) {
            RevoSegmentedBar(
                listOf(
                    stringResource(Res.string.gradient_builtin_presets),
                    stringResource(Res.string.gradient_custom_presets),
                ),
                if (custom) 1 else 0, { custom = it == 1 },
            )
        }
        if (custom && actions != null) {
            val name = stringResource(Res.string.gradient_preset_custom_name, library.items.size + 1)
            RevoTextButton(
                onClick = { actions.save(name, state.gradient.effectiveStops(state).toList()) },
                modifier = Modifier.fillMaxWidth(), enabled = !state.busy,
            ) {
                Text(stringResource(Res.string.gradient_save_preset))
            }
            library.notice?.let { Text(stringResource(it), color = RevoTheme.colors.subText, fontSize = 12.sp) }
            if (library.items.isEmpty() && library.notice == null) {
                Text(stringResource(Res.string.gradient_custom_presets), color = RevoTheme.colors.subText)
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(), maxItemsInEachRow = 2,
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (custom && actions != null) {
                library.items.forEach { item ->
                    FillPresetCard(
                        item.name, item.stops, Modifier.weight(1f), { apply(item.stops) },
                        remove = { if (!state.busy) actions.delete(item.id) },
                    )
                }
            } else {
                for (preset in FillGradientPreset.entries) {
                    FillPresetCard(
                        stringResource(preset.label), preset.stops, Modifier.weight(1f), { apply(preset.stops) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FillPresetCard(
    title: String,
    stops: List<GradientColorStop>,
    modifier: Modifier,
    select: () -> Unit,
    remove: (() -> Unit)? = null,
) {
    val brush = remember(stops) {
        Brush.horizontalGradient(colorStops = stops.map { it.position to Color(it.colorArgb) }.toTypedArray())
    }
    val shape = RevoSmoothCornerShape(8.dp)
    Row(
        modifier.height(38.dp).clip(shape).background(brush).border(1.dp, RevoTheme.colors.panelHi, shape)
            .clickable(onClick = select).padding(horizontal = if (remove == null) 8.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
                .background(Color.Black.copy(alpha = .35f), RevoSmoothCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 2.dp),
        )
        if (remove != null) {
            PaintingRailIcon(
                painterResource(Res.drawable.ic_trash), stringResource(Res.string.common_delete),
                onClick = remove, size = 28.dp, iconSize = 16.dp, tint = Color.White,
            )
        }
    }
}
