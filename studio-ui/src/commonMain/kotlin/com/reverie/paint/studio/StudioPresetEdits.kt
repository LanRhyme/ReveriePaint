// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

/** A preset's settings are independent of the current tool and of the open drawing. */
data class StudioPresetSettings(val preset: StudioPreset, val size: Float, val opacity: Float) {
    val filename get() = preset.filename

    fun applyTo(state: StudioState) {
        state.presets.active = preset
        state.diameter = size
        state.opacity = opacity
    }
}

internal fun StudioState.currentSettings() = activePreset?.let { StudioPresetSettings(it, diameter, opacity) }

internal fun StudioState.presetEdits(filename: String): StudioPresetSettings? {
    if (activePreset?.filename != filename) return presets.edits[filename]
    return currentSettings()?.takeUnless { it == presets.defaults }
}

/** Commit pending slider changes when saving or leaving a brush, outside the stroke input path. */
fun StudioState.rememberPresetEdits() {
    val preset = presets.active ?: return
    if (presets.defaults?.filename != preset.filename) return
    val settings = StudioPresetSettings(preset, diameter, opacity)
    if (settings == presets.defaults) presets.edits.remove(preset.filename)
    else presets.edits[preset.filename] = settings
}

fun StudioState.leavePreset() {
    rememberPresetEdits()
    presets.active = null
    presets.defaults = null
}

/** Revert only edits made since entering the workbench. Factory reset is a separate operation. */
internal class BrushWorkbenchSnapshot(state: StudioState) {
    private val preset = state.activePreset
    private val diameter = state.diameter
    private val opacity = state.opacity
    private val smoothing = state.smoothing
    private val pressureSmoothing = state.pressureSmoothing
    private val speedPressure = state.speedPressure
    private val speedPressureInfluence = state.speedPressureInfluence
    private val tip = state.autoTip
    private val stamp = state.stamps.current

    fun changed(state: StudioState): Boolean =
        preset != state.activePreset || diameter != state.diameter || opacity != state.opacity ||
            smoothing != state.smoothing || tip != state.autoTip ||
            pressureSmoothing != state.pressureSmoothing || speedPressure != state.speedPressure ||
            speedPressureInfluence != state.speedPressureInfluence ||
            stamp?.angle != state.stamps.current?.angle || stamp?.spacing != state.stamps.current?.spacing

    fun revert(state: StudioState) {
        if (preset?.filename != state.activePreset?.filename || stamp?.id != state.stamps.selectedId) return
        state.presets.active = preset
        state.diameter = diameter
        state.opacity = opacity
        state.smoothing = smoothing
        state.pressureSmoothing = pressureSmoothing
        state.speedPressure = speedPressure
        state.speedPressureInfluence = speedPressureInfluence
        state.autoTip = tip
        if (stamp != null) {
            state.stamps.setSpacing(stamp.spacing)
            state.stamps.setAngle(stamp.angle)
        }
        state.rememberPresetEdits()
    }
}
