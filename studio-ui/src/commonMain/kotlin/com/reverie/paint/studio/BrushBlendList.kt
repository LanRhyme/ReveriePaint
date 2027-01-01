/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.studio

import com.reverie.paint.model.BrushCompositeIds
import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.StringResource

data class BrushBlendEntry(
    val id: String,
    val labelRes: StringResource,
    val englishName: String,
    val isBrushSpecial: Boolean = false,
    /** 画笔层不可用 (整块目标的 Porter-Duff 合成, issue #260): 属性行显示"画笔不适用" */
    val isBrushUnsupported: Boolean = false,
    val hintRes: StringResource? = null,
)

data class BrushBlendCategory(
    val id: String,
    val labelRes: StringResource,
    val entries: List<BrushBlendEntry>,
)

/**
 * 全量 Krita RGB8 笔刷混合模式表（14 个分类，共 132 项，对应 `KoCompositeOps.h` 实际编译注册的 op）。
 * 排除仅用于 HDR 浮点的 `*_hdr`、仅 lcms2 的 `bumpmap` 与由独立橡皮开关控制的 `erase`。
 */
val BRUSH_BLEND_CATEGORIES: List<BrushBlendCategory> = listOf(
    BrushBlendCategory(
        id = "brush",
        labelRes = Res.string.blend_cat_brush,
        entries = listOf(
            BrushBlendEntry("normal", Res.string.blend_normal, "Normal"),
            BrushBlendEntry("dissolve", Res.string.blend_dissolve, "Dissolve"),
            BrushBlendEntry(
                "behind", Res.string.blend_behind,
                "Behind", isBrushSpecial = true, hintRes = Res.string.blend_hint_behind,
            ),
            BrushBlendEntry(
                "greater", Res.string.blend_greater,
                "Greater", isBrushSpecial = true, hintRes = Res.string.blend_hint_greater,
            ),
            BrushBlendEntry(
                "alphadarken", Res.string.blend_alphadarken,
                "Alpha Darken", isBrushSpecial = true, hintRes = Res.string.blend_hint_alphadarken,
            ),
            BrushBlendEntry(
                "marker", Res.string.blend_marker,
                "Marker", isBrushSpecial = true, hintRes = Res.string.blend_hint_marker,
            ),
            // 以下三种是作用于整块目标的 Porter-Duff 合成, 画笔层无逐 dab 语义 (issue #260):
            // 仍保留条目以正确显示旧预设, 但选择器隐藏、下发引擎前降级, 属性行标「画笔不适用」
            BrushBlendEntry(
                "copy", Res.string.blend_copy,
                "Copy", isBrushUnsupported = true, hintRes = Res.string.blend_hint_copy,
            ),
            BrushBlendEntry(
                "destination-in", Res.string.blend_destination_in,
                "Destination In", isBrushUnsupported = true, hintRes = Res.string.blend_hint_destination_in,
            ),
            BrushBlendEntry(
                "destination-atop", Res.string.blend_destination_atop,
                "Destination Atop", isBrushUnsupported = true, hintRes = Res.string.blend_hint_destination_atop,
            ),
        ),
    ),
    BrushBlendCategory(
        id = "darken",
        labelRes = Res.string.blend_cat_darken,
        entries = listOf(
            BrushBlendEntry("darken", Res.string.blend_darken, "Darken"),
            BrushBlendEntry("multiply", Res.string.blend_multiply, "Multiply"),
            BrushBlendEntry("burn", Res.string.blend_color_burn, "Color Burn"),
            BrushBlendEntry("linear_burn", Res.string.blend_linear_burn, "Linear Burn"),
            BrushBlendEntry("darker color", Res.string.blend_darker_color, "Darker Color"),
            BrushBlendEntry("gamma_dark", Res.string.blend_gamma_dark, "Gamma Dark"),
            BrushBlendEntry("easy burn", Res.string.blend_easy_burn, "Easy Burn"),
            BrushBlendEntry("shade_ifs_illusions", Res.string.blend_shade_ifs_illusions, "Shade (IFS Illusions)"),
            BrushBlendEntry(
                "fog_darken_ifs_illusions", Res.string.blend_fog_darken_ifs_illusions,
                "Fog Darken (IFS Illusions)",
            ),
        ),
    ),
    BrushBlendCategory(
        id = "lighten",
        labelRes = Res.string.blend_cat_lighten,
        entries = listOf(
            BrushBlendEntry("lighten", Res.string.blend_lighten, "Lighten"),
            BrushBlendEntry("screen", Res.string.blend_screen, "Screen"),
            BrushBlendEntry("dodge", Res.string.blend_color_dodge, "Color Dodge"),
            BrushBlendEntry("linear_dodge", Res.string.blend_linear_dodge, "Linear Dodge"),
            BrushBlendEntry("add", Res.string.blend_add, "Add"),
            BrushBlendEntry("lighter color", Res.string.blend_lighter_color, "Lighter Color"),
            BrushBlendEntry("luminosity_sai", Res.string.blend_luminosity_sai, "Luminosity/Shine (SAI)"),
            BrushBlendEntry("gamma_light", Res.string.blend_gamma_light, "Gamma Light"),
            BrushBlendEntry("gamma_illumination", Res.string.blend_gamma_illumination, "Gamma Illumination"),
            BrushBlendEntry("easy dodge", Res.string.blend_easy_dodge, "Easy Dodge"),
            BrushBlendEntry("tint_ifs_illusions", Res.string.blend_tint_ifs_illusions, "Tint (IFS Illusions)"),
            BrushBlendEntry(
                "fog_lighten_ifs_illusions", Res.string.blend_fog_lighten_ifs_illusions,
                "Fog Lighten (IFS Illusions)",
            ),
        ),
    ),
    BrushBlendCategory(
        id = "contrast",
        labelRes = Res.string.blend_cat_contrast,
        entries = listOf(
            BrushBlendEntry("overlay", Res.string.blend_overlay, "Overlay"),
            BrushBlendEntry("soft_light", Res.string.blend_soft_light, "Soft Light (Photoshop)"),
            BrushBlendEntry("soft_light_svg", Res.string.blend_soft_light_svg, "Soft Light (SVG)"),
            BrushBlendEntry(
                "soft_light_pegtop_delphi", Res.string.blend_soft_light_pegtop_delphi,
                "Soft Light (Pegtop-Delphi)",
            ),
            BrushBlendEntry(
                "soft_light_ifs_illusions", Res.string.blend_soft_light_ifs_illusions,
                "Soft Light (IFS Illusions)",
            ),
            BrushBlendEntry("hard_light", Res.string.blend_hard_light, "Hard Light"),
            BrushBlendEntry("vivid_light", Res.string.blend_vivid_light, "Vivid Light"),
            BrushBlendEntry("linear light", Res.string.blend_linear_light, "Linear Light"),
            BrushBlendEntry("pin_light", Res.string.blend_pin_light, "Pin Light"),
            BrushBlendEntry("hard mix", Res.string.blend_hard_mix, "Hard Mix"),
            BrushBlendEntry("hard_mix_photoshop", Res.string.blend_hard_mix_photoshop, "Hard Mix (Photoshop)"),
            BrushBlendEntry(
                "hard_mix_softer_photoshop", Res.string.blend_hard_mix_softer_photoshop,
                "Hard Mix Softer (Photoshop)",
            ),
            BrushBlendEntry("hard overlay", Res.string.blend_hard_overlay, "Hard Overlay"),
            BrushBlendEntry("flat_light", Res.string.blend_flat_light, "Flat Light"),
            BrushBlendEntry("super_light", Res.string.blend_super_light, "Super Light"),
            BrushBlendEntry("pnorm_a", Res.string.blend_pnorm_a, "P-Norm A"),
            BrushBlendEntry("pnorm_b", Res.string.blend_pnorm_b, "P-Norm B"),
        ),
    ),
    BrushBlendCategory(
        id = "negative",
        labelRes = Res.string.blend_cat_negative,
        entries = listOf(
            BrushBlendEntry("diff", Res.string.blend_difference, "Difference"),
            BrushBlendEntry("exclusion", Res.string.blend_exclusion, "Exclusion"),
            BrushBlendEntry("subtract", Res.string.blend_subtract, "Subtract"),
            BrushBlendEntry("inverse_subtract", Res.string.blend_inverse_subtract, "Inverse Subtract"),
            BrushBlendEntry("divide", Res.string.blend_divide, "Divide"),
            BrushBlendEntry("equivalence", Res.string.blend_equivalence, "Equivalence"),
            BrushBlendEntry("additive_subtractive", Res.string.blend_additive_subtractive, "Additive Subtractive"),
            BrushBlendEntry("arc_tangent", Res.string.blend_arc_tangent, "Arc Tangent"),
            BrushBlendEntry("negation", Res.string.blend_negation, "Negation"),
            BrushBlendEntry("grain_extract", Res.string.blend_grain_extract, "Grain Extract"),
        ),
    ),
    BrushBlendCategory(
        id = "mix",
        labelRes = Res.string.blend_cat_mix,
        entries = listOf(
            BrushBlendEntry("grain_merge", Res.string.blend_grain_merge, "Grain Merge"),
            BrushBlendEntry("allanon", Res.string.blend_allanon, "Allanon"),
            BrushBlendEntry("parallel", Res.string.blend_parallel, "Parallel"),
            BrushBlendEntry("geometric_mean", Res.string.blend_geometric_mean, "Geometric Mean"),
            BrushBlendEntry("interpolation", Res.string.blend_interpolation, "Interpolation"),
            BrushBlendEntry("interpolation 2x", Res.string.blend_interpolation_2x, "Interpolation 2X"),
            BrushBlendEntry("penumbra a", Res.string.blend_penumbra_a, "Penumbra A"),
            BrushBlendEntry("penumbra b", Res.string.blend_penumbra_b, "Penumbra B"),
            BrushBlendEntry("penumbra c", Res.string.blend_penumbra_c, "Penumbra C"),
            BrushBlendEntry("penumbra d", Res.string.blend_penumbra_d, "Penumbra D"),
            BrushBlendEntry("lambert_lighting", Res.string.blend_lambert_lighting, "Lambert Lighting"),
            BrushBlendEntry(
                "lambert_lighting_gamma2.2", Res.string.blend_lambert_lighting_gamma22,
                "Lambert Lighting (Gamma 2.2)",
            ),
            BrushBlendEntry("glow", Res.string.blend_glow, "Glow"),
        ),
    ),
    BrushBlendCategory(
        id = "quadratic",
        labelRes = Res.string.blend_cat_quadratic,
        entries = listOf(
            BrushBlendEntry("reflect", Res.string.blend_reflect, "Reflect"),
            BrushBlendEntry("freeze", Res.string.blend_freeze, "Freeze"),
            BrushBlendEntry("heat", Res.string.blend_heat, "Heat"),
            BrushBlendEntry("glow_heat", Res.string.blend_glow_heat, "Glow-Heat"),
            BrushBlendEntry("heat_glow", Res.string.blend_heat_glow, "Heat-Glow"),
            BrushBlendEntry("reflect_freeze", Res.string.blend_reflect_freeze, "Reflect-Freeze"),
            BrushBlendEntry("freeze_reflect", Res.string.blend_freeze_reflect, "Freeze-Reflect"),
            BrushBlendEntry("heat_glow_freeze_reflect_hybrid", Res.string.blend_fhyrd, "Fhyrd Hybrid"),
        ),
    ),
    BrushBlendCategory(
        id = "hsy",
        labelRes = Res.string.blend_cat_hsy,
        entries = listOf(
            BrushBlendEntry("hue", Res.string.blend_hue, "Hue"),
            BrushBlendEntry("saturation", Res.string.blend_saturation, "Saturation"),
            BrushBlendEntry("color", Res.string.blend_color, "Color"),
            BrushBlendEntry("luminize", Res.string.blend_luminosity, "Luminosity"),
            BrushBlendEntry("tint", Res.string.blend_tint, "Tint"),
            BrushBlendEntry("inc_saturation", Res.string.blend_inc_saturation, "Increase Saturation"),
            BrushBlendEntry("dec_saturation", Res.string.blend_dec_saturation, "Decrease Saturation"),
            BrushBlendEntry("inc_luminosity", Res.string.blend_inc_luminosity, "Increase Luminosity"),
            BrushBlendEntry("dec_luminosity", Res.string.blend_dec_luminosity, "Decrease Luminosity"),
        ),
    ),
    BrushBlendCategory(
        id = "hsl",
        labelRes = Res.string.blend_cat_hsl,
        entries = listOf(
            BrushBlendEntry("hue_hsl", Res.string.blend_hue_hsl, "Hue (HSL)"),
            BrushBlendEntry("saturation_hsl", Res.string.blend_saturation_hsl, "Saturation (HSL)"),
            BrushBlendEntry("color_hsl", Res.string.blend_color_hsl, "Color (HSL)"),
            BrushBlendEntry("lightness", Res.string.blend_lightness, "Lightness (HSL)"),
            BrushBlendEntry("inc_saturation_hsl", Res.string.blend_inc_saturation_hsl, "Increase Saturation (HSL)"),
            BrushBlendEntry("dec_saturation_hsl", Res.string.blend_dec_saturation_hsl, "Decrease Saturation (HSL)"),
            BrushBlendEntry("inc_lightness", Res.string.blend_inc_lightness, "Increase Lightness"),
            BrushBlendEntry("dec_lightness", Res.string.blend_dec_lightness, "Decrease Lightness"),
        ),
    ),
    BrushBlendCategory(
        id = "hsv",
        labelRes = Res.string.blend_cat_hsv,
        entries = listOf(
            BrushBlendEntry("hue_hsv", Res.string.blend_hue_hsv, "Hue (HSV)"),
            BrushBlendEntry("saturation_hsv", Res.string.blend_saturation_hsv, "Saturation (HSV)"),
            BrushBlendEntry("color_hsv", Res.string.blend_color_hsv, "Color (HSV)"),
            BrushBlendEntry("value", Res.string.blend_value, "Value (HSV)"),
            BrushBlendEntry("inc_saturation_hsv", Res.string.blend_inc_saturation_hsv, "Increase Saturation (HSV)"),
            BrushBlendEntry("dec_saturation_hsv", Res.string.blend_dec_saturation_hsv, "Decrease Saturation (HSV)"),
            BrushBlendEntry("inc_value", Res.string.blend_inc_value, "Increase Value"),
            BrushBlendEntry("dec_value", Res.string.blend_dec_value, "Decrease Value"),
        ),
    ),
    BrushBlendCategory(
        id = "hsi",
        labelRes = Res.string.blend_cat_hsi,
        entries = listOf(
            BrushBlendEntry("hue_hsi", Res.string.blend_hue_hsi, "Hue (HSI)"),
            BrushBlendEntry("saturation_hsi", Res.string.blend_saturation_hsi, "Saturation (HSI)"),
            BrushBlendEntry("color_hsi", Res.string.blend_color_hsi, "Color (HSI)"),
            BrushBlendEntry("intensity", Res.string.blend_intensity, "Intensity (HSI)"),
            BrushBlendEntry("inc_saturation_hsi", Res.string.blend_inc_saturation_hsi, "Increase Saturation (HSI)"),
            BrushBlendEntry("dec_saturation_hsi", Res.string.blend_dec_saturation_hsi, "Decrease Saturation (HSI)"),
            BrushBlendEntry("inc_intensity", Res.string.blend_inc_intensity, "Increase Intensity"),
            BrushBlendEntry("dec_intensity", Res.string.blend_dec_intensity, "Decrease Intensity"),
        ),
    ),
    BrushBlendCategory(
        id = "misc",
        labelRes = Res.string.blend_cat_misc,
        entries = listOf(
            BrushBlendEntry("tangent_normalmap", Res.string.blend_tangent_normalmap, "Tangent Normalmap"),
            BrushBlendEntry("combine_normal", Res.string.blend_combine_normal, "Combine Normal"),
            BrushBlendEntry("copy_red", Res.string.blend_copy_red, "Copy Red"),
            BrushBlendEntry("copy_green", Res.string.blend_copy_green, "Copy Green"),
            BrushBlendEntry("copy_blue", Res.string.blend_copy_blue, "Copy Blue"),
        ),
    ),
    BrushBlendCategory(
        id = "modulo",
        labelRes = Res.string.blend_cat_modulo,
        entries = listOf(
            BrushBlendEntry("modulo", Res.string.blend_modulo, "Modulo"),
            BrushBlendEntry("modulo_continuous", Res.string.blend_modulo_continuous, "Modulo Continuous"),
            BrushBlendEntry("divisive_modulo", Res.string.blend_divisive_modulo, "Divisive Modulo"),
            BrushBlendEntry(
                "divisive_modulo_continuous", Res.string.blend_divisive_modulo_continuous,
                "Divisive Modulo Continuous",
            ),
            BrushBlendEntry("modulo_shift", Res.string.blend_modulo_shift, "Modulo Shift"),
            BrushBlendEntry(
                "modulo_shift_continuous", Res.string.blend_modulo_shift_continuous,
                "Modulo Shift Continuous",
            ),
        ),
    ),
    BrushBlendCategory(
        id = "binary",
        labelRes = Res.string.blend_cat_binary,
        entries = listOf(
            BrushBlendEntry("xor", Res.string.blend_xor, "XOR"),
            BrushBlendEntry("or", Res.string.blend_or, "OR"),
            BrushBlendEntry("and", Res.string.blend_and, "AND"),
            BrushBlendEntry("nand", Res.string.blend_nand, "NAND"),
            BrushBlendEntry("nor", Res.string.blend_nor, "NOR"),
            BrushBlendEntry("xnor", Res.string.blend_xnor, "XNOR"),
            BrushBlendEntry("implication", Res.string.blend_implication, "Implication"),
            BrushBlendEntry("not_implication", Res.string.blend_not_implication, "Not Implication"),
            BrushBlendEntry("converse", Res.string.blend_converse, "Converse"),
            BrushBlendEntry("not_converse", Res.string.blend_not_converse, "Not Converse"),
        ),
    ),
)

val BRUSH_BLEND_QUICK_IDS: List<String> = listOf(
    "normal", "multiply", "screen", "overlay", "linear_dodge",
    "behind", "greater", "alphadarken", "marker", "color",
)

val BRUSH_BLEND_ALL: List<BrushBlendEntry> = BRUSH_BLEND_CATEGORIES.flatMap { it.entries }

/** Use one catalog for category tabs, quick picks and search. Native Krita exposes the full brush list. */
internal fun brushBlendCategories(available: Set<String>?): List<BrushBlendCategory> =
    BRUSH_BLEND_CATEGORIES.mapNotNull { category ->
        val entries = category.entries.filter {
            it.id !in BrushCompositeIds.STROKE_UNSUPPORTED && (available == null || it.id in available)
        }
        if (entries.isEmpty()) null else category.copy(entries = entries)
    }

/** 兼容现有 (id, labelRes) 索引视图：BrushStudioTabs / BrushPropertyPage / 单元测试共用。 */
val BRUSH_BLEND_IDS: List<Pair<String, StringResource>> = BRUSH_BLEND_ALL.map { it.id to it.labelRes }

private val BRUSH_BLEND_BY_ID: Map<String, BrushBlendEntry> = BRUSH_BLEND_ALL.associateBy { it.id }

fun findBrushBlendEntry(id: String): BrushBlendEntry? =
    BRUSH_BLEND_BY_ID[BrushCompositeIds.canonical(id)]
