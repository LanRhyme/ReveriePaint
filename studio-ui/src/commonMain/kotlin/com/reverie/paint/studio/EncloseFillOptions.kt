// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.EncloseFillRegionMode
import com.reverie.paint.model.LayerSampling

/** Reference selection is document-local. Save only [LayerSampling.base] with the tool preferences. */
data class EncloseFillOptions(
    val tolerance: Int = 16,
    val sampleLayers: Int = LayerSampling.ALL,
    val expand: Int = 0,
    val feather: Int = 0,
    val closeGap: Int = 4,
    val regionMode: EncloseFillRegionMode = EncloseFillRegionMode.ALL,
    val specificColor: Int = 0xFF000000.toInt(),
    val includeContour: Boolean = false,
    val erase: Boolean = false,
) {
    fun normalized(allowReference: Boolean = true): EncloseFillOptions {
        val source = when (sampleLayers) {
            LayerSampling.CURRENT -> LayerSampling.CURRENT
            LayerSampling.REFERENCE -> if (allowReference) LayerSampling.REFERENCE else LayerSampling.ALL
            else -> LayerSampling.ALL
        }
        if (source == sampleLayers && tolerance in FillOptions.TOLERANCE && expand in FillOptions.EXPAND &&
            feather in FillOptions.FEATHER && closeGap in GAP
        ) return this
        return copy(
            tolerance = tolerance.coerceIn(FillOptions.TOLERANCE),
            sampleLayers = source,
            expand = expand.coerceIn(FillOptions.EXPAND),
            feather = feather.coerceIn(FillOptions.FEATHER),
            closeGap = closeGap.coerceIn(GAP),
        )
    }

    companion object {
        // Android allows closing larger gaps when the stroke outlines the area.
        val GAP = 0..32
    }
}
