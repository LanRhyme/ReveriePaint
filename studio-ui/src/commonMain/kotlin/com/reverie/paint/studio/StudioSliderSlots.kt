// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushSliderSlots
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.editPresetSlots

/** Bare masks use global slots. Imported brush profiles keep their banks with the stamp. */
internal val StudioState.sliderBrushId: String?
    get() {
        if (!tool.freehand) return null
        val id = libraryBrushId
        if (id != null) return id.takeIf { presets.catalog.source(it) in presets.names }
        return stamps.custom?.takeIf { tool == StudioTool.Brush && it.preset != null }?.id
    }

private fun BrushCatalog.originalSlots(id: String) = copies[id]?.input?.sliderSlots ?: BrushSliderSlots()

private fun BrushCatalog.slots(id: String) = slotOverrides[id] ?: originalSlots(id)

private fun StudioState.slots(id: String): BrushSliderSlots {
    if (libraryBrushId == null && stamps.customId == id) {
        stamps.custom?.preset?.input?.let { return it.sliderSlots }
    }
    return presets.catalog.slots(id)
}

private fun StudioState.setSlots(id: String, next: BrushSliderSlots) {
    if (libraryBrushId == null && stamps.customId == id) {
        editStampInput(id) { it.copy(useLocalSlots = next.local, slots = next.banks) }
        return
    }
    val catalog = presets.catalog
    val overrides = if (next == catalog.originalSlots(id)) catalog.slotOverrides - id
    else catalog.slotOverrides + (id to next)
    presets.catalog = catalog.copy(slotOverrides = overrides)
}

internal val StudioState.useLocalSlots: Boolean
    get() = sliderBrushId?.let { slots(it).local } == true

internal fun StudioState.sliderSlots(slider: PresetSlider): List<Double?> {
    val global = globalSliderSlots[slider] ?: slider.defaults
    return sliderBrushId?.let { slots(it).slots(slider, global) } ?: global
}

internal fun StudioState.setSlotScope(id: String, local: Boolean) {
    if (id == sliderBrushId) setSlots(id, slots(id).copy(local = local))
}

internal fun StudioState.editSlot(slider: PresetSlider, index: Int, value: Double?) {
    val global = globalSliderSlots[slider] ?: slider.defaults
    val id = sliderBrushId
    val slots = id?.let { slots(it) }
    if (id != null && slots?.local == true) {
        setSlots(id, slots.edit(slider, global, index, value))
    } else {
        val next = editPresetSlots(slider, global, index, value) ?: return
        globalSliderSlots = globalSliderSlots + (slider to next)
    }
}
