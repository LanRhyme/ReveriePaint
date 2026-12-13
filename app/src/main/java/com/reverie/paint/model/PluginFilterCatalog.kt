/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * PluginFilterCatalog.kt - 插件可见的内置滤镜目录 (纯数据, 无 Android 运行时依赖)
 *
 * **slot = 引擎第几个 p** (slot 0 → p1, slot 3 → p4), 语义与取值范围以
 * `app/src/main/cpp/ReverieCoreFilterKernels.cpp` 的 `reverieApplyScalarKernel` 为准
 * (值域取内核 qBound 的上下限), 而不是 UI 滑块表 (`FilterAdjustHUD.filterParamDefinitions`,
 * 那是"滑块序", 与 p 槽不是同一套编号 —— 早期目录照抄滑块序导致 bloom/投影/颜色转透明等
 * 整条错位)。`adjustParamsOf` (ui/painting/layers/LayerFilterPreview.kt) 喂给引擎的正是这套 p 槽,
 * 目录与它逐槽对齐。
 *
 * 增删滤镜或内核 qBound 变更时必须同步本表, 并跑 `PluginFilterCatalogTest` 的 p 槽对齐断言。
 *
 * 内核"零值即默认"的坑 (插件省略参数时宿主传 0.0, 内核按下列语义解释, 不是"无效果"):
 * - 6 反相 / 12 去色: p1 <= 0 视为 100% 全量
 * - 7 提取线稿: p1 <= 0 视为门限 255
 * - 8 Sobel / 9 浮雕: p1 <= 0 用默认强度 (2.0); 25 边缘霓虹: p1 <= 0 用 2.5, p2 <= 0 用半径 8
 * - 22 径向模糊: p2/p3 <= 0 视为画布中心 (0.5)
 */
package com.reverie.paint.model

import androidx.annotation.StringRes
import com.reverie.paint.R

/**
 * 单个引擎参数槽。
 *
 * [slot] 是引擎 p 槽序号 (0 → p1); [key] 是稳定机器名 (插件按 key 认槽, 免受文案改动影响);
 * [nameRes] 为 0 表示该槽没有现成文案资源 (UI 滑块表里没有的附加槽), 宿主用 [key] 兜底显示。
 */
data class PluginFilterParamMeta(
    val slot: Int,
    @StringRes val nameRes: Int,
    val min: Float,
    val max: Float,
    val unit: String,
    val key: String,
)

data class PluginFilterMeta(
    val id: Int,
    @StringRes val nameRes: Int,
    @StringRes val descRes: Int,
    val categoryId: String,
    val hasSliders: Boolean,
    /**
     * 该滤镜的正规形态需要 LUT (13 曲线 / 30 渐变映射):
     * - `filter.applyType` 对这类 id 直接报错 (30 没有标量内核, 走 default 是空操作;
     *   13 的标量内核只是三点近似, 与 UI 曲线编辑器语义不同)
     * - `adjust.create` / `adjust.set` 必须带 [lutBytes] 字节的 `lut`
     */
    val requiresLut: Boolean = false,
    /** requiresLut 时必须提供的 LUT 字节数 (13 = 768 曲线 R/G/B / 30 = 1024 渐变映射); 0 = 不需要 */
    val lutBytes: Int = 0,
    val params: List<PluginFilterParamMeta>,
)

/** 内置滤镜 id 值域 (与 C++ registerReverieRegistryFilters 注册的 reverie-f0..35 一致) */
internal const val PLUGIN_FILTER_ID_MAX = 35

/** 曲线 LUT 字节数 (R/G/B 各 256) */
internal const val PLUGIN_CURVES_LUT_BYTES = 768

/** 渐变映射 LUT 字节数 (256 x ARGB32) */
internal const val PLUGIN_GRADIENT_MAP_LUT_BYTES = 1024

private fun p(
    slot: Int,
    @StringRes nameRes: Int,
    min: Float,
    max: Float,
    unit: String,
    key: String,
) = PluginFilterParamMeta(slot, nameRes, min, max, unit, key)

internal val PLUGIN_FILTER_CATALOG: List<PluginFilterMeta> = listOf(
    PluginFilterMeta(
        id = 0,
        nameRes = R.string.filter_name_hsv,
        descRes = R.string.filter_desc_hsv,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_hue, -180f, 180f, "°", "hue"),
            p(1, R.string.filter_param_sat, 0f, 2f, "", "saturation"),
            p(2, R.string.filter_param_bright, 0f, 2f, "", "value"),
            p(3, R.string.filter_param_contrast, 0f, 2f, "", "contrast"),
        ),
    ),
    PluginFilterMeta(
        id = 1,
        nameRes = R.string.filter_name_color_balance,
        descRes = R.string.filter_desc_color_balance,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_cr, -100f, 100f, "", "cyanRed"),
            p(1, R.string.filter_param_mg, -100f, 100f, "", "magentaGreen"),
            p(2, R.string.filter_param_yb, -100f, 100f, "", "yellowBlue"),
        ),
    ),
    PluginFilterMeta(
        id = 2,
        nameRes = R.string.filter_name_gaussian_blur,
        descRes = R.string.filter_desc_gaussian_blur,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_blur_radius, 1f, 100f, "px", "radius"),
        ),
    ),
    PluginFilterMeta(
        id = 3,
        nameRes = R.string.filter_name_motion_blur,
        descRes = R.string.filter_desc_motion_blur,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_motion_angle, 0f, 360f, "°", "angle"),
            p(1, R.string.filter_param_motion_dist, 1f, 100f, "px", "distance"),
        ),
    ),
    PluginFilterMeta(
        id = 4,
        nameRes = R.string.filter_name_sharpen,
        descRes = R.string.filter_desc_sharpen,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_sharpen_amt, 0.1f, 5f, "", "strength"),
        ),
    ),
    PluginFilterMeta(
        id = 5,
        nameRes = R.string.filter_name_mosaic,
        descRes = R.string.filter_desc_mosaic,
        categoryId = "artistic",
        hasSliders = true,
        // 内核 qBound(2, int(p1), 64) —— UI 滑块上限 80 会被内核夹回 64
        params = listOf(
            p(0, R.string.filter_param_mosaic_size, 2f, 64f, "px", "blockSize"),
        ),
    ),
    PluginFilterMeta(
        id = 6,
        nameRes = R.string.filter_name_invert,
        descRes = R.string.filter_desc_invert,
        categoryId = "color",
        hasSliders = true,
        // p1 <= 0 时内核按 100% 全量反相处理
        params = listOf(
            p(0, R.string.filter_param_invert_amt, 0f, 100f, "%", "amount"),
        ),
    ),
    PluginFilterMeta(
        id = 7,
        nameRes = R.string.filter_name_lum_to_alpha,
        descRes = R.string.filter_desc_lum_to_alpha,
        categoryId = "map",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_lineart_thresh, 0f, 255f, "", "threshold"),
            // 附加槽: 0 = 黑线稿, 1 = 白线稿 (UI 开关, 不在滑块表里)
            p(1, 0, 0f, 1f, "", "invertLineColor"),
        ),
    ),
    PluginFilterMeta(
        id = 8,
        nameRes = R.string.filter_name_sobel,
        descRes = R.string.filter_desc_sobel,
        categoryId = "enhance",
        hasSliders = true,
        // 内核 qBound(0.5, p1, 10.0) —— UI 滑块上限 5 偏保守
        params = listOf(
            p(0, R.string.filter_param_sobel_strength, 0.5f, 10f, "", "strength"),
            // 附加槽: 0 白底黑线 / 1 黑底彩色边缘 / 2 透明线稿
            p(1, 0, 0f, 2f, "", "mode"),
        ),
    ),
    PluginFilterMeta(
        id = 9,
        nameRes = R.string.filter_name_emboss,
        descRes = R.string.filter_desc_emboss,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_emboss_depth, 0.5f, 10f, "", "depth"),
            p(1, R.string.filter_param_emboss_angle, 0f, 360f, "°", "angle"),
            // 附加槽: 0 = 灰度浮雕, 1 = 保留原色
            p(2, 0, 0f, 1f, "", "preserveColor"),
        ),
    ),
    PluginFilterMeta(
        id = 10,
        nameRes = R.string.filter_name_noise,
        descRes = R.string.filter_desc_noise,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_noise_amt, 1f, 100f, "%", "amount"),
        ),
    ),
    PluginFilterMeta(
        id = 11,
        nameRes = R.string.filter_name_glitch,
        descRes = R.string.filter_desc_glitch,
        categoryId = "distort",
        hasSliders = true,
        // 内核 qBound(1, int(p1), 40) —— UI 滑块上限 50 会被内核夹回 40
        params = listOf(
            p(0, R.string.filter_param_glitch_offset, 1f, 40f, "px", "offset"),
        ),
    ),
    PluginFilterMeta(
        id = 12,
        nameRes = R.string.filter_name_desaturate,
        descRes = R.string.filter_desc_desaturate,
        categoryId = "color",
        hasSliders = true,
        // p1 <= 0 时内核按 100% 全量去色处理
        params = listOf(
            p(0, R.string.filter_param_desaturate_amt, 0f, 100f, "%", "amount"),
        ),
    ),
    PluginFilterMeta(
        id = 13,
        nameRes = R.string.filter_name_curves,
        descRes = R.string.filter_desc_curves,
        categoryId = "color",
        // UI 走曲线编辑器 (LUT), 无滑块; 标量内核的三点近似仍在此登记, 供 adjust.get 回读对照
        hasSliders = false,
        requiresLut = true,
        lutBytes = PLUGIN_CURVES_LUT_BYTES,
        params = listOf(
            p(0, 0, 0f, 255f, "", "shadow"),
            p(1, 0, 0f, 255f, "", "midtone"),
            p(2, 0, 0f, 255f, "", "highlight"),
            // 0 = RGB / 1 = R / 2 = G / 3 = B
            p(3, 0, 0f, 3f, "", "channel"),
        ),
    ),
    PluginFilterMeta(
        id = 14,
        nameRes = R.string.filter_name_levels,
        descRes = R.string.filter_desc_levels,
        categoryId = "color",
        hasSliders = true,
        // 内核 gamma 只做 qMax(0.05, p3) 下限, 上限按注释 5.0 (UI 滑块 3.0)
        params = listOf(
            p(0, R.string.filter_param_level_black, 0f, 254f, "", "inBlack"),
            p(1, R.string.filter_param_level_white, 1f, 255f, "", "inWhite"),
            p(2, R.string.filter_param_level_gamma, 0.1f, 5f, "", "gamma"),
        ),
    ),
    PluginFilterMeta(
        id = 15,
        nameRes = R.string.filter_name_temp_tint,
        descRes = R.string.filter_desc_temp_tint,
        categoryId = "color",
        hasSliders = true,
        // 内核直接 int(p1)/int(p2) 不夹取, 宿主按本表夹取后再下发
        params = listOf(
            p(0, R.string.filter_param_temp, -100f, 100f, "", "temperature"),
            p(1, R.string.filter_param_tint, -100f, 100f, "", "tint"),
        ),
    ),
    PluginFilterMeta(
        id = 16,
        nameRes = R.string.filter_name_threshold,
        descRes = R.string.filter_desc_threshold,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_threshold, 1f, 255f, "", "threshold"),
        ),
    ),
    PluginFilterMeta(
        id = 17,
        nameRes = R.string.filter_name_posterize,
        descRes = R.string.filter_desc_posterize,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_posterize_levels, 2f, 32f, "levels", "levels"),
        ),
    ),
    PluginFilterMeta(
        id = 18,
        nameRes = R.string.filter_name_bloom,
        descRes = R.string.filter_desc_bloom,
        categoryId = "enhance",
        hasSliders = true,
        // 引擎顺序是 阈值/半径/强度 (旧目录按滑块序写成 强度/半径/阈值, 整条反了)
        params = listOf(
            p(0, R.string.filter_param_bloom_thresh, 0f, 255f, "", "threshold"),
            p(1, R.string.filter_param_bloom_radius, 1f, 60f, "px", "radius"),
            p(2, R.string.filter_param_bloom_intensity, 0.1f, 3f, "", "intensity"),
        ),
    ),
    PluginFilterMeta(
        id = 19,
        nameRes = R.string.filter_name_drop_shadow,
        descRes = R.string.filter_desc_drop_shadow,
        categoryId = "enhance",
        hasSliders = true,
        // 引擎顺序是 角度/距离/半径/不透明度 (旧目录按滑块序写成 半径/距离/角度, 且缺 p4)
        params = listOf(
            p(0, R.string.filter_param_shadow_angle, 0f, 360f, "°", "angle"),
            p(1, R.string.filter_param_shadow_dist, 0f, 50f, "px", "distance"),
            p(2, R.string.filter_param_shadow_radius, 1f, 40f, "px", "radius"),
            // 引擎吃 0..1 的比例, 不是百分数 (UI 显示时才 ×100)
            p(3, R.string.filter_param_shadow_opacity, 0f, 1f, "ratio", "opacity"),
        ),
    ),
    PluginFilterMeta(
        id = 20,
        nameRes = R.string.filter_name_lum_to_opacity,
        descRes = R.string.filter_desc_lum_to_opacity,
        categoryId = "map",
        hasSliders = true,
        // 唯一参数是附加槽 (UI 开关): 0 = 亮度直接映射, 1 = 反相
        params = listOf(
            p(0, 0, 0f, 1f, "", "invert"),
        ),
    ),
    PluginFilterMeta(
        id = 21,
        nameRes = R.string.filter_name_oil,
        descRes = R.string.filter_desc_oil,
        categoryId = "artistic",
        hasSliders = true,
        // 内核 qBound(1, int(p1), 5) —— UI 滑块上限 8 会被内核夹回 5
        params = listOf(
            p(0, R.string.filter_param_oil_radius, 1f, 5f, "px", "radius"),
        ),
    ),
    PluginFilterMeta(
        id = 22,
        nameRes = R.string.filter_name_radial_blur,
        descRes = R.string.filter_desc_radial_blur,
        categoryId = "blur",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_radial_blur_amt, 1f, 50f, "", "amount"),
            // 附加槽: 模糊中心 (画布宽高的 0..1 比例); <= 0 时内核按 0.5 (画布中心) 处理
            p(1, 0, 0f, 1f, "ratio", "centerX"),
            p(2, 0, 0f, 1f, "ratio", "centerY"),
        ),
    ),
    PluginFilterMeta(
        id = 23,
        nameRes = R.string.filter_name_halftone,
        descRes = R.string.filter_desc_halftone,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_halftone_size, 4f, 24f, "px", "dotSize"),
        ),
    ),
    PluginFilterMeta(
        id = 24,
        nameRes = R.string.filter_name_exposure,
        descRes = R.string.filter_desc_exposure,
        categoryId = "color",
        hasSliders = true,
        // 内核 gamma 只做 qMax(0.1, p2) 下限, 上限按注释 3.0
        params = listOf(
            p(0, R.string.filter_param_exposure, -3f, 3f, "EV", "exposure"),
            p(1, R.string.filter_param_gamma, 0.2f, 3f, "", "gamma"),
        ),
    ),
    PluginFilterMeta(
        id = 25,
        nameRes = R.string.filter_name_edge_glow,
        descRes = R.string.filter_desc_edge_glow,
        categoryId = "enhance",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_edge_glow_strength, 0.5f, 5f, "", "strength"),
            p(1, R.string.filter_param_edge_glow_radius, 1f, 30f, "px", "radius"),
            // 附加槽: 0 原色 / 1 青蓝 / 2 粉紫 / 3 炫金
            p(2, 0, 0f, 3f, "", "hueMode"),
        ),
    ),
    PluginFilterMeta(
        id = 26,
        nameRes = R.string.filter_name_defocus,
        descRes = R.string.filter_desc_defocus,
        categoryId = "blur",
        hasSliders = true,
        // 内核 qBound(1, int(p1), 30) —— UI 滑块上限 50 会被内核夹回 30
        params = listOf(
            p(0, R.string.filter_param_defocus_radius, 1f, 30f, "px", "radius"),
        ),
    ),
    PluginFilterMeta(
        id = 27,
        nameRes = R.string.filter_name_shadow_highlight,
        descRes = R.string.filter_desc_shadow_highlight,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_shadow_boost, 0f, 100f, "%", "shadowBoost"),
            p(1, R.string.filter_param_highlight_reduce, 0f, 100f, "%", "highlightReduce"),
        ),
    ),
    PluginFilterMeta(
        id = 28,
        nameRes = R.string.filter_name_vibrance,
        descRes = R.string.filter_desc_vibrance,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_vibrance, -100f, 100f, "%", "vibrance"),
        ),
    ),
    PluginFilterMeta(
        id = 29,
        nameRes = R.string.filter_name_color_to_alpha,
        descRes = R.string.filter_desc_color_to_alpha,
        categoryId = "map",
        hasSliders = true,
        // 引擎 p1 是目标色 (0xRRGGBB), 旧目录从 p2 的容差起整体错一位
        params = listOf(
            // 内核 (quint32)p1, 宿主按 0..0xFFFFFF 夹取
            p(0, 0, 0f, 16777215f, "rgb", "targetColor"),
            p(1, R.string.filter_param_color_to_alpha_tol, 0f, 100f, "%", "tolerance"),
            p(2, R.string.filter_param_color_to_alpha_smooth, 0f, 50f, "", "smoothness"),
        ),
    ),
    PluginFilterMeta(
        id = 30,
        nameRes = R.string.filter_name_gradient_map,
        descRes = R.string.filter_desc_gradient_map,
        categoryId = "map",
        // 标量内核没有 case 30 (走 default 空操作), 只有 1024 字节渐变 LUT 一条路
        hasSliders = false,
        requiresLut = true,
        lutBytes = PLUGIN_GRADIENT_MAP_LUT_BYTES,
        params = emptyList(),
    ),
    PluginFilterMeta(
        id = 31,
        nameRes = R.string.filter_name_ripple,
        descRes = R.string.filter_desc_ripple,
        categoryId = "distort",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_ripple_amp, 1f, 30f, "px", "amplitude"),
            p(1, R.string.filter_param_ripple_freq, 1f, 50f, "", "frequency"),
        ),
    ),
    PluginFilterMeta(
        id = 32,
        nameRes = R.string.filter_name_swirl,
        descRes = R.string.filter_desc_swirl,
        categoryId = "distort",
        hasSliders = true,
        // 内核 qBound(10.0, p2, 500.0) —— UI 滑块是 20..400
        params = listOf(
            p(0, R.string.filter_param_twirl_angle, -360f, 360f, "°", "angle"),
            p(1, R.string.filter_param_twirl_radius, 10f, 500f, "px", "radius"),
        ),
    ),
    PluginFilterMeta(
        id = 33,
        nameRes = R.string.filter_name_surface_blur,
        descRes = R.string.filter_desc_surface_blur,
        categoryId = "blur",
        hasSliders = true,
        // 内核 qBound(1, int(p1), 6) —— UI 滑块上限 15 会被内核夹回 6
        params = listOf(
            p(0, R.string.filter_param_surface_blur_radius, 1f, 6f, "px", "radius"),
            p(1, R.string.filter_param_surface_blur_thresh, 5f, 80f, "", "threshold"),
        ),
    ),
    PluginFilterMeta(
        id = 34,
        nameRes = R.string.filter_name_scanline,
        descRes = R.string.filter_desc_scanline,
        categoryId = "artistic",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_scanline_spacing, 2f, 12f, "px", "spacing"),
            p(1, R.string.filter_param_scanline_intensity, 0f, 100f, "%", "intensity"),
        ),
    ),
    PluginFilterMeta(
        id = 35,
        nameRes = R.string.filter_name_hsl,
        descRes = R.string.filter_desc_hsl,
        categoryId = "color",
        hasSliders = true,
        params = listOf(
            p(0, R.string.filter_param_hue, -180f, 180f, "°", "hue"),
            p(1, R.string.filter_param_sat, 0f, 2f, "", "saturation"),
            // HSL 的第三槽是亮度偏移 (内核 ql + lOffset), 与 HSV 的乘法明度不是同一语义
            p(2, 0, 0f, 2f, "", "lightness"),
            p(3, R.string.filter_param_contrast, 0f, 2f, "", "contrast"),
        ),
    ),
)
