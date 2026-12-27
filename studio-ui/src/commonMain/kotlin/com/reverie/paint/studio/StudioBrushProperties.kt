// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import com.reverie.paint.model.inferBrushGroup
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource

/** Only expose the properties supported by this paintop. The workbench edits the same live settings. */
@Composable
internal fun StudioBrushProperties(
    state: StudioState,
    preset: StudioPreset,
    back: () -> Unit,
    openStudio: () -> Unit,
) {
    val library = state.presets
    val defaults = library.defaults?.takeIf { it.filename == preset.filename }
    val thumb by produceState<ImageBitmap?>(null, preset.filename) { value = library.thumbnail(preset.filename) }
    var confirming by remember(preset.filename) { mutableStateOf(false) }
    if (confirming && defaults != null) {
        StudioPresetResetDialog(state, defaults) { confirming = false }
    }
    fun update(change: (StudioPreset) -> StudioPreset) {
        val current = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
        library.active = change(current)
    }
    PaintingBrushProperties(
        name = preset.name,
        translatedName = library.translations[preset.filename],
        group = brushGroupLabel(inferBrushGroup(preset.filename.substringBeforeLast('.'))),
        builtIn = true,
        modified = state.presetEdits(preset.filename) != null,
        thumbnail = thumb,
        onBack = back,
        onReset = { confirming = true },
        onOpenStudio = openStudio,
        canReset = defaults != null,
    ) {
        BrushSectionCard(stringResource(Res.string.brush_group_basic)) {
            PaintingBrushBasicParameters(
                state.diameter.toDouble(), state.opacity.toDouble(), preset.flow.toDouble(), 1.0, 512.0,
                { state.diameter = it.toFloat() },
                { state.opacity = it.toFloat() },
                { flow -> update { it.copy(flow = flow.toFloat()) } },
            ) { title, value, min, max, percent, change ->
                BrushParameter(
                    state, title, value.toFloat(), min.toFloat()..max.toFloat(),
                    if (percent) "%" else " px", property = true,
                ) { change(it.toDouble()) }
            }
        }
        if (preset.spacing > 0f) {
            BrushSectionCard(stringResource(Res.string.brush_group_geometry)) {
                BrushParameter(
                    state, stringResource(Res.string.tip_spacing_editor), preset.spacing,
                    StudioStamps.SPACING, "%", property = true,
                ) { step -> update { it.copy(spacing = step) } }
                val degrees = if (preset.angle < 0f) preset.angle + 360f else preset.angle
                BrushParameter(
                    state, stringResource(Res.string.tip_angle_editor), degrees, 0f..360f, "°", property = true,
                ) { value -> update { it.copy(angle = if (value > 180f) value - 360f else value) } }
            }
        }
    }
}
