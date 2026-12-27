// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

/** Typed limits for the scalar rows in the desktop preset protocol. Keep keys stable in saved overrides. */
internal enum class PresetField(
    private val low: Float = 0f, private val high: Float = 1f, private val integral: Boolean = false,
) {
    Composite, Eraser(integral = true),
    Texture(integral = true), Pattern, TextureMode(0f, 15f, true), TextureScale(.2f, 4f),
    TextureStrength, TextureMinimum(-1f, 1f), TextureInvert(integral = true), TextureSoft(integral = true),
    TextureBrightness(-1f, 1f), TextureContrast(0f, 2f),
    SmudgeMode(integral = true), SmearAlpha(integral = true), SmudgeOverlay(integral = true),
    SmudgeNew(integral = true), SmudgeLength, ColorRate, SmudgeRadius(0f, 3f), PaintThickness,
    ThicknessMode(1f, 2f, true),
    Precision(1f, 5f, true), AutoPrecision(integral = true),
    MaskMode, MaskRatio(.1f, 3f), MaskSpacing(.02f, 1.5f), MaskAngle(0f, 360f), MaskScatter;

    val tab: StudioTab
        get() = when (this) {
            Composite, Eraser -> StudioTab.GENERAL
            Texture, Pattern, TextureMode, TextureScale, TextureStrength, TextureMinimum,
            TextureInvert, TextureSoft, TextureBrightness, TextureContrast -> StudioTab.TEXTURE
            SmudgeMode, SmearAlpha, SmudgeOverlay, SmudgeNew, SmudgeLength, ColorRate,
            SmudgeRadius, PaintThickness, ThicknessMode -> StudioTab.COLOR
            Precision, AutoPrecision -> StudioTab.PRESET
            MaskMode, MaskRatio, MaskSpacing, MaskAngle, MaskScatter -> StudioTab.MASKING
        }

    fun accepts(value: String): Boolean = when (this) {
        Composite -> findBrushBlendEntry(value)?.let { !it.isBrushUnsupported && it.id == value } == true
        MaskMode -> value in maskBlendIds
        Pattern -> value.length in 1..255 && value.none { it.isISOControl() || it == '/' || it == '\\' } &&
            (value.endsWith(".pat") || value.endsWith(".png"))
        else -> {
            val n = value.toFloatOrNull()
            n != null && n in low..high && (!integral || n.toInt().toString() == value) &&
                (this != TextureMinimum || n == -1f || n >= 0f)
        }
    }
}

internal val maskBlendIds = listOf(
    "multiply", "darken", "overlay", "dodge", "burn", "linear_dodge", "linear_burn",
    "hard_mix_photoshop", "hard_mix_softer_photoshop", "subtract",
)

internal val smudgeDynamicsKeys = setOf("SmudgeRate", "ColorRate", "SmudgeRadius", "PaintThickness")
