// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*

/** A library edit contains no pixels, names or file paths. The bundled source owns the primary mask. */
@Immutable
data class RasterBrushSettings(
    val spacing: Float,
    val angle: Float,
    val scatter: Float,
    val scatterBothAxes: Boolean,
    val preset: StampPreset,
) {
    val valid get() = spacing in StudioStamps.SPACING && angle in StudioStamps.ANGLE &&
        scatter in StudioStamps.SCATTER && preset.valid

    fun applyTo(source: StudioStamp) = source.copy(
        spacing = spacing, angle = angle, scatter = scatter, scatterBothAxes = scatterBothAxes, preset = preset,
    )
}

private fun StudioStamp.options() = RasterBrushSettings(
    spacing, angle, scatter, scatterBothAxes, checkNotNull(preset),
)

/** One active factory stamp, independent of imported masks and the user's custom tip quota. */
@Stable
class StudioRasterPresets {
    var available by mutableStateOf(false)
    val edits = mutableStateMapOf<String, RasterBrushSettings>()
    private var defaults: StudioStamp? = null
    var current by mutableStateOf<StudioStamp?>(null)
        private set

    // Opening the gallery must not decode a brush or lose a saved selection on exit.
    var pendingId by mutableStateOf<String?>(null)
    val selectedId get() = current?.id ?: pendingId

    internal fun activate(stamp: StudioStamp) {
        defaults = stamp
        current = edits[stamp.id]?.takeIf { it.valid }?.applyTo(stamp) ?: stamp
        pendingId = null
    }

    internal fun deselect() {
        defaults = null
        current = null
        pendingId = null
    }

    internal fun change(stamp: StudioStamp): Boolean {
        val original = defaults ?: return false
        if (stamp.id != original.id || stamp.preset == null) return false
        val options = stamp.options()
        if (!options.valid) return false
        if (options == original.options()) edits.remove(stamp.id) else edits[stamp.id] = options
        current = stamp
        return true
    }

    internal fun rename(id: String, name: String) {
        if (current?.id != id) return
        defaults = defaults?.copy(name = name)
        current = current?.copy(name = name)
    }

    internal fun reset(id: String): StudioStamp? {
        edits.remove(id)
        val source = defaults?.takeIf { it.id == id } ?: return null
        current = source
        return source
    }
}

internal val StudioState.libraryBrushId: String?
    get() = activePreset?.filename ?: presets.raster.current?.id?.takeIf { brushEditorTool == StudioTool.Brush }

internal fun StudioState.hasBrushDefaults(id: String) =
    activeDefaults?.filename == id || presets.raster.current?.id == id && brushEditorTool == StudioTool.Brush

private fun StampPreset.parameters() = StudioPresetParameters(diameter, opacity, flow)

internal fun StudioState.applyRasterParameters(stamp: StudioStamp) {
    brushEraseOverride = null
    val key = StudioPresetKey(StudioTool.Brush, stamp.id)
    val values = presets.parameters[key] ?: checkNotNull(stamp.preset).parameters()
    restoreBrushDiameter(values.size)
    brushOpacity = values.opacity
    portableBrushFlow = values.flow
}

internal fun StudioState.pendingRasterParameters(emit: (StudioPresetKey, StudioPresetParameters?) -> Unit) {
    val current = presets.raster.current ?: return
    val defaults = checkNotNull(current.preset).parameters()
    val values = StudioPresetParameters(requestedBrushDiameter, brushOpacity, portableBrushFlow)
    emit(StudioPresetKey(StudioTool.Brush, current.id), values.takeUnless { it == defaults })
}

/** Publish only after the worker has loaded the stamp, its coverage and its editor preview together. */
fun StudioState.activateRasterPreset(stamp: StudioStamp, restore: Boolean = false): Boolean {
    if (!presets.raster.available || stamp.preset == null || !StudioStamps.validName(stamp.name) ||
        stamp.width !in 1..512 || stamp.height !in 1..512 || stamp.preview.width < 1 || stamp.preview.height < 1 ||
        stamp.id !in presets.catalog.entries(presets.names) || !stamp.options().valid
    ) return false
    leavePreset()
    stamps.select(null)
    presets.raster.activate(stamp)
    if (!restore) {
        tool = StudioTool.Brush
        applyRasterParameters(checkNotNull(stamps.current))
    }
    return true
}
