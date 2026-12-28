// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.roundToInt

enum class PresetSlider(val key: String, val defaults: List<Double?>) {
    SIZE("size", listOf(2.0, 5.0, 10.0, 20.0, 40.0, 80.0, 120.0, 200.0, 350.0)),
    OPACITY("opacity", listOf(0.10, 0.25, 0.40, 0.50, 0.65, 0.75, 0.85, 0.95, 1.00)),
    FLOW("flow", listOf(0.10, 0.20, 0.30, 0.40, 0.50, 0.60, 0.75, 0.90, 1.00)),
}

/** A local bank inherits global edits until its first write. A cleared bank stays empty. */
data class BrushSliderSlots(
    val local: Boolean = false,
    val banks: Map<PresetSlider, List<Double?>> = emptyMap(),
) {
    fun slots(slider: PresetSlider, global: List<Double?>): List<Double?> =
        if (local) banks[slider] ?: global else global

    fun edit(slider: PresetSlider, global: List<Double?>, index: Int, value: Double?): BrushSliderSlots {
        if (!local) return this
        val next = editPresetSlots(slider, slots(slider, global), index, value) ?: return this
        return copy(banks = banks + (slider to next))
    }
}

fun editPresetSlots(
    slider: PresetSlider,
    slots: List<Double?>,
    index: Int,
    value: Double?,
): List<Double?>? {
    if (slots.size != 9 || index !in -1..8 || (index == -1 && value == null)) return null
    if (value != null && (!value.isFinite() || value < 0 || (slider != PresetSlider.SIZE && value > 1))) return null
    val next = slots.toMutableList()
    val slot = if (index == -1) next.indexOfFirst { it == null }.coerceAtLeast(0) else index
    next[slot] = value?.let { (it * 100.0).roundToInt() / 100.0 }
    return next
}
