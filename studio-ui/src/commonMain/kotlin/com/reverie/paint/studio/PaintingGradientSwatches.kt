// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import com.reverie.paint.model.GradientMapSwatch
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.*

@Composable
fun PaintingGradientSwatches(
    swatches: List<GradientMapSwatch>,
    onSave: (String) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onApply: (GradientMapSwatch) -> Unit,
    onDelete: (GradientMapSwatch) -> Unit,
) {
    PaintingGradientSwatches(swatches, onSave, onImport, onExport, onApply, onDelete) { dismiss, content ->
        RevoDialogSurface(dismiss, containerColor = RevoTheme.colors.panel, maxWidth = 360.dp) { content() }
    }
}

/** Android supplies its IME-aware dialog and hardware shortcut guard. */
@Composable
fun PaintingGradientSwatches(
    swatches: List<GradientMapSwatch>,
    onSave: (String) -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onApply: (GradientMapSwatch) -> Unit,
    onDelete: (GradientMapSwatch) -> Unit,
    dialog: @Composable (dismiss: () -> Unit, content: @Composable () -> Unit) -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RevoSectionTitle(stringResource(Res.string.gradient_map_swatches))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RevoTextButton(onClick = { saving = true }, modifier = Modifier.weight(1f)) {
                Icon(painterResource(Res.drawable.ic_save), null, Modifier.size(16.dp))
                Text(stringResource(Res.string.gradient_map_swatch_save), fontSize = 11.sp)
            }
            RevoTextButton(onClick = onImport, modifier = Modifier.weight(1f)) {
                Icon(painterResource(Res.drawable.ic_import), null, Modifier.size(16.dp))
                Text(stringResource(Res.string.gradient_map_swatch_import), fontSize = 11.sp)
            }
            RevoTextButton(onClick = onExport, modifier = Modifier.weight(1f)) {
                Icon(painterResource(Res.drawable.ic_export), null, Modifier.size(16.dp))
                Text(stringResource(Res.string.gradient_map_swatch_export), fontSize = 11.sp)
            }
        }
        if (swatches.isEmpty()) {
            Text(
                stringResource(Res.string.gradient_map_swatch_empty),
                color = RevoTheme.colors.subText, fontSize = 11.sp,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                swatches.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { swatch ->
                            GradientSwatch(swatch, Modifier.weight(1f), onApply, onDelete)
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
    if (saving) {
        val defaultName = stringResource(Res.string.gradient_map_swatch_default_name, swatches.size + 1)
        val dismiss = { saving = false }
        dialog(dismiss) {
            GradientSwatchName(name, { name = it }, dismiss) {
                onSave(name.trim().ifEmpty { defaultName })
                name = ""
                saving = false
            }
        }
    }
}

@Composable
private fun GradientSwatch(
    swatch: GradientMapSwatch,
    modifier: Modifier,
    onApply: (GradientMapSwatch) -> Unit,
    onDelete: (GradientMapSwatch) -> Unit,
) {
    val colors = RevoTheme.colors
    val preview = remember(swatch.stops) {
        val samples = swatch.stops.map { Color(it.colorArgb) }
        Brush.horizontalGradient(samples.takeIf { it.size >= 2 } ?: listOf(Color.Transparent, Color.Transparent))
    }
    Row(
        modifier.clip(RevoSmoothCornerShape(RevoTheme.corners.sm)).background(colors.panelHi)
            .clickable(interactionSource = null, indication = null) { onApply(swatch) }
            .padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(20.dp, 12.dp).clip(RevoSmoothCornerShape(RevoTheme.corners.xs)).background(preview))
        Text(
            swatch.name, modifier = Modifier.weight(1f), color = colors.text, fontSize = 10.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        PaintingRailIcon(
            icon = painterResource(Res.drawable.ic_trash),
            description = stringResource(Res.string.gradient_map_swatch_delete),
            onClick = { onDelete(swatch) },
            size = 26.dp, iconSize = 13.dp, tint = colors.subText,
        )
    }
}

@Composable
private fun GradientSwatchName(name: String, change: (String) -> Unit, dismiss: () -> Unit, save: () -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(
            stringResource(Res.string.gradient_map_swatch_name_title),
            color = RevoTheme.colors.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        RevoTextInput(name, change, stringResource(Res.string.gradient_preset_name_hint))
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RevoTextButton(onClick = dismiss, contentColor = RevoTheme.colors.subText) {
                Text(stringResource(Res.string.common_cancel))
            }
            Spacer(Modifier.width(8.dp))
            RevoTextButton(onClick = save, primary = true) {
                Text(stringResource(Res.string.gradient_map_swatch_save), fontWeight = FontWeight.Bold)
            }
        }
    }
}
