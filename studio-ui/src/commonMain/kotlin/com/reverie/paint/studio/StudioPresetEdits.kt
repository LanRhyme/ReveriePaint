// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushSizeLimits

/** Keep Android's higher ceiling in the bundle even when the host renderer caps dabs at 512 px. */
internal const val MAX_PRESET_DIAMETER = 512.0
private val defaultLimits = BrushSizeLimits(1.0, MAX_PRESET_DIAMETER)
internal val BrushSizeLimits.effectiveMaximum get() = maximum.coerceAtMost(MAX_PRESET_DIAMETER)
internal fun BrushCatalog.baseLimits(id: String) = copies[id]?.input?.limits ?: defaultLimits

internal val StudioState.brushLimits: BrushSizeLimits
    get() {
        val id = activePreset?.filename ?: return defaultLimits
        return presets.catalog.sizeLimits[id] ?: presets.catalog.baseLimits(id)
    }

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

internal fun StudioState.presetModified(filename: String) =
    filename in presets.catalog.sizeLimits || presetEdits(filename) != null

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
    private val credits = state.presets.catalog.copies[preset?.filename]?.credits
    private val limits = state.presets.catalog.sizeLimits[preset?.filename]
    private val diameter = state.diameter
    private val opacity = state.opacity
    private val smoothing = state.smoothing
    private val pressureSmoothing = state.pressureSmoothing
    private val speedPressure = state.speedPressure
    private val speedPressureInfluence = state.speedPressureInfluence
    private val tip = state.autoTip
    private val stamp = state.stamps.current
    private val surface = state.rasterSurface.takeIf { state.canEditRasterSurface }

    fun changed(state: StudioState): Boolean =
        preset != state.activePreset || diameter != state.diameter || opacity != state.opacity ||
            smoothing != state.smoothing || tip != state.autoTip ||
            (surface != null && surface != state.rasterSurface) ||
            credits != state.presets.catalog.copies[preset?.filename]?.credits ||
            limits != state.presets.catalog.sizeLimits[preset?.filename] ||
            pressureSmoothing != state.pressureSmoothing || speedPressure != state.speedPressure ||
            speedPressureInfluence != state.speedPressureInfluence ||
            stamp?.angle != state.stamps.current?.angle || stamp?.spacing != state.stamps.current?.spacing

    fun revert(state: StudioState) {
        if (preset?.filename != state.activePreset?.filename || stamp?.id != state.stamps.selectedId) return
        state.presets.active = preset
        val catalog = state.presets.catalog
        val id = preset?.filename
        val copy = catalog.copies[id]
        if (id != null) {
            state.presets.catalog = catalog.copy(
                copies = if (copy != null) catalog.copies + (id to copy.copy(credits = credits)) else catalog.copies,
                sizeLimits = if (limits == null) catalog.sizeLimits - id else catalog.sizeLimits + (id to limits),
            )
        }
        state.diameter = diameter
        state.opacity = opacity
        state.smoothing = smoothing
        state.pressureSmoothing = pressureSmoothing
        state.speedPressure = speedPressure
        state.speedPressureInfluence = speedPressureInfluence
        state.autoTip = tip
        if (surface != null && state.canEditRasterSurface) state.rasterSurface = surface
        if (stamp != null) {
            state.stamps.setSpacing(stamp.spacing)
            state.stamps.setAngle(stamp.angle)
        }
        state.rememberPresetEdits()
    }
}
