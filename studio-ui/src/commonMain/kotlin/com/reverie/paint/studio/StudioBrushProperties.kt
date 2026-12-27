// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoTheme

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
    val thumb = library.rememberThumbnail(preset.filename)
    val scroll = rememberScrollState(initial = library.positions.propertyScroll)
    DisposableEffect(library, scroll) {
        onDispose { library.positions.propertyScroll = scroll.value }
    }
    var picking by remember(preset.filename) { mutableStateOf(false) }
    var confirming by remember(preset.filename) { mutableStateOf(false) }
    if (confirming && defaults != null) {
        StudioPresetResetDialog(state, defaults) { confirming = false }
    }
    fun update(change: (StudioPreset) -> StudioPreset) {
        val current = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
        library.active = change(current)
    }
    val group = library.catalog.group(preset.filename)
    val composite = preset.dynamics.composite
    if (picking && composite != null) {
        BrushBlendModePickerDialog(
            currentId = composite,
            onSelect = { id -> update { it.copy(dynamics = it.dynamics.withComposite(id)) } },
            onDismiss = { picking = false },
        )
    }
    PaintingBrushProperties(
        name = library.catalog.displayName(preset.filename),
        translatedName = library.translations[preset.filename],
        group = library.catalog.folders[group] ?: brushGroupLabel(group),
        builtIn = preset.filename !in library.catalog.copies,
        modified = state.presetModified(preset.filename),
        thumbnail = thumb,
        scroll = scroll,
        onBack = back,
        onReset = { confirming = true },
        onOpenStudio = openStudio,
        canReset = defaults != null,
    ) {
        BrushSectionCard(stringResource(Res.string.brush_group_basic)) {
            PaintingBrushBasicParameters(
                state.diameter.toDouble(), state.opacity.toDouble(), preset.flow.toDouble(),
                state.brushLimits.minimum, state.brushLimits.effectiveMaximum,
                { state.diameter = it.toFloat() },
                { state.opacity = it.toFloat() },
                { flow -> update { it.copy(flow = flow.toFloat()) } },
            ) { title, value, min, max, percent, change ->
                BrushParameter(
                    state, title, value.toFloat(), min.toFloat()..max.toFloat(),
                    if (percent) "%" else " px", property = true,
                ) { change(it.toDouble()) }
            }
            if (composite != null) {
                BrushBlendModeSelectorRow(
                    label = stringResource(Res.string.brush_blend_mode),
                    currentId = composite,
                    eraserModeActive = preset.dynamics.eraser == true || state.tool == StudioTool.Eraser,
                    onClick = { picking = true },
                    pillBg = RevoTheme.colors.panel,
                    labelFontSize = 12.sp,
                )
            }
        }
        if (preset.spacing > 0f) {
            fun number(key: PresetField): BrushValue<Double>? {
                val initial = preset.dynamics[key]?.toDoubleOrNull() ?: return null
                return BrushValue(initial) { value ->
                    update { it.copy(dynamics = it.dynamics.withField(key, value.toFloat().toString())) }
                }
            }
            val degrees = if (preset.angle < 0f) preset.angle + 360f else preset.angle
            PaintingBrushTipProperties(
                BrushValue(preset.spacing.toDouble()) { step -> update { it.copy(spacing = step.toFloat()) } },
                number(PresetField.TipRatio),
                BrushValue(degrees.toDouble()) { value ->
                    update { it.copy(angle = (if (value > 180) value - 360 else value).toFloat()) }
                },
                number(PresetField.TipRotation), number(PresetField.TipSharpness), number(PresetField.TipScatter),
                if (preset.dynamics[PresetField.Tip] == "auto") number(PresetField.TipFade) else null,
                spacingRange = preset.dynamics.spacingRange,
            ) { title, binding, min, max, unit ->
                BrushParameter(
                    state, title, binding.value.toFloat(), min.toFloat()..max.toFloat(), unit, property = true,
                ) { binding.change(it.toDouble()) }
            }
        }
    }
}
