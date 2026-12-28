// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.quickSliderFixed
import kotlin.math.round
import kotlin.math.roundToInt

/** The fine stepper uses smaller increments than the keyboard shortcuts. */
fun PresetSlider.fineStep(value: Double, increase: Boolean, minimum: Double = 0.0, maximum: Double = 1.0): Double {
    val step = when {
        this != PresetSlider.SIZE -> .01
        value < 5 -> .1
        value < 20 -> .5
        value < 100 -> 1.0
        else -> 5.0
    }
    val low = if (this == PresetSlider.SIZE) minimum else minimum.coerceAtLeast(.01)
    return (if (increase) value + step else value - step).coerceIn(low, maximum)
}

fun quickSliderSize(value: Double): String = when {
    value < 10 -> quickSliderFixed(value, 2)
    value < 100 && value % 1.0 != 0.0 -> quickSliderFixed(value, 1)
    else -> round(value).toInt().toString()
}

fun quickSliderPercent(value: Double): String {
    val percent = value * 100
    return if (percent < 10) quickSliderFixed(percent, 1) + "%" else "${percent.roundToInt()}%"
}

fun PresetSlider.formatSlot(value: Double): String = when {
    this != PresetSlider.SIZE -> "${(value * 100).roundToInt()}%"
    value < 10 -> quickSliderFixed(value, 1)
    else -> value.toInt().toString()
}
