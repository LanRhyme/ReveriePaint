// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushSliderSlots
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.editPresetSlots

/** Stamps and non-brush tools always use global slots, even if a preset was active previously. */
internal val StudioState.sliderBrushId: String?
    get() {
        if (tool != StudioTool.Brush && tool != StudioTool.Eraser) return null
        val id = activePreset?.filename ?: return null
        return id.takeIf { presets.catalog.source(it) in presets.names }
    }

private fun BrushCatalog.originalSlots(id: String) = copies[id]?.input?.sliderSlots ?: BrushSliderSlots()

private fun BrushCatalog.slots(id: String) = slotOverrides[id] ?: originalSlots(id)

private fun StudioState.setSlots(id: String, next: BrushSliderSlots) {
    val catalog = presets.catalog
    val overrides = if (next == catalog.originalSlots(id)) catalog.slotOverrides - id
    else catalog.slotOverrides + (id to next)
    presets.catalog = catalog.copy(slotOverrides = overrides)
}

internal val StudioState.useLocalSlots: Boolean
    get() = sliderBrushId?.let { presets.catalog.slots(it).local } == true

internal fun StudioState.sliderSlots(slider: PresetSlider): List<Double?> {
    val global = globalSliderSlots[slider] ?: slider.defaults
    return sliderBrushId?.let { presets.catalog.slots(it).slots(slider, global) } ?: global
}

internal fun StudioState.setSlotScope(id: String, local: Boolean) {
    if (id == sliderBrushId) setSlots(id, presets.catalog.slots(id).copy(local = local))
}

internal fun StudioState.editSlot(slider: PresetSlider, index: Int, value: Double?) {
    val global = globalSliderSlots[slider] ?: slider.defaults
    val id = sliderBrushId
    val slots = id?.let { presets.catalog.slots(it) }
    if (id != null && slots?.local == true) {
        setSlots(id, slots.edit(slider, global, index, value))
    } else {
        val next = editPresetSlots(slider, global, index, value) ?: return
        globalSliderSlots = globalSliderSlots + (slider to next)
    }
}
