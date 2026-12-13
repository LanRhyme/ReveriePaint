/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.ui.painting.brush

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.reverie.paint.R
import com.reverie.paint.core.BrushGroupIds
import com.reverie.paint.core.canonicalBrushGroupId

/**
 * 笔刷分组 id → 显示文案。持久化里只存 ASCII id（[BrushGroupIds]），
 * 用户自定义分组名（映射表里没有的字符串）原样显示。
 */
@StringRes
fun brushCategoryResOf(category: String): Int? = when (canonicalBrushGroupId(category)) {
    BrushGroupIds.ALL -> R.string.brush_tab_all
    BrushGroupIds.FAVORITE -> R.string.brush_tab_fav
    BrushGroupIds.RECENT -> R.string.brush_tab_recent
    BrushGroupIds.IMPORTED -> R.string.brush_cat_import
    BrushGroupIds.CUSTOM -> R.string.brush_cat_custom
    BrushGroupIds.ERASER -> R.string.brush_cat_eraser
    BrushGroupIds.MARKER -> R.string.brush_cat_marker
    BrushGroupIds.SHAPE -> R.string.brush_cat_shapes
    BrushGroupIds.PIXEL -> R.string.brush_cat_pixel
    BrushGroupIds.FX -> R.string.brush_cat_fx
    BrushGroupIds.INK -> R.string.brush_cat_inking
    BrushGroupIds.PENCIL -> R.string.brush_cat_pencil
    BrushGroupIds.WATERCOLOR -> R.string.brush_cat_watercolor
    BrushGroupIds.BLEND -> R.string.brush_cat_blender
    BrushGroupIds.BASIC -> R.string.brush_cat_basic
    BrushGroupIds.SKETCH -> R.string.brush_cat_sketch
    BrushGroupIds.PAINT -> R.string.brush_cat_paint
    BrushGroupIds.TEXTURE -> R.string.brush_cat_texture
    BrushGroupIds.STAMP -> R.string.brush_cat_stamp
    else -> null
}

@Composable
fun brushCategoryDisplayName(category: String): String {
    val res = brushCategoryResOf(category)
    return if (res != null) stringResource(res) else category
}

fun brushCategoryDisplayName(context: android.content.Context, category: String): String {
    val res = brushCategoryResOf(category)
    return if (res != null) context.getString(res) else category
}

/**
 * 笔刷搜索匹配规则: 支持不区分大小写匹配笔刷预设名、官方中文译名、笔刷分组名与国际化分组显示名。
 */
fun matchesBrushQuery(
    presetName: String,
    presetGroup: String,
    query: String,
    groupDisplayName: String = presetGroup
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    val translation = BrushPresetTranslations.getChineseTranslation(presetName)
    return presetName.contains(q, ignoreCase = true) ||
        (translation != null && translation.contains(q, ignoreCase = true)) ||
        presetGroup.contains(q, ignoreCase = true) ||
        groupDisplayName.contains(q, ignoreCase = true)
}
