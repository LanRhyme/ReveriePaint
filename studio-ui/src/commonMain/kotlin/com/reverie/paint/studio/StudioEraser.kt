// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.model.BrushGroupIds

/** The standalone eraser and pen tail share a tool. Erase mode on the brush keeps the brush tip. */
class StudioEraser {
    var diameter by mutableFloatStateOf(48f)
    var opacity by mutableFloatStateOf(1f)
    var flow by mutableFloatStateOf(1f)
    var surface by mutableStateOf(RasterSurface())
    var category by mutableStateOf(BrushGroupIds.ERASER)

    // Null selects the default preset on first use. Empty explicitly selects the built-in round eraser.
    var presetId by mutableStateOf<String?>(null)
    var settings by mutableStateOf<StudioPresetSettings?>(null)
        internal set
    var defaults by mutableStateOf<StudioPresetSettings?>(null)
        internal set
    val preset get() = settings?.preset
    internal val requestedDiameter get() = settings?.size ?: diameter
    internal val effectiveOpacity get() = settings?.opacity ?: opacity
}

fun StudioState.preferredEraserPreset(names: List<String> = presets.names): String? {
    val id = eraser.presetId
    if (id == "") return null
    if (id != null && presets.catalog.source(id) in names) return id
    return names.firstOrNull { it.substringBeforeLast('.') == "a)_Eraser_Circle" }
        ?: names.firstOrNull { it.substringBeforeLast('.') == "Eraser_circle" }
        ?: names.firstOrNull { presets.catalog.group(it) == BrushGroupIds.ERASER }
}

fun StudioState.eraserUseBuiltin() {
    rememberPresetEdits()
    eraser.presetId = ""
    eraser.settings = null
    eraser.defaults = null
}

fun StudioState.eraserUsePreset(preset: StudioPreset, defaults: StudioPresetSettings) {
    if (preset.filename != defaults.filename) return
    rememberPresetEdits()
    eraser.presetId = preset.filename
    eraser.defaults = defaults
    eraser.settings = (presets.edits[preset.filename] ?: defaults).copy(preset = preset)
}

internal fun StudioState.resetEraserPreset() {
    eraser.settings = eraser.defaults
}
