// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.studio.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

internal data class FilterItemDef(
    val id: Int,
    val nameRes: StringResource,
    val descRes: StringResource
)

internal data class FilterCategoryDef(
    val id: String,
    val nameRes: StringResource,
    val iconRes: DrawableResource,
    val filters: List<FilterItemDef>
)

/** Android and desktop share the engine IDs, order, artwork and descriptions. */
internal val filterCategories: List<FilterCategoryDef> = listOf(
    FilterCategoryDef(
        id = "color",
        nameRes = Res.string.filter_cat_adjust_color,
        iconRes = Res.drawable.ic_image_adjust,
        filters = listOf(
            FilterItemDef(0, Res.string.filter_name_hsv, Res.string.filter_desc_hsv),
            FilterItemDef(35, Res.string.filter_name_hsl, Res.string.filter_desc_hsl),
            FilterItemDef(13, Res.string.filter_name_curves, Res.string.filter_desc_curves),
            FilterItemDef(14, Res.string.filter_name_levels, Res.string.filter_desc_levels),
            FilterItemDef(28, Res.string.filter_name_vibrance, Res.string.filter_desc_vibrance),
            FilterItemDef(1, Res.string.filter_name_color_balance, Res.string.filter_desc_color_balance),
            FilterItemDef(15, Res.string.filter_name_temp_tint, Res.string.filter_desc_temp_tint),
            FilterItemDef(27, Res.string.filter_name_shadow_highlight, Res.string.filter_desc_shadow_highlight),
            FilterItemDef(24, Res.string.filter_name_exposure, Res.string.filter_desc_exposure),
            FilterItemDef(12, Res.string.filter_name_desaturate, Res.string.filter_desc_desaturate),
            FilterItemDef(6, Res.string.filter_name_invert, Res.string.filter_desc_invert),
            FilterItemDef(16, Res.string.filter_name_threshold, Res.string.filter_desc_threshold),
        )
    ),
    FilterCategoryDef(
        id = "blur",
        nameRes = Res.string.filter_cat_blur_smooth,
        iconRes = Res.drawable.ic_smudge,
        filters = listOf(
            FilterItemDef(2, Res.string.filter_name_gaussian_blur, Res.string.filter_desc_gaussian_blur),
            FilterItemDef(3, Res.string.filter_name_motion_blur, Res.string.filter_desc_motion_blur),
            FilterItemDef(22, Res.string.filter_name_radial_blur, Res.string.filter_desc_radial_blur),
            FilterItemDef(33, Res.string.filter_name_surface_blur, Res.string.filter_desc_surface_blur),
            FilterItemDef(26, Res.string.filter_name_defocus, Res.string.filter_desc_defocus),
        )
    ),
    FilterCategoryDef(
        id = "enhance",
        nameRes = Res.string.filter_cat_enhance,
        iconRes = Res.drawable.ic_magicwand,
        filters = listOf(
            FilterItemDef(18, Res.string.filter_name_bloom, Res.string.filter_desc_bloom),
            FilterItemDef(4, Res.string.filter_name_sharpen, Res.string.filter_desc_sharpen),
            FilterItemDef(19, Res.string.filter_name_drop_shadow, Res.string.filter_desc_drop_shadow),
            FilterItemDef(25, Res.string.filter_name_edge_glow, Res.string.filter_desc_edge_glow),
            FilterItemDef(8, Res.string.filter_name_sobel, Res.string.filter_desc_sobel),
            FilterItemDef(9, Res.string.filter_name_emboss, Res.string.filter_desc_emboss),
        )
    ),
    FilterCategoryDef(
        id = "map",
        nameRes = Res.string.filter_cat_map_channels,
        iconRes = Res.drawable.ic_gradient,
        filters = listOf(
            FilterItemDef(30, Res.string.filter_name_gradient_map, Res.string.filter_desc_gradient_map),
            FilterItemDef(7, Res.string.filter_name_lum_to_alpha, Res.string.filter_desc_lum_to_alpha),
            FilterItemDef(29, Res.string.filter_name_color_to_alpha, Res.string.filter_desc_color_to_alpha),
            FilterItemDef(20, Res.string.filter_name_lum_to_opacity, Res.string.filter_desc_lum_to_opacity),
        )
    ),
    FilterCategoryDef(
        id = "artistic",
        nameRes = Res.string.filter_cat_artistic,
        iconRes = Res.drawable.ic_brush,
        filters = listOf(
            FilterItemDef(10, Res.string.filter_name_noise, Res.string.filter_desc_noise),
            FilterItemDef(21, Res.string.filter_name_oil, Res.string.filter_desc_oil),
            FilterItemDef(17, Res.string.filter_name_posterize, Res.string.filter_desc_posterize),
            FilterItemDef(5, Res.string.filter_name_mosaic, Res.string.filter_desc_mosaic),
            FilterItemDef(23, Res.string.filter_name_halftone, Res.string.filter_desc_halftone),
            FilterItemDef(34, Res.string.filter_name_scanline, Res.string.filter_desc_scanline),
        )
    ),
    FilterCategoryDef(
        id = "distort",
        nameRes = Res.string.filter_cat_distort,
        iconRes = Res.drawable.ic_crop,
        filters = listOf(
            FilterItemDef(11, Res.string.filter_name_glitch, Res.string.filter_desc_glitch),
            FilterItemDef(31, Res.string.filter_name_ripple, Res.string.filter_desc_ripple),
            FilterItemDef(32, Res.string.filter_name_swirl, Res.string.filter_desc_swirl),
        )
    ),
)

internal val filterItems = filterCategories.flatMap { it.filters }.associateBy { it.id }

internal fun supportedFilterCategories(ids: Set<Int>?): List<FilterCategoryDef> {
    if (ids == null) return filterCategories
    return filterCategories.mapNotNull { category ->
        val available = category.filters.filter { it.id in ids }
        if (available.isEmpty()) null else category.copy(filters = available)
    }
}
