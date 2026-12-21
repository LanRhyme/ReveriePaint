/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.ui.painting.panels

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.model.LayerSampling

@StringRes
internal fun sampleLayerLabel(source: Int, short: Boolean = false): Int = when (source) {
    LayerSampling.CURRENT -> if (short) R.string.fill_sample_current_short else R.string.selection_current_layer
    LayerSampling.REFERENCE -> if (short) R.string.fill_sample_reference_short else R.string.layer_reference
    else -> if (short) R.string.fill_sample_all_short else R.string.selection_all_layers
}

@DrawableRes
internal fun sampleLayerIcon(source: Int): Int = when (source) {
    LayerSampling.CURRENT -> R.drawable.ic_rect
    LayerSampling.REFERENCE -> R.drawable.ic_reference
    else -> R.drawable.ic_layers
}

@Composable
internal fun layerSampleOptions(): List<ToolDropdownItemData<Int>> =
    (LayerSampling.CURRENT..LayerSampling.REFERENCE).map { source ->
        ToolDropdownItemData(source, sampleLayerIcon(source), stringResource(sampleLayerLabel(source)))
    }
