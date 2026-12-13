/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

/**
 * 笔刷分组的稳定标识。
 *
 * 持久化键、引擎判定与备份合并一律使用这里的 ASCII id；显示名由 `ui/` 侧按 id 映射
 * `@StringRes` 渲染。**新增分组标识只允许 ASCII，不得再把本地化显示名当主键**
 * （旧版本这么做过，切语言/改名都会让分组键漂移）。
 */
object BrushGroupIds {
    const val ALL = "all"
    const val FAVORITE = "favorite"
    const val RECENT = "recent"
    const val IMPORTED = "imported"
    /** 新建自定义笔刷的默认分组；不是内置分类，可改名/删除。 */
    const val CUSTOM = "custom"

    const val ERASER = "eraser"
    const val MARKER = "marker"
    const val SHAPE = "shape"
    const val PIXEL = "pixel"
    const val FX = "fx"
    const val INK = "ink"
    const val PENCIL = "pencil"
    const val WATERCOLOR = "watercolor"
    const val BLEND = "blend"
    const val BASIC = "basic"
    const val SKETCH = "sketch"
    const val PAINT = "paint"
    const val TEXTURE = "texture"
    const val STAMP = "stamp"

    /** 固定在分类列表最前面的三个入口，不参与拖拽排序。 */
    val PINNED: List<String> = listOf(ALL, FAVORITE, RECENT)

    /** 由预设名推导出的内置分类（不含 pinned 入口）。 */
    val CATEGORIES: List<String> = listOf(
        BASIC, PENCIL, INK, MARKER, PAINT, WATERCOLOR, BLEND, SKETCH,
        SHAPE, FX, TEXTURE, STAMP, PIXEL, ERASER,
    )

    /** 内置分组全集（含 pinned）；这些分类禁止重命名/删除。 */
    val BUILT_IN: Set<String> = (PINNED + CATEGORIES).toSet()
}

/**
 * 旧版本把本地化显示名当主键。这张表只用于**一次性迁移与旧备份兼容**，
 * 新增持久化值一律写 [BrushGroupIds] 的 ASCII id。
 *
 * 这也是全仓唯一允许保留中文分组字面量的地方（`scripts/check_i18n.sh` 白名单）。
 */
private val LEGACY_BRUSH_GROUP_IDS: Map<String, String> = mapOf(
    "全部" to BrushGroupIds.ALL,
    "常用" to BrushGroupIds.FAVORITE,
    "最近" to BrushGroupIds.RECENT,
    "导入" to BrushGroupIds.IMPORTED,
    "自定义" to BrushGroupIds.CUSTOM,
    "橡皮擦" to BrushGroupIds.ERASER,
    "马克笔" to BrushGroupIds.MARKER,
    "形状" to BrushGroupIds.SHAPE,
    "像素画" to BrushGroupIds.PIXEL,
    "特效与滤镜" to BrushGroupIds.FX,
    "勾线" to BrushGroupIds.INK,
    "铅笔" to BrushGroupIds.PENCIL,
    "水彩" to BrushGroupIds.WATERCOLOR,
    "混合" to BrushGroupIds.BLEND,
    "基础" to BrushGroupIds.BASIC,
    "速写" to BrushGroupIds.SKETCH,
    "绘画" to BrushGroupIds.PAINT,
    "纹理与排线" to BrushGroupIds.TEXTURE,
    "印章与喷溅" to BrushGroupIds.STAMP,
    // Krita 英文资源标签（英文语言包导出的 bundle）：同样归一到稳定 id
    "All" to BrushGroupIds.ALL,
    "Favorites" to BrushGroupIds.FAVORITE,
    "Recent" to BrushGroupIds.RECENT,
    "Imported" to BrushGroupIds.IMPORTED,
    "Eraser" to BrushGroupIds.ERASER,
    "Markers" to BrushGroupIds.MARKER,
    "Marker" to BrushGroupIds.MARKER,
    "Shapes" to BrushGroupIds.SHAPE,
    "Pixel Art" to BrushGroupIds.PIXEL,
    "FX" to BrushGroupIds.FX,
    "Ink" to BrushGroupIds.INK,
    "Pencil" to BrushGroupIds.PENCIL,
    "Pencils" to BrushGroupIds.PENCIL,
    "Watercolor" to BrushGroupIds.WATERCOLOR,
    "Blend" to BrushGroupIds.BLEND,
    "Basic" to BrushGroupIds.BASIC,
    "Sketch" to BrushGroupIds.SKETCH,
    "Paint" to BrushGroupIds.PAINT,
    "Painting" to BrushGroupIds.PAINT,
    "Texture" to BrushGroupIds.TEXTURE,
    "Stamp" to BrushGroupIds.STAMP,
)

/** 历史名称（中文或 Krita 英文标签）→ 稳定 id；已是 id 或未知自定义名原样返回。 */
fun canonicalBrushGroupId(group: String): String = LEGACY_BRUSH_GROUP_IDS[group] ?: group


/**
 * bundle manifest 里的占位标签（"默认"/"Default" 等）以及 pinned 入口都不能当真实分组，
 * 导入时应回落到包名/指定分组，而不是把笔刷挂到 "all" 这种伪分类下。
 */
fun isGenericBrushGroupName(group: String): Boolean {
    val name = group.trim()
    if (name.isEmpty()) return true
    if (canonicalBrushGroupId(name) in BrushGroupIds.PINNED) return true
    return name in GENERIC_BRUSH_GROUP_NAMES
}

private val GENERIC_BRUSH_GROUP_NAMES = setOf("默认", "Default", "default", "未分类", "Uncategorized")
