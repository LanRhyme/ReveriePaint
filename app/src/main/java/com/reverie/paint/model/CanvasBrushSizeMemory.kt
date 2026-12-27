// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

/** Main-thread only. The active preset keeps its requested size while the canvas limits its display. */
internal class CanvasBrushSizeMemory {
    private var original: Double? = null
    private var temporaryId: String? = null
    private var temporaryEpoch = 0L
    private var temporaryMax = 0.0

    inline fun limitTemporary(id: String, epoch: Long, requested: Double, maximum: () -> Double): Double {
        if (temporaryId != id || temporaryEpoch != epoch) {
            temporaryMax = maximum()
            temporaryId = id
            temporaryEpoch = epoch
        }
        return requested.coerceAtMost(temporaryMax)
    }

    fun requested(displayed: Double): Double = original ?: displayed

    fun bind(requested: Double, displayed: Double) {
        original = requested.takeIf { it > displayed }
    }

    fun clear() {
        original = null
    }
}
