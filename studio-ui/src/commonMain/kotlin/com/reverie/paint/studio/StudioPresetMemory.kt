// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

/** Android keeps size, opacity and flow per drawing tool and local preset id, outside the preset file. */
data class StudioPresetKey(val tool: StudioTool, val filename: String) {
    init {
        require(tool.freehand)
    }
}

data class StudioPresetParameters(val size: Float, val opacity: Float, val flow: Float) {
    internal fun applyTo(preset: StudioPreset) = StudioPresetSettings(
        if (preset.flow == flow) preset else preset.copy(flow = flow), size, opacity,
    )
}

internal fun StudioPresetSettings.parameters() = StudioPresetParameters(size, opacity, preset.flow)

internal fun StudioPresetSettings.forCopy(id: String) = copy(preset = preset.copy(filename = id))

internal fun StudioPresets.clearPresetParameters(id: String) {
    parameters.remove(StudioPresetKey(StudioTool.Brush, id))
    parameters.remove(StudioPresetKey(StudioTool.Eraser, id))
    parameters.remove(StudioPresetKey(StudioTool.Smudge, id))
}

// A portable copy can carry a different set of base values from its bundled source.
private fun StudioPresets.baseParameters(defaults: StudioPresetSettings): StudioPresetParameters {
    val id = defaults.filename
    val imported = if (id in catalog.copies) edits[id] ?: importedDefaults[id] else null
    return (imported ?: defaults).parameters()
}

internal fun StudioPresets.settingsFor(
    tool: StudioTool, preset: StudioPreset, defaults: StudioPresetSettings,
): StudioPresetSettings {
    val values = parameters[StudioPresetKey(tool, preset.filename)] ?: baseParameters(defaults)
    return values.applyTo(preset)
}

fun StudioState.brushUsePreset(preset: StudioPreset, defaults: StudioPresetSettings) {
    if (preset.filename != defaults.filename) return
    rememberPresetEdits()
    stamps.select(null)
    presets.defaults = defaults
    presets.settingsFor(StudioTool.Brush, preset, defaults).applyTo(this)
}

/** The shared edit drives the modified badge and portable copies. Slider changes belong to the tool. */
internal fun StudioPresets.sharedEdit(settings: StudioPresetSettings, defaults: StudioPresetSettings?): StudioPresetSettings? {
    if (defaults?.filename != settings.filename) return edits[settings.filename]
    return baseParameters(defaults).applyTo(settings.preset).takeUnless { it == defaults }
}

internal fun StudioState.pendingPresetParameters(emit: (StudioPresetKey, StudioPresetParameters?) -> Unit) {
    pendingRasterParameters(emit)
    fun capture(tool: StudioTool, settings: StudioPresetSettings?, defaults: StudioPresetSettings?) {
        if (settings == null || defaults?.filename != settings.filename) return
        val values = settings.parameters()
        emit(StudioPresetKey(tool, settings.filename), values.takeUnless { it == presets.baseParameters(defaults) })
    }
    val brush = presets.active?.let { StudioPresetSettings(it, requestedBrushDiameter, brushOpacity) }
    capture(StudioTool.Brush, brush, presets.defaults)
    capture(StudioTool.Eraser, eraser.settings, eraser.defaults)
    capture(StudioTool.Smudge, smudgeSettings, smudgeDefaults)
}

/** Fold pending UI values into a snapshot without changing observable state during autosave. */
fun StudioState.snapshotPresetParameters(): Map<StudioPresetKey, StudioPresetParameters> {
    var saved = presets.parameters.toMap()
    pendingPresetParameters { key, value ->
        if (saved[key] != value) saved = if (value == null) saved - key else saved + (key to value)
    }
    return saved
}
