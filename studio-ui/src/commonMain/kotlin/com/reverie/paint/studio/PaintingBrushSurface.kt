// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.stringResource
import top.reverienook.revo.ui.RevoSmoothCornerShape
import top.reverienook.revo.ui.RevoTheme
import top.reverienook.revo.ui.pressScale

/** Hosts bind their own state and keep input protection and undo in the original parameter control. */
class BrushValue<T>(val value: T, val change: (T) -> Unit)

typealias BrushValueSlider = @Composable (String, BrushValue<Double>, Double, Double, String) -> Unit

@Composable
fun PaintingSmudgeControls(
    smudgeMode: BrushValue<Int>,
    smudgeSmearAlpha: BrushValue<Boolean>,
    smudgeOverlayMode: BrushValue<Boolean>,
    smudgeUseNewEngine: BrushValue<Boolean>,
    smudgeLength: BrushValue<Double>,
    colorRate: BrushValue<Double>,
    smudgeRadius: BrushValue<Double>,
    paintThickness: BrushValue<Double>? = null,
    paintThicknessMode: BrushValue<Int>? = null,
    slider: BrushValueSlider,
    curve: @Composable (String, String) -> Unit,
) {
    val textMain = RevoTheme.colors.text
    val textSub = RevoTheme.colors.subText
    Column {
        StudioSegmentedRow(
            label = stringResource(Res.string.brush_studio_smudge_mode),
            options = listOf(
                0 to stringResource(Res.string.brush_studio_smudge_mode_smearing),
                1 to stringResource(Res.string.brush_studio_smudge_mode_dulling),
            ),
            selected = smudgeMode.value,
            textMain = textMain,
            textSub = textSub,
            onSelect = { smudgeMode.change(it) },
        )

        StudioSwitchItem(
            label = stringResource(Res.string.brush_studio_smudge_smear_alpha),
            checked = smudgeSmearAlpha.value,
            textMain = textMain,
        ) { smudgeSmearAlpha.change(it) }
        StudioSwitchItem(
            label = stringResource(Res.string.brush_studio_smudge_overlay_mode),
            checked = smudgeOverlayMode.value,
            textMain = textMain,
        ) { smudgeOverlayMode.change(it) }
        StudioSwitchItem(
            label = stringResource(Res.string.brush_studio_smudge_new_engine),
            checked = smudgeUseNewEngine.value,
            textMain = textMain,
        ) { smudgeUseNewEngine.change(it) }

        StudioInnerDivider()

        slider(stringResource(Res.string.brush_studio_color_smudge_length), smudgeLength, 0.0, 1.0, "%")
        curve("SmudgeRate", stringResource(Res.string.brush_studio_dyn_smudge_length))

        StudioInnerDivider()

        slider(stringResource(Res.string.brush_studio_color_rate), colorRate, 0.0, 1.0, "%")
        curve("ColorRate", stringResource(Res.string.brush_studio_dyn_color_rate))

        StudioInnerDivider()

        val radiusMax = if (smudgeUseNewEngine.value) 1.0 else 3.0
        slider(stringResource(Res.string.brush_studio_smudge_radius), smudgeRadius, 0.0, radiusMax, "%")
        curve("SmudgeRadius", stringResource(Res.string.brush_studio_dyn_smudge_radius))

        // Lightness-map tips expose thickness. A portable alpha mask has no height channel.
        if (paintThickness == null || paintThicknessMode == null) return@Column
        StudioInnerDivider()

        slider(stringResource(Res.string.brush_studio_paint_thickness), paintThickness, 0.0, 1.0, "%")
        StudioSegmentedRow(
            label = stringResource(Res.string.brush_studio_thickness_mode),
            options = listOf(
                2 to stringResource(Res.string.brush_studio_thickness_overlay),
                1 to stringResource(Res.string.brush_studio_thickness_overwrite),
            ),
            selected = paintThicknessMode.value,
            textMain = textMain,
            textSub = textSub,
            onSelect = { paintThicknessMode.change(it) },
        )
        curve("PaintThickness", stringResource(Res.string.brush_studio_dyn_paint_thickness))
    }
}

@Composable
fun PaintingBrushTexture(
    textureEnabled: BrushValue<Boolean>,
    textureMode: BrushValue<Int>?,
    textureScale: BrushValue<Double>,
    textureStrength: BrushValue<Double>,
    textureStrengthPressureMin: BrushValue<Double>?,
    textureInvert: BrushValue<Boolean>,
    textureSoft: BrushValue<Boolean>?,
    textureBrightness: BrushValue<Double>,
    textureContrast: BrushValue<Double>,
    patternName: String?,
    customPattern: Boolean,
    thumbnail: @Composable BoxScope.() -> Unit,
    onOpenPatternPicker: () -> Unit,
    slider: BrushValueSlider,
) {
    val textMain = RevoTheme.colors.text
    val textSub = RevoTheme.colors.subText
    var showTexModePicker by remember { mutableStateOf(false) }

    val texModes = listOf(
        Res.string.brush_studio_texmode_multiply,
        Res.string.brush_studio_texmode_subtract,
        Res.string.brush_studio_texmode_lightness,
        Res.string.brush_studio_texmode_gradient,
        Res.string.brush_studio_texmode_darken,
        Res.string.brush_studio_texmode_overlay,
        Res.string.brush_studio_texmode_color_dodge,
        Res.string.brush_studio_texmode_color_burn,
        Res.string.brush_studio_texmode_linear_dodge,
        Res.string.brush_studio_texmode_linear_burn,
        Res.string.brush_studio_texmode_hard_mix_photoshop,
        Res.string.brush_studio_texmode_hard_mix_softer_photoshop,
        Res.string.brush_studio_texmode_height,
        Res.string.brush_studio_texmode_linear_height,
        Res.string.brush_studio_texmode_height_photoshop,
        Res.string.brush_studio_texmode_linear_height_photoshop,
    )
    val curCode = textureMode?.value?.coerceIn(0, texModes.lastIndex)

    StudioCard {
        StudioSwitchItem(
            label = stringResource(Res.string.brush_studio_tex_enable),
            checked = textureEnabled.value,
            textMain = textMain,
        ) { textureEnabled.change(it) }
    }

    if (textureEnabled.value) {
        StudioGroupCard(stringResource(Res.string.brush_studio_pattern_title)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val previewInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .pressScale(previewInteraction)
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.md))
                        .background(RevoTheme.colors.panelHi)
                        .clickable(interactionSource = previewInteraction, indication = null) { onOpenPatternPicker() }
                        .padding(3.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BrushAssetCheckerboard(
                        Modifier.fillMaxSize().clip(RevoSmoothCornerShape(RevoTheme.corners.sm)), tip = false,
                    )
                    thumbnail()
                }

                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        patternName ?: stringResource(Res.string.brush_studio_pattern_default),
                        color = textMain,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (customPattern) {
                            stringResource(Res.string.brush_studio_tip_custom_tag)
                        } else {
                            stringResource(Res.string.brush_studio_tip_builtin_tag)
                        },
                        color = textSub,
                        fontSize = 11.sp,
                    )
                }

                val chooseInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .pressScale(chooseInteraction)
                        .clip(RevoSmoothCornerShape(RevoTheme.corners.sm))
                        .background(RevoTheme.colors.panelHi)
                        .clickable(interactionSource = chooseInteraction, indication = null) { onOpenPatternPicker() }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(stringResource(Res.string.brush_studio_pattern_choose), color = textMain, fontSize = 11.5.sp)
                }
            }

            StudioInnerDivider()

            if (curCode != null) {
                StudioSelectorRow(
                    label = stringResource(Res.string.brush_studio_tex_blend_mode),
                    valueText = stringResource(texModes[curCode]),
                    textMain = textMain,
                    textSub = textSub,
                    onClick = { showTexModePicker = true },
                )
            }

            slider(stringResource(Res.string.brush_studio_tex_scale), textureScale, 0.2, 4.0, "%")
            slider(stringResource(Res.string.brush_studio_tex_strength), textureStrength, 0.0, 1.0, "%")
        }

        StudioGroupCard(stringResource(Res.string.brush_studio_tex_adjustments)) {
            if (textureStrengthPressureMin != null) {
                val pressureDepth = textureStrengthPressureMin.value >= 0.0
                StudioSwitchItem(
                    label = stringResource(Res.string.brush_studio_tex_depth_pressure),
                    checked = pressureDepth,
                    textMain = textMain,
                ) { enabled ->
                    textureStrengthPressureMin.change(if (enabled) 0.0 else -1.0)
                }
                if (pressureDepth) {
                    slider(
                        stringResource(Res.string.brush_studio_tex_depth_min),
                        textureStrengthPressureMin, 0.0, 1.0, "%",
                    )
                }

                StudioInnerDivider()
            }

            StudioSwitchItem(
                label = stringResource(Res.string.brush_studio_tex_invert),
                checked = textureInvert.value,
                textMain = textMain,
            ) { textureInvert.change(it) }
            if (textureSoft != null) {
                StudioSwitchItem(
                    label = stringResource(Res.string.brush_studio_tex_soft),
                    checked = textureSoft.value,
                    textMain = textMain,
                ) { textureSoft.change(it) }
            }

            StudioInnerDivider()

            slider(stringResource(Res.string.brush_studio_tex_brightness), textureBrightness, -1.0, 1.0, "%")
            slider(stringResource(Res.string.brush_studio_tex_contrast), textureContrast, 0.0, 2.0, "%")
        }
    }

    if (showTexModePicker && textureMode != null && curCode != null) {
        val opts = texModes.mapIndexed { code, res ->
            StudioPickerOption(
                id = code.toString(),
                label = stringResource(res),
                subtitle = com.reverie.paint.model.brushTextureModes[code],
            )
        }
        StudioOptionPickerDialog(
            title = stringResource(Res.string.brush_studio_tex_blend_mode),
            options = opts,
            selectedId = curCode.toString(),
            onSelect = { codeStr ->
                codeStr.toIntOrNull()?.let { textureMode.change(it) }
            },
            onDismiss = { showTexModePicker = false },
        )
    }
}

@Composable
fun PaintingMaskBlend(mode: BrushValue<String>) {
    val textMain = RevoTheme.colors.text
    val textSub = RevoTheme.colors.subText
    var showMaskBlendPicker by remember { mutableStateOf(false) }

    val maskingModes = listOf(
        "multiply" to Res.string.brush_studio_blend_multiply,
        "darken" to Res.string.brush_studio_blend_darken,
        "overlay" to Res.string.brush_studio_blend_overlay,
        "dodge" to Res.string.brush_studio_blend_dodge,
        "burn" to Res.string.brush_studio_blend_burn,
        "linear_dodge" to Res.string.brush_studio_blend_linear_dodge,
        "linear_burn" to Res.string.brush_studio_blend_linear_burn,
        "hard_mix_photoshop" to Res.string.brush_studio_blend_hard_mix_ps,
        "hard_mix_softer_photoshop" to Res.string.brush_studio_blend_hard_mix_softer_ps,
        "subtract" to Res.string.brush_studio_blend_subtract,
    )
    val curMaskModeRes = maskingModes.firstOrNull { it.first == mode.value }?.second
        ?: Res.string.brush_studio_blend_multiply

    StudioSelectorRow(
        label = stringResource(Res.string.brush_studio_masking_mode),
        valueText = stringResource(curMaskModeRes),
        textMain = textMain,
        textSub = textSub,
        onClick = { showMaskBlendPicker = true },
    )
    if (showMaskBlendPicker) {
        val opts = maskingModes.map { (id, res) ->
            StudioPickerOption(id = id, label = stringResource(res), subtitle = id)
        }
        StudioOptionPickerDialog(
            title = stringResource(Res.string.brush_studio_masking_mode),
            options = opts,
            selectedId = mode.value,
            onSelect = { mode.change(it) },
            onDismiss = { showMaskBlendPicker = false },
        )
    }
}


@Composable
fun PaintingMaskGeometry(
    maskingSizeRatio: BrushValue<Double>,
    maskingSpacing: BrushValue<Double>,
    maskingAngle: BrushValue<Double>,
    maskingScatter: BrushValue<Double>?,
    slider: BrushValueSlider,
    softness: @Composable () -> Unit = {},
    extras: @Composable () -> Unit = {},
) {
    val title = if (maskingScatter == null) Res.string.brush_studio_geo_title
    else Res.string.brush_studio_masking_geo_section
    StudioGroupCard(stringResource(title)) {
        slider(stringResource(Res.string.brush_studio_masking_ratio), maskingSizeRatio, 0.1, 3.0, "x")
        slider(stringResource(Res.string.brush_studio_masking_spacing), maskingSpacing, 0.02, 1.5, "%")
        softness()
        slider(stringResource(Res.string.brush_studio_masking_angle), maskingAngle, 0.0, 360.0, "°")
        if (maskingScatter != null) {
            slider(stringResource(Res.string.brush_studio_masking_scatter), maskingScatter, 0.0, 1.0, "%")
        }
        extras()
    }
}

@Composable
fun PaintingBrushPrecision(level: BrushValue<Int>, automatic: BrushValue<Boolean>) {
    val textMain = RevoTheme.colors.text
    val textSub = RevoTheme.colors.subText
    Column {
        StudioSegmentedRow(
            label = stringResource(Res.string.brush_studio_precision_level),
            options = (1..5).map { it to it.toString() },
            selected = level.value.coerceIn(1, 5),
            textMain = textMain,
            textSub = textSub,
            onSelect = { level.change(it) },
        )
        StudioSwitchItem(
            label = stringResource(Res.string.brush_studio_precision_auto),
            checked = automatic.value,
            textMain = textMain,
        ) { automatic.change(it) }
    }
}
