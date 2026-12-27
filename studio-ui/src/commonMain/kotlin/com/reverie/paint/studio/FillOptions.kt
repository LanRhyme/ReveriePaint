// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.LayerSampling

/** A reference layer belongs to a document. Persist only [LayerSampling.base] in global tool settings. */
data class FillOptions(
    val tolerance: Int = 16,
    val sampleLayers: Int = LayerSampling.ALL,
    val expand: Int = 0,
    val feather: Int = 0,
    val closeGap: Int = 0,
    val opacity: Double = 1.0,
    val composite: String = "normal",
) {
    fun normalized(allowReference: Boolean = true): FillOptions {
        val sample = when (sampleLayers) {
            LayerSampling.CURRENT -> LayerSampling.CURRENT
            LayerSampling.REFERENCE -> if (allowReference) LayerSampling.REFERENCE else LayerSampling.ALL
            else -> LayerSampling.ALL
        }
        val blend = when (composite) {
            "diff" -> "difference"
            in COMPOSITES -> composite
            else -> "normal"
        }
        if (sampleLayers == sample && blend == composite && tolerance in TOLERANCE && expand in EXPAND &&
            feather in FEATHER && closeGap in GAP && opacity in 0.0..1.0
        ) return this
        return copy(
            tolerance = tolerance.coerceIn(TOLERANCE), sampleLayers = sample, expand = expand.coerceIn(EXPAND),
            feather = feather.coerceIn(FEATHER), closeGap = closeGap.coerceIn(GAP),
            opacity = if (opacity.isFinite()) opacity.coerceIn(0.0, 1.0) else 1.0, composite = blend,
        )
    }

    companion object {
        val TOLERANCE = 1..100
        val EXPAND = -16..32
        val FEATHER = 0..32
        val GAP = 0..16
        val COMPOSITES = listOf("normal", "multiply", "screen", "overlay", "darken", "lighten", "difference")
    }
}
