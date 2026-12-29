// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.reverie.paint.model.LayerSampling
import com.reverie.paint.model.SELECTION_SMOOTH_RANGE
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Stored color selection settings. A reference source belongs to a document, never a saved preference. */
data class SelectionOptions(
    val tolerance: Int = 24,
    val sampleLayers: Int = LayerSampling.ALL,
    val closeGap: Int = 4,
    val expand: Int = 0,
    val smooth: Int = 0,
    val feather: Int = 0,
) {
    fun normalized(allowReference: Boolean = false): SelectionOptions {
        val sample = when (sampleLayers) {
            LayerSampling.CURRENT -> LayerSampling.CURRENT
            LayerSampling.REFERENCE -> if (allowReference) LayerSampling.REFERENCE else LayerSampling.ALL
            else -> LayerSampling.ALL
        }
        if (sample == sampleLayers && tolerance in TOLERANCE && closeGap in GAP && expand in EXPAND &&
            smooth in SELECTION_SMOOTH_RANGE && feather in FEATHER
        ) return this
        return copy(
            tolerance = tolerance.coerceIn(TOLERANCE), sampleLayers = sample, closeGap = closeGap.coerceIn(GAP),
            expand = expand.coerceIn(EXPAND), smooth = smooth.coerceIn(SELECTION_SMOOTH_RANGE),
            feather = feather.coerceIn(FEATHER),
        )
    }

    companion object {
        val TOLERANCE = 1..100
        val GAP = 0..16
        val EXPAND = -64..64
        val FEATHER = 0..32
    }
}

/** The threshold is measured in screen space. Horizontal adjustment starts at the first point beyond it. */
fun startsToleranceDrag(dx: Float, dy: Float, density: Float): Boolean =
    dx.isFinite() && dy.isFinite() && density.isFinite() && density > 0f && hypot(dx, dy) >= 12f * density

fun draggedTolerance(initial: Int, dx: Float, density: Float): Int {
    val base = initial.coerceIn(SelectionOptions.TOLERANCE)
    if (!dx.isFinite() || !density.isFinite() || density <= 0f) return base
    val steps = (dx / (2.5f * density)).coerceIn(-100f, 100f).roundToInt()
    return (base + steps).coerceIn(SelectionOptions.TOLERANCE)
}

/** Keep the old value until release so cancelling a temporary preview never changes the next tap. */
internal class SelectionToleranceDrag {
    private var start = Offset.Unspecified
    private var anchor = 0f
    private var initial = 0
    var visible by mutableStateOf(false)
        private set

    private var filling = false
    val active get() = initial != 0

    private fun reachedThreshold(point: Offset, density: Float) =
        startsToleranceDrag(point.x - start.x, point.y - start.y, density)

    // A release can arrive at a new coordinate without any intervening move event.
    fun missedTap(point: Offset, density: Float) = active && !visible && reachedThreshold(point, density)

    fun begin(point: Offset, tolerance: Int, fill: Boolean = false) {
        filling = fill
        start = point
        initial = tolerance
        visible = false
    }

    fun move(point: Offset, density: Float, state: StudioState) {
        if (initial == 0) return
        if (!visible) {
            if (reachedThreshold(point, density)) {
                anchor = point.x
                visible = true
            }
            return
        }
        setTolerance(state, draggedTolerance(initial, point.x - anchor, density))
    }

    private fun setTolerance(state: StudioState, value: Int) {
        if (filling) {
            val options = state.sampling.fill
            if (value != options.tolerance) state.sampling.fill = options.copy(tolerance = value)
        } else {
            val options = state.selectionOptions
            if (value != options.tolerance) state.selectionOptions = options.copy(tolerance = value)
        }
    }

    fun finish() {
        initial = 0
        visible = false
    }

    fun cancel(state: StudioState) {
        if (visible) setTolerance(state, initial)
        finish()
    }
}
