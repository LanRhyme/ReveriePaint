// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCopyInput
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.PresetSlider

/** Stamps without a manifest use the historical desktop slider range. */
val DefaultStampInput = BrushCopyInput(0f, 0f, null, maxSizeLimit = 512.0)

internal fun BrushCopyInput.validStampInput(): Boolean {
    if (streamline !in 0f..1f || taper !in 0f..1f || pressureCurve !in 0..3) return false
    return slots.all { (slider, values) ->
        values.size == 9 && values.all {
            it == null || it.isFinite() && it >= 0.0 && (slider == PresetSlider.SIZE || it <= 1.0)
        }
    }
}

fun BrushCopyInput.brushPressure(): BrushPressure =
    if (pressureEnabled && pressureCurve == 0) BrushPressure.Default else BrushPressure(pressureEnabled, pressureCurve)

fun BrushCopyInput.effectiveSmoothing(global: BrushSmoothing) = global.resolve(smoothing, streamline.toDouble())

/** Keep dormant curves in the editor and remove their effect only from the current stroke. */
fun StampPreset.forStroke(): StampPreset {
    if (input.pressureEnabled) return this
    val color = variation.color
    val fixed = variation.copy(
        roundnessMinimum = 1f, scatterPressure = false,
        color = if (color.pressureMix) color.copy(secondaryMix = 0f, pressureMix = false) else color,
    )
    return copy(
        sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f,
        variation = fixed, surface = surface?.copy(textureMinimum = -1f), curves = emptyMap(),
    )
}

fun StudioStamp.forStroke(): StudioStamp {
    val current = preset ?: return this
    return if (current.input.pressureEnabled) this else copy(preset = current.forStroke())
}

internal fun StudioState.editStampInput(id: String, change: (BrushCopyInput) -> BrushCopyInput): Boolean {
    if (brushEditorTool != StudioTool.Brush || activePreset != null) return false
    return stamps.editPreset(id) { preset -> preset.copy(input = change(preset.input)) }
}
