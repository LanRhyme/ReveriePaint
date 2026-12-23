// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

internal object CanvasBrushLimits {
    const val INFINITE_MAX = 1000.0

    fun minimum(configured: Double, infinite: Boolean): Double =
        if (infinite) configured.coerceAtMost(INFINITE_MAX - 0.1) else configured

    // The preset is applied before the next queued stroke. Use the target preset's own limits
    // here instead of waiting for the main thread to receive the native readback.
    fun presetSize(size: Double, infinite: Boolean, followCanvas: Boolean, minSize: Double, maxSize: Double): Double {
        if (!infinite) return size
        return size.coerceAtMost(maximum(0, 0, true, followCanvas, minSize, maxSize))
    }

    fun liquifySize(requested: Float, infinite: Boolean, maximum: Float = INFINITE_MAX.toFloat()): Float {
        val size = if (requested.isFinite()) requested.coerceAtLeast(8f) else 60f
        return if (infinite) size.coerceAtMost(maximum.coerceIn(16f, INFINITE_MAX.toFloat())) else size
    }

    fun maximum(
        width: Int,
        height: Int,
        infinite: Boolean,
        followCanvas: Boolean,
        minSize: Double,
        maxSize: Double,
    ): Double {
        // The initial frame only determines the view. It must not change the brush range.
        if (infinite && followCanvas) return INFINITE_MAX
        val limit = if (followCanvas) maxOf(width, height) / 2.0 else maxSize
        val sized = limit.coerceAtLeast(minimum(minSize, infinite).coerceAtLeast(0.5) + 0.1)
        return if (infinite) sized.coerceAtMost(INFINITE_MAX) else sized
    }
}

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
