// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.model.BrushInputProfile
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.PresetSlider
import com.reverie.paint.model.editPresetSlots

private const val PROFILE_PREFIX = "brush_input_profile_"

internal fun PaintViewModel.loadBrushInputProfiles() {
    brushInputProfiles.clear()
    for ((key, raw) in prefs.all) {
        if (raw !is String || !key.startsWith(PROFILE_PREFIX)) continue
        val id = key.removePrefix(PROFILE_PREFIX)
        if (id.isNotBlank()) brushInputProfiles[id] = BrushInputProfile.decode(raw)
    }
}

/** Imported IDs are fresh. Normalize and serialize the whole batch on the import worker. */
internal fun PaintViewModel.persistImportedBrushInputs(
    brushes: List<com.reverie.paint.core.brushstore.BrushImportPipeline.Imported>,
): Map<String, BrushInputProfile> {
    val profiles = buildMap {
        for (brush in brushes) {
            val id = brush.id ?: continue
            val profile = BrushInputProfile.decode(brush.inputProfile ?: continue)
            if (profile != BrushInputProfile()) put(id, profile)
        }
    }
    if (profiles.isNotEmpty()) {
        val edit = prefs.edit()
        profiles.forEach { (id, profile) -> edit.putString(PROFILE_PREFIX + id, profile.encode()) }
        edit.apply()
    }
    return profiles
}

internal fun PaintViewModel.removeBrushInputs(ids: Set<String>) {
    val edit = prefs.edit()
    for (id in ids) {
        if (brushInputProfiles.remove(id) != null) edit.remove(PROFILE_PREFIX + id)
    }
    edit.apply()
}

internal fun PaintViewModel.setBrushInput(id: String, profile: BrushInputProfile?) {
    if (id.isBlank()) return
    val value = profile?.takeUnless { it == BrushInputProfile() }
    if (value == brushInputProfiles[id]) return
    if (value == null) brushInputProfiles.remove(id) else brushInputProfiles[id] = value
    if (isAppContextReady()) prefs.edit().putString(PROFILE_PREFIX + id, value?.encode()).apply()
}

internal fun PaintViewModel.setBrushSmoothing(id: String, smoothing: BrushSmoothing?) {
    val profile = brushInputProfiles[id] ?: BrushInputProfile()
    setBrushInput(id, profile.copy(smoothing = smoothing))
}

internal fun PaintViewModel.setSlotScope(id: String, local: Boolean) {
    val profile = brushInputProfiles[id] ?: BrushInputProfile()
    setBrushInput(id, profile.copy(useLocalSlots = local))
}

internal fun PaintViewModel.globalSlots(slider: PresetSlider) = when (slider) {
    PresetSlider.SIZE -> brushSizePresets
    PresetSlider.OPACITY -> brushOpacityPresets
    PresetSlider.FLOW -> brushFlowPresets
}

internal fun PaintViewModel.editSlot(slider: PresetSlider, index: Int, value: Double?) {
    val id = sliderBrushId
    val profile = id?.let { brushInputProfiles[it] }
    val global = globalSlots(slider)
    if (id != null && profile?.useLocalSlots == true) {
        setBrushInput(id, profile.edit(slider, global, index, value))
        return
    }
    val slots = editPresetSlots(slider, global, index, value) ?: return
    val key = when (slider) {
        PresetSlider.SIZE -> { brushSizePresets = slots; "brushSizePresets" }
        PresetSlider.OPACITY -> { brushOpacityPresets = slots; "brushOpacityPresets" }
        PresetSlider.FLOW -> { brushFlowPresets = slots; "brushFlowPresets" }
    }
    persistSliderPresets(key, slots)
}

/** Keep the existing settings persistence and plugin notifications on the global path. */
internal fun PaintViewModel.updateGlobalSmoothing(next: BrushSmoothing) {
    val old = globalSmoothing
    when {
        next.mode != old.mode -> updateStrokeSmoothingType(next.mode)
        next.strength != old.strength -> updateStrokeStabilizer(next.strength.toFloat())
        next.options != old.options -> updateFilterOptions(next.options)
        next.linked != old.linked -> updateStrokeSmoothDistanceLocked(next.linked)
        next.minDistance != old.minDistance -> updateStrokeSmoothnessDistanceMin(next.minDistance)
        next.maxDistance != old.maxDistance -> updateStrokeSmoothnessDistanceMax(next.maxDistance)
        next.scalable != old.scalable -> updateStrokeScalableDistance(next.scalable)
        next.pressure != old.pressure -> updateStrokeSmoothPressure(next.pressure)
        next.tail != old.tail -> updateStrokeTailAggressiveness(next.tail)
    }
}
