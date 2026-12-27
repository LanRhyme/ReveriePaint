// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.runtime.*
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource

/** Bind the shared controls to overrides on the current factory preset. */
@Composable
internal fun StudioBrushSurface(
    state: StudioState,
    config: PresetDynamics,
    tab: StudioTab,
    update: ((PresetDynamics) -> PresetDynamics) -> Unit,
    curve: @Composable (String, String) -> Unit,
) {
    fun change(key: PresetField, value: String) = update { it.withField(key, value) }
    fun number(key: PresetField) = BrushValue(config[key]?.toDoubleOrNull() ?: 0.0) {
        change(key, it.toFloat().toString())
    }
    fun code(key: PresetField) = BrushValue(config[key]?.toIntOrNull() ?: 0) { change(key, it.toString()) }
    fun flag(key: PresetField) = BrushValue(config[key] == "1") { change(key, if (it) "1" else "0") }

    val slider: BrushValueSlider = { title, binding, min, max, unit ->
        BrushParameter(
            state, title, binding.value.coerceIn(min, max).toFloat(), min.toFloat()..max.toFloat(),
            if (unit == "x") "×" else unit,
        ) { binding.change(it.toDouble()) }
    }
    when (tab) {
        StudioTab.COLOR -> {
            PaintingColorDynamics(supported = config.options::containsKey, render = curve)
            if (config[PresetField.SmudgeMode] != null) {
                StudioGroupCard(stringResource(Res.string.brush_studio_color_smudge_title)) {
                    PaintingSmudgeControls(
                        code(PresetField.SmudgeMode), flag(PresetField.SmearAlpha), flag(PresetField.SmudgeOverlay),
                        flag(PresetField.SmudgeNew), number(PresetField.SmudgeLength), number(PresetField.ColorRate),
                        number(PresetField.SmudgeRadius), number(PresetField.PaintThickness),
                        code(PresetField.ThicknessMode), slider,
                    ) { key, label -> if (key in config.options) curve(key, label) }
                }
            }
        }
        StudioTab.TEXTURE -> {
            val pattern = config[PresetField.Pattern].orEmpty()
            var open by remember { mutableStateOf(false) }
            PaintingBrushTexture(
                flag(PresetField.Texture), code(PresetField.TextureMode), number(PresetField.TextureScale),
                number(PresetField.TextureStrength), number(PresetField.TextureMinimum), flag(PresetField.TextureInvert),
                flag(PresetField.TextureSoft), number(PresetField.TextureBrightness), number(PresetField.TextureContrast),
                patternName = BrushPatternItem(pattern).name.takeIf { it.isNotEmpty() },
                customPattern = false,
                thumbnail = { StudioPatternThumb(state.presets, pattern) },
                onOpenPatternPicker = { open = true },
                slider = slider,
            )
            if (open) {
                StudioPatternPicker(state.presets, pattern, onSelect = {
                    change(PresetField.Pattern, it)
                    open = false
                }, dismiss = { open = false })
            }
        }
        StudioTab.MASKING -> {
            val enabled = config.masking ?: return
            PaintingMaskSwitch(enabled, { value -> update { it.withMask(value) } })
            if (enabled && config[PresetField.MaskMode] != null) {
                StudioGroupCard(stringResource(Res.string.brush_studio_masking_tip_section)) {
                    val mode = config[PresetField.MaskMode] ?: "multiply"
                    PaintingMaskBlend(BrushValue(mode) { change(PresetField.MaskMode, it) })
                }
                PaintingMaskGeometry(
                    number(PresetField.MaskRatio), number(PresetField.MaskSpacing),
                    number(PresetField.MaskAngle), number(PresetField.MaskScatter), slider,
                )
            }
        }
        StudioTab.PRESET -> StudioGroupCard(stringResource(Res.string.brush_studio_engine_title)) {
            PaintingBrushPrecision(code(PresetField.Precision), flag(PresetField.AutoPrecision))
        }
        else -> Unit
    }
}
