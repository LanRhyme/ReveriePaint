/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

/** Only [base] belongs in global tool preferences. The reference belongs to the document. */
internal data class LayerSampling(val base: Int = ALL, val useReference: Boolean = false) {
    val mode: Int get() = if (useReference) REFERENCE else base

    fun select(source: Int, hasReference: Boolean): LayerSampling = when (source) {
        CURRENT, ALL -> LayerSampling(source)
        REFERENCE -> if (hasReference) copy(useReference = true) else this
        else -> this
    }

    fun referenceChanged(available: Boolean, autoSelect: Boolean = false): LayerSampling =
        copy(useReference = available && (autoSelect || useReference))

    fun next(hasReference: Boolean): Int = when (mode) {
        ALL -> CURRENT
        CURRENT -> if (hasReference) REFERENCE else ALL
        else -> ALL
    }

    companion object {
        // Keep in sync with ReverieCore::SampleLayers.
        const val CURRENT = 0
        const val ALL = 1
        const val REFERENCE = 2
    }
}
