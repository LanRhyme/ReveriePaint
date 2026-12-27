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
        val raw = unit != "%" && unit != "°" && unit != "px"
        BrushParameter(
            state, title, binding.value.coerceIn(min, max).toFloat(), min.toFloat()..max.toFloat(),
            if (raw) "" else unit, decimal = raw,
        ) { binding.change(it.toDouble()) }
    }
    when (tab) {
        StudioTab.TIP -> {
            val preset = state.activePreset ?: return
            val asset = config[PresetField.Tip]?.takeUnless { it == "auto" }.orEmpty()
            val item = state.presets.tipItem(asset)
            val label = item.displayName()
            var open by remember { mutableStateOf(false) }
            val shape = code(PresetField.TipShape)
            PaintingBrushTip(
                asset, label, item.isCustom,
                code(PresetField.TipMask), shape, code(PresetField.TipSpikes),
                number(PresetField.TipFade), number(PresetField.TipSoftness),
                number(PresetField.TipDensity), number(PresetField.TipRandomness), flag(PresetField.TipAntiAlias),
                code(PresetField.TipApplication), number(PresetField.TipLightness),
                slider, { change(PresetField.Tip, "auto") }, { open = true },
                thumbnail = { PaintingPatternThumbnail(asset, label, state.presets.maskTipThumbnail) },
            ) {
                if (TIP_LIGHTNESS_OPTION in config.options) {
                    curve(TIP_LIGHTNESS_OPTION, stringResource(Res.string.brush_studio_dyn_lightness))
                }
            }
            val degrees = if (preset.angle < 0f) preset.angle + 360f else preset.angle
            fun editPreset(change: (StudioPreset) -> StudioPreset) {
                val current = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
                state.presets.active = change(current)
            }
            PaintingBrushTipGeometry(
                number(PresetField.TipRatio),
                BrushValue(degrees.toDouble()) { value ->
                    editPreset { it.copy(angle = (if (value > 180) value - 360 else value).toFloat()) }
                },
                if (asset.isBlank()) shape.value else 0,
                number(PresetField.TipRotation), number(PresetField.TipJitter),
                flag(PresetField.TipFlipX), flag(PresetField.TipFlipY), slider,
            ) {
                if (preset.spacing > 0f && config[PresetField.StrokeAuto] == null) {
                    BrushParameter(
                        state, stringResource(Res.string.tip_spacing_editor), preset.spacing, StudioStamps.SPACING, "%",
                    ) { value -> editPreset { it.copy(spacing = value) } }
                }
            }
            PaintingBrushSharpness(
                number(PresetField.TipSharpness), code(PresetField.TipSharpnessSoftness), slider,
            )
            if (open) {
                StudioBrushTipPicker(state.presets, asset, onSelect = {
                    change(PresetField.Tip, it.ifBlank { "auto" })
                }, dismiss = { open = false })
            }
        }
        StudioTab.STROKE -> {
            val preset = state.activePreset ?: return
            fun editSpacing(value: Double, automatic: Boolean? = null) {
                val current = state.activePreset?.takeIf { it.filename == preset.filename } ?: return
                val dynamics = if (automatic == null) current.dynamics
                    else current.dynamics.withField(PresetField.StrokeAuto, if (automatic) "1" else "0")
                state.presets.active = current.copy(
                    spacing = value.coerceIn(dynamics.spacingRange).toFloat(), dynamics = dynamics,
                )
            }
            PaintingBrushStroke(
                BrushValue(config[PresetField.StrokeAuto] == "1") { editSpacing(preset.spacing.toDouble(), it) },
                BrushValue(preset.spacing.toDouble()) { editSpacing(it) },
                flag(PresetField.StrokeIsotropic), number(PresetField.TipScatter),
                flag(PresetField.StrokeAxisX), number(PresetField.SizeJitter), slider,
                speedSize = config[PresetField.SpeedSize]?.let { number(PresetField.SpeedSize) },
                airbrush = config[PresetField.Airbrush]?.let { flag(PresetField.Airbrush) },
                airbrushRate = config[PresetField.AirbrushRate]?.let { number(PresetField.AirbrushRate) },
            )
        }
        StudioTab.COLOR -> {
            val source = config[PresetField.ColorSource]?.takeUnless { config.smudgeActive }
            val mixes = source == "plain" || source == "gradient"
            val transforms = source == null || mixes || source == "uniform_random"
            val header: @Composable () -> Unit = {
                if (source != null) {
                    PaintingBrushColorSource(
                        BrushValue(source) { change(PresetField.ColorSource, it) },
                        state.color, state.previousColor,
                        number(PresetField.SecondaryMix), flag(PresetField.PressureMix), slider,
                        showMix = mixes,
                    )
                    if (source == "pattern" || source == "pattern_locked") {
                        val pattern = config[PresetField.Pattern].orEmpty()
                        var open by remember { mutableStateOf(false) }
                        StudioSelectorRow(
                            stringResource(Res.string.brush_studio_pattern_title),
                            state.presets.patternItem(pattern).displayName(),
                        ) { open = true }
                        if (open) StudioPatternPicker(state.presets, pattern, onSelect = {
                            change(PresetField.Pattern, it)
                        }, dismiss = { open = false })
                    }
                }
            }
            if (!transforms) {
                // Pattern and total-random sources ignore per-dab color transformations.
                StudioGroupCard(stringResource(Res.string.brush_studio_color_jitter_title)) { header() }
            } else {
                fun strength(key: String) = colorStrengthFields[key]?.let { config[it]?.toDoubleOrNull() }
                PaintingColorDynamics(
                    supported = { key ->
                        val supported = key != "Darken" || mixes || config[PresetField.ColorSource] == null
                        supported && (key in config.options || strength(key) != null)
                    },
                    header = header,
                ) { key, label ->
                    strength(key)?.let { amount ->
                        val binding = BrushValue(amount) { value -> update { it.editColorStrength(key, value) } }
                        PaintingBrushColorStrength(key, binding, slider)
                    }
                    if (key in config.options) curve(key, label)
                }
            }
            if (config.smudgeActive) {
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
                number(PresetField.TextureStrength), number(PresetField.TextureMinimum),
                flag(PresetField.TextureInvert), flag(PresetField.TextureSoft),
                number(PresetField.TextureBrightness), number(PresetField.TextureContrast),
                patternName = state.presets.patternItem(pattern).displayName().takeIf { it.isNotEmpty() },
                customPattern = pattern in state.presets.customPatterns,
                thumbnail = { StudioPatternThumb(state.presets, pattern) },
                onOpenPatternPicker = { open = true },
                slider = slider,
            )
            if (open) {
                StudioPatternPicker(state.presets, pattern, onSelect = {
                    change(PresetField.Pattern, it)
                }, dismiss = { open = false })
            }
        }
        StudioTab.MASKING -> {
            val enabled = config.masking ?: return
            PaintingMaskSwitch(enabled, { value -> update { it.withMask(value) } }) {
                if (config.smudgeActive) PaintingMaskSmudgeHint()
            }
            if (enabled && config[PresetField.MaskMode] != null) {
                val mode = config[PresetField.MaskMode] ?: "multiply"
                val blend = BrushValue(mode) { change(PresetField.MaskMode, it) }
                val tip = config[PresetField.MaskTip]
                if (tip != null) {
                    val asset = if (tip == "auto") "" else tip
                    var open by remember { mutableStateOf(false) }
                    val item = state.presets.tipItem(asset)
                    val label = item.displayName()
                    // Imported desktop assets are normalized to PNG and stored by digest.
                    val displayFile = if (item.isCustom) "${item.name}.png" else asset
                    PaintingMaskTip(displayFile, label, code(PresetField.MaskShape), blend, choose = { open = true }) {
                        PaintingPatternThumbnail(asset, label, state.presets.maskTipThumbnail)
                    }
                    PaintingMaskParameters(
                        asset.isBlank(), number(PresetField.MaskRatio), number(PresetField.MaskSpacing),
                        number(PresetField.MaskAngle), number(PresetField.MaskScatter),
                        number(if (asset.isBlank()) PresetField.MaskFade else PresetField.MaskSoftness),
                        flag(PresetField.MaskAxisX), flag(PresetField.MaskFlipX), flag(PresetField.MaskFlipY), slider,
                    )
                    if (open) {
                        StudioBrushTipPicker(state.presets, asset, onSelect = {
                            change(PresetField.MaskTip, it.ifBlank { "auto" })
                        }, dismiss = { open = false }, automatic = true)
                    }
                } else {
                    StudioGroupCard(stringResource(Res.string.brush_studio_masking_tip_section)) {
                        PaintingMaskBlend(blend)
                    }
                    PaintingMaskGeometry(
                        number(PresetField.MaskRatio), number(PresetField.MaskSpacing),
                        number(PresetField.MaskAngle), number(PresetField.MaskScatter), slider,
                    )
                }
            }
        }
        StudioTab.PRESET -> StudioBrushPresetPage(state) {
            val precision = config[PresetField.Precision] != null
            if (config.engine != null || precision) {
                StudioGroupCard(stringResource(Res.string.brush_studio_engine_title)) {
                    config.engine?.let { engine ->
                        PaintingBrushEngine(engine, presetEngines) { id -> update { it.withEngine(id) } }
                        if (precision) StudioInnerDivider()
                    }
                    if (precision) {
                        PaintingBrushPrecision(code(PresetField.Precision), flag(PresetField.AutoPrecision))
                    }
                }
            }
        }
        else -> Unit
    }
}
