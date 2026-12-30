// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.PaintOpIds
import com.reverie.paint.model.isBrushTipAsset

/** Typed limits for the scalar rows in the desktop preset protocol. Keep keys stable in saved overrides. */
enum class PresetField(
    private val low: Float = 0f, private val high: Float = 1f, private val integral: Boolean = false,
) {
    Engine, PaintingMode(1f, 2f, true), Composite, Eraser(integral = true),
    Texture(integral = true), Pattern, TextureMode(0f, 15f, true), TextureScale(.2f, 4f),
    TextureStrength, TextureMinimum(-1f, 1f), TextureInvert(integral = true), TextureSoft(integral = true),
    TextureBrightness(-1f, 1f), TextureContrast(0f, 2f),
    SmudgeMode(integral = true), SmearAlpha(integral = true), SmudgeOverlay(integral = true),
    SmudgeNew(integral = true), SmudgeLength, ColorRate, SmudgeRadius(0f, 3f), PaintThickness,
    ThicknessMode(1f, 2f, true),
    ColorSource, SecondaryMix, PressureMix(integral = true), ColorDarken, HueJitter, SatJitter, ValJitter,
    Precision(1f, 5f, true), AutoPrecision(integral = true),
    Tip, TipShape(integral = true), TipFade, TipFlipX(integral = true), TipFlipY(integral = true),
    TipMask(0f, 2f, true), TipSpikes(2f, 20f, true), TipSoftness(.1f, 1f), TipDensity, TipRandomness,
    TipAntiAlias(integral = true), TipApplication(0f, 3f, true), TipLightness, TipRatio(.05f, 1f),
    StrokeAuto(integral = true), StrokeIsotropic(integral = true), StrokeAxisX(integral = true), SizeJitter,
    SpeedSize, Airbrush(integral = true), AirbrushRate(10f, 120f),
    TipRotation(0f, 360f), TipJitter, TipScatter, TipSharpness, TipSharpnessSoftness(0f, 100f, true),
    MaskMode, MaskRatio(.1f, 3f), MaskSpacing(.02f, 1.5f), MaskAngle(0f, 360f), MaskScatter,
    MaskTip, MaskShape(integral = true), MaskFade, MaskSoftness, MaskAxisX(integral = true),
    MaskFlipX(integral = true), MaskFlipY(integral = true);

    internal val tab: StudioTab
        get() = when (this) {
            PaintingMode, Composite, Eraser -> StudioTab.GENERAL
            Texture, Pattern, TextureMode, TextureScale, TextureStrength, TextureMinimum,
            TextureInvert, TextureSoft, TextureBrightness, TextureContrast -> StudioTab.TEXTURE
            SmudgeMode, SmearAlpha, SmudgeOverlay, SmudgeNew, SmudgeLength, ColorRate,
            SmudgeRadius, PaintThickness, ThicknessMode -> StudioTab.COLOR
            ColorSource, SecondaryMix, PressureMix, ColorDarken, HueJitter, SatJitter, ValJitter -> StudioTab.COLOR
            Engine, Precision, AutoPrecision -> StudioTab.PRESET
            Tip, TipShape, TipFade, TipFlipX, TipFlipY, TipMask, TipSpikes, TipSoftness, TipDensity, TipRandomness,
            TipAntiAlias, TipApplication, TipLightness, TipRatio, TipRotation, TipJitter,
            TipSharpness, TipSharpnessSoftness -> StudioTab.TIP
            StrokeAuto, StrokeIsotropic, StrokeAxisX, TipScatter, SizeJitter,
            SpeedSize, Airbrush, AirbrushRate -> StudioTab.STROKE
            MaskMode, MaskRatio, MaskSpacing, MaskAngle, MaskScatter,
            MaskTip, MaskShape, MaskFade, MaskSoftness, MaskAxisX, MaskFlipX, MaskFlipY -> StudioTab.MASKING
        }

    internal fun accepts(value: String): Boolean = when (this) {
        Composite -> findBrushBlendEntry(value)?.let { !it.isBrushUnsupported && it.id == value } == true
        Engine -> value in presetEngines
        ColorSource -> brushColorSources.any { it.first == value }
        MaskMode -> value in maskBlendIds
        Tip, MaskTip -> value == "auto" || isBrushTipAsset(value)
        Pattern -> value.length in 1..255 && value.none { it.isISOControl() || it == '/' || it == '\\' } &&
            (value.endsWith(".pat") || value.endsWith(".png"))
        else -> {
            val n = value.toFloatOrNull()
            n != null && n in low..high && (!integral || n.toInt().toString() == value) &&
                (this != TextureMinimum || n == -1f || n >= 0f)
        }
    }
}

internal val presetEngines = setOf(PaintOpIds.PAINTBRUSH, PaintOpIds.COLOR_SMUDGE)

internal val maskBlendIds = listOf(
    "multiply", "darken", "overlay", "dodge", "burn", "linear_dodge", "linear_burn",
    "hard_mix_photoshop", "hard_mix_softer_photoshop", "subtract",
)

internal val colorStrengthFields = mapOf(
    "Darken" to PresetField.ColorDarken,
    "h" to PresetField.HueJitter,
    "s" to PresetField.SatJitter,
    "v" to PresetField.ValJitter,
)

internal val smudgeDynamicsKeys = setOf("SmudgeRate", "ColorRate", "SmudgeRadius", "PaintThickness")
