// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

fun sampleLayerLabel(value: Int, short: Boolean = false): StringResource = when (value) {
    LayerSampling.CURRENT -> if (short) Res.string.fill_sample_current_short else Res.string.selection_current_layer
    LayerSampling.REFERENCE -> if (short) Res.string.fill_sample_reference_short else Res.string.layer_reference
    else -> if (short) Res.string.fill_sample_all_short else Res.string.selection_all_layers
}

fun sampleLayerIcon(value: Int): DrawableResource = when (value) {
    LayerSampling.CURRENT -> Res.drawable.ic_rect
    LayerSampling.REFERENCE -> Res.drawable.ic_reference
    else -> Res.drawable.ic_layers
}

/** Select, fill and picker use the same source IDs. Only the trigger needs abbreviated labels. */
@Composable
fun PaintingSampleLayerMenu(
    value: Int,
    onSelect: (Int) -> Unit,
    allowReference: Boolean = true,
    compact: Boolean = false,
    short: Boolean = false,
) {
    val last = if (allowReference) LayerSampling.REFERENCE else LayerSampling.ALL
    val selected = value.takeIf { it in LayerSampling.CURRENT..last } ?: LayerSampling.ALL
    val choices = (LayerSampling.CURRENT..last).map { source ->
        PaintingToolItem(source, sampleLayerIcon(source), stringResource(sampleLayerLabel(source)))
    }
    PaintingToolBubbleDropdown(
        iconPainter = { painterResource(it) }, items = choices, selected = selected, active = true, onSelect = onSelect,
        labelOverride = if (short && !compact) stringResource(sampleLayerLabel(selected, short = true)) else null,
        modifier = if (compact) Modifier.width(44.dp) else Modifier, compact = compact, showLabel = !compact,
    )
}
