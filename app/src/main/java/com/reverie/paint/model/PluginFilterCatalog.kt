/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginFilterCatalog.kt - 插件可见的内置滤镜目录 (纯数据, 无 Android 运行时依赖)
 *
 * 由 ui/painting/layers 的滤镜页目录 (FILTER_CATEGORY_DEFS) 与滤镜面板参数定义
 * (filterParamDefinitions) 生成; 滤镜增删或参数范围变更时必须同步本表。
 */
package com.reverie.paint.model

import androidx.annotation.StringRes
import com.reverie.paint.R

data class PluginFilterParamMeta(
    val slot: Int,
    @StringRes val nameRes: Int,
    val min: Float,
    val max: Float,
    val unit: String,
)

data class PluginFilterMeta(
    val id: Int,
    @StringRes val nameRes: Int,
    @StringRes val descRes: Int,
    val categoryId: String,
    val hasSliders: Boolean,
    val params: List<PluginFilterParamMeta>,
)

/** 内置滤镜 id 值域 (与 C++ registerReverieRegistryFilters 注册的 reverie-f0..35 一致) */
internal const val PLUGIN_FILTER_ID_MAX = 35

internal val PLUGIN_FILTER_CATALOG: List<PluginFilterMeta> = listOf(
    PluginFilterMeta(
        id = 0,
        nameRes = R.string.filter_name_hsv,
        descRes = R.string.filter_desc_hsv,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_hue, -180.0f, 180.0f, "°"),
            PluginFilterParamMeta(1, R.string.filter_param_sat, 0.0f, 2.0f, ""),
            PluginFilterParamMeta(2, R.string.filter_param_bright, 0.0f, 2.0f, ""),
            PluginFilterParamMeta(3, R.string.filter_param_contrast, 0.0f, 2.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 35,
        nameRes = R.string.filter_name_hsl,
        descRes = R.string.filter_desc_hsl,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_hue, -180.0f, 180.0f, "°"),
            PluginFilterParamMeta(1, R.string.filter_param_sat, 0.0f, 2.0f, ""),
            PluginFilterParamMeta(2, R.string.filter_param_bright, 0.0f, 2.0f, ""),
            PluginFilterParamMeta(3, R.string.filter_param_contrast, 0.0f, 2.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 13,
        nameRes = R.string.filter_name_curves,
        descRes = R.string.filter_desc_curves,
        categoryId = "color",
        hasSliders = true,
        params = emptyList(),
    ),
    PluginFilterMeta(
        id = 14,
        nameRes = R.string.filter_name_levels,
        descRes = R.string.filter_desc_levels,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_level_black, 0.0f, 254.0f, ""),
            PluginFilterParamMeta(1, R.string.filter_param_level_white, 1.0f, 255.0f, ""),
            PluginFilterParamMeta(2, R.string.filter_param_level_gamma, 0.1f, 3.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 28,
        nameRes = R.string.filter_name_vibrance,
        descRes = R.string.filter_desc_vibrance,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_vibrance, -100.0f, 100.0f, "%"),
        ),
    ),
    PluginFilterMeta(
        id = 1,
        nameRes = R.string.filter_name_color_balance,
        descRes = R.string.filter_desc_color_balance,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_cr, -100.0f, 100.0f, ""),
            PluginFilterParamMeta(1, R.string.filter_param_mg, -100.0f, 100.0f, ""),
            PluginFilterParamMeta(2, R.string.filter_param_yb, -100.0f, 100.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 15,
        nameRes = R.string.filter_name_temp_tint,
        descRes = R.string.filter_desc_temp_tint,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_temp, -100.0f, 100.0f, ""),
            PluginFilterParamMeta(1, R.string.filter_param_tint, -100.0f, 100.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 27,
        nameRes = R.string.filter_name_shadow_highlight,
        descRes = R.string.filter_desc_shadow_highlight,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_shadow_boost, 0.0f, 100.0f, "%"),
            PluginFilterParamMeta(1, R.string.filter_param_highlight_reduce, 0.0f, 100.0f, "%"),
        ),
    ),
    PluginFilterMeta(
        id = 24,
        nameRes = R.string.filter_name_exposure,
        descRes = R.string.filter_desc_exposure,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_exposure, -3.0f, 3.0f, "EV"),
            PluginFilterParamMeta(1, R.string.filter_param_gamma, 0.2f, 3.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 12,
        nameRes = R.string.filter_name_desaturate,
        descRes = R.string.filter_desc_desaturate,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_desaturate_amt, 0.0f, 100.0f, "%"),
        ),
    ),
    PluginFilterMeta(
        id = 6,
        nameRes = R.string.filter_name_invert,
        descRes = R.string.filter_desc_invert,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_invert_amt, 0.0f, 100.0f, "%"),
        ),
    ),
    PluginFilterMeta(
        id = 16,
        nameRes = R.string.filter_name_threshold,
        descRes = R.string.filter_desc_threshold,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_threshold, 1.0f, 255.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 2,
        nameRes = R.string.filter_name_gaussian_blur,
        descRes = R.string.filter_desc_gaussian_blur,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_blur_radius, 1.0f, 100.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 3,
        nameRes = R.string.filter_name_motion_blur,
        descRes = R.string.filter_desc_motion_blur,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_motion_angle, 0.0f, 360.0f, "°"),
            PluginFilterParamMeta(1, R.string.filter_param_motion_dist, 1.0f, 100.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 22,
        nameRes = R.string.filter_name_radial_blur,
        descRes = R.string.filter_desc_radial_blur,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_radial_blur_amt, 1.0f, 50.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 33,
        nameRes = R.string.filter_name_surface_blur,
        descRes = R.string.filter_desc_surface_blur,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_surface_blur_radius, 1.0f, 15.0f, "px"),
            PluginFilterParamMeta(1, R.string.filter_param_surface_blur_thresh, 5.0f, 80.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 26,
        nameRes = R.string.filter_name_defocus,
        descRes = R.string.filter_desc_defocus,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_defocus_radius, 1.0f, 50.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 18,
        nameRes = R.string.filter_name_bloom,
        descRes = R.string.filter_desc_bloom,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_bloom_intensity, 0.1f, 3.0f, ""),
            PluginFilterParamMeta(1, R.string.filter_param_bloom_radius, 1.0f, 60.0f, "px"),
            PluginFilterParamMeta(2, R.string.filter_param_bloom_thresh, 0.0f, 255.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 4,
        nameRes = R.string.filter_name_sharpen,
        descRes = R.string.filter_desc_sharpen,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_sharpen_amt, 0.1f, 5.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 19,
        nameRes = R.string.filter_name_drop_shadow,
        descRes = R.string.filter_desc_drop_shadow,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_shadow_radius, 1.0f, 40.0f, "px"),
            PluginFilterParamMeta(1, R.string.filter_param_shadow_dist, 0.0f, 50.0f, "px"),
            PluginFilterParamMeta(2, R.string.filter_param_shadow_angle, 0.0f, 360.0f, "°"),
            PluginFilterParamMeta(3, R.string.filter_param_shadow_opacity, 0.0f, 1.0f, "%"),
        ),
    ),
    PluginFilterMeta(
        id = 25,
        nameRes = R.string.filter_name_edge_glow,
        descRes = R.string.filter_desc_edge_glow,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_edge_glow_strength, 0.5f, 5.0f, ""),
            PluginFilterParamMeta(1, R.string.filter_param_edge_glow_radius, 1.0f, 30.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 8,
        nameRes = R.string.filter_name_sobel,
        descRes = R.string.filter_desc_sobel,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_sobel_strength, 0.5f, 5.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 9,
        nameRes = R.string.filter_name_emboss,
        descRes = R.string.filter_desc_emboss,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_emboss_depth, 0.5f, 10.0f, ""),
            PluginFilterParamMeta(1, R.string.filter_param_emboss_angle, 0.0f, 360.0f, "°"),
        ),
    ),
    PluginFilterMeta(
        id = 30,
        nameRes = R.string.filter_name_gradient_map,
        descRes = R.string.filter_desc_gradient_map,
        categoryId = "map",
        hasSliders = true,
        params = emptyList(),
    ),
    PluginFilterMeta(
        id = 7,
        nameRes = R.string.filter_name_lum_to_alpha,
        descRes = R.string.filter_desc_lum_to_alpha,
        categoryId = "map",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_lineart_thresh, 0.0f, 255.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 29,
        nameRes = R.string.filter_name_color_to_alpha,
        descRes = R.string.filter_desc_color_to_alpha,
        categoryId = "map",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_color_to_alpha_tol, 0.0f, 100.0f, "%"),
            PluginFilterParamMeta(1, R.string.filter_param_color_to_alpha_smooth, 0.0f, 50.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 20,
        nameRes = R.string.filter_name_lum_to_opacity,
        descRes = R.string.filter_desc_lum_to_opacity,
        categoryId = "map",
        hasSliders = true,
        params = emptyList(),
    ),
    PluginFilterMeta(
        id = 10,
        nameRes = R.string.filter_name_noise,
        descRes = R.string.filter_desc_noise,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_noise_amt, 1.0f, 100.0f, "%"),
        ),
    ),
    PluginFilterMeta(
        id = 21,
        nameRes = R.string.filter_name_oil,
        descRes = R.string.filter_desc_oil,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_oil_radius, 1.0f, 8.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 17,
        nameRes = R.string.filter_name_posterize,
        descRes = R.string.filter_desc_posterize,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_posterize_levels, 2.0f, 32.0f, "层"),
        ),
    ),
    PluginFilterMeta(
        id = 5,
        nameRes = R.string.filter_name_mosaic,
        descRes = R.string.filter_desc_mosaic,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_mosaic_size, 2.0f, 80.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 23,
        nameRes = R.string.filter_name_halftone,
        descRes = R.string.filter_desc_halftone,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_halftone_size, 4.0f, 24.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 34,
        nameRes = R.string.filter_name_scanline,
        descRes = R.string.filter_desc_scanline,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_scanline_spacing, 2.0f, 12.0f, "px"),
            PluginFilterParamMeta(1, R.string.filter_param_scanline_intensity, 0.0f, 100.0f, "%"),
        ),
    ),
    PluginFilterMeta(
        id = 11,
        nameRes = R.string.filter_name_glitch,
        descRes = R.string.filter_desc_glitch,
        categoryId = "distort",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_glitch_offset, 1.0f, 50.0f, "px"),
        ),
    ),
    PluginFilterMeta(
        id = 31,
        nameRes = R.string.filter_name_ripple,
        descRes = R.string.filter_desc_ripple,
        categoryId = "distort",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_ripple_amp, 1.0f, 30.0f, "px"),
            PluginFilterParamMeta(1, R.string.filter_param_ripple_freq, 1.0f, 50.0f, ""),
        ),
    ),
    PluginFilterMeta(
        id = 32,
        nameRes = R.string.filter_name_swirl,
        descRes = R.string.filter_desc_swirl,
        categoryId = "distort",
        hasSliders = true,
        params = listOf(
            PluginFilterParamMeta(0, R.string.filter_param_twirl_angle, -360.0f, 360.0f, "°"),
            PluginFilterParamMeta(1, R.string.filter_param_twirl_radius, 20.0f, 400.0f, "px"),
        ),
    ),
)
