// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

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

/** Keep first-match precedence for mixed names (for example, wet ink or a textured pencil). */
fun inferBrushGroup(name: String): String =
    when {
        name.startsWith("a)_Eraser", ignoreCase = true) || name.contains("Eraser", ignoreCase = true) ->
            BrushGroupIds.ERASER
        name.startsWith("e)") || name.contains("Marker", ignoreCase = true) -> BrushGroupIds.MARKER
        name.startsWith("t)") || name.contains("Shape", ignoreCase = true) ||
            (name.contains("Fill", ignoreCase = true) && !name.contains("starfield", ignoreCase = true)) ->
            BrushGroupIds.SHAPE
        name.startsWith("u)") || name.contains("Pixel", ignoreCase = true) || name.contains("pixel") ->
            BrushGroupIds.PIXEL
        name.startsWith("l)") || name.startsWith("x)") || name.contains("Adjust", ignoreCase = true) ||
            name.contains("FX", ignoreCase = true) || name.contains("Distort", ignoreCase = true) ||
            name.contains("Clone", ignoreCase = true) || name.contains("Filter", ignoreCase = true) ||
            name.contains("Move_tool") -> BrushGroupIds.FX
        name.startsWith("d)") || name.startsWith("Ink", ignoreCase = true) ||
            name.contains("_Ink", ignoreCase = true) || name.contains("Gpen", ignoreCase = true) ||
            name.contains("ballpen", ignoreCase = true) ||
            name.contains("sumi-e", ignoreCase = true) -> BrushGroupIds.INK
        name.startsWith("c)") || name.startsWith("h)") || name.contains("Pencil", ignoreCase = true) ||
            name.contains("Charcoal", ignoreCase = true) ||
            name.contains("Chalk", ignoreCase = true) || name.contains("Pastel", ignoreCase = true) ->
            BrushGroupIds.PENCIL
        name.startsWith("i)") || name.startsWith("j)") || name.contains("Wet", ignoreCase = true) ||
            name.contains("Water", ignoreCase = true) || name.contains("Sparkle_wet") ||
            name.contains("Splat_wet") -> BrushGroupIds.WATERCOLOR
        name.startsWith("k)") || name.contains("Blender", ignoreCase = true) ||
            name.contains("Smudge", ignoreCase = true) -> BrushGroupIds.BLEND
        name.startsWith("b)") || name.contains("Airbrush", ignoreCase = true) ||
            name.contains("Basic", ignoreCase = true) || name.startsWith("Layout") ||
            name.startsWith("Quick") -> BrushGroupIds.BASIC
        name.startsWith("v)_Sketching") || name.contains("Sketch", ignoreCase = true) ||
            name.contains("Curve", ignoreCase = true) -> BrushGroupIds.SKETCH
        name.startsWith("f)") || name.startsWith("g)") || name.startsWith("m)") ||
            name.contains("Bristle", ignoreCase = true) || name.contains("Oils", ignoreCase = true) ||
            name.contains("Block") || name.contains("Dry") ||
            name.contains("Thick", ignoreCase = true) ||
            name.contains("Impasto", ignoreCase = true) || name.contains("RGBA", ignoreCase = true) ->
            BrushGroupIds.PAINT
        name.startsWith("w)") || name.startsWith("y)") || name.contains("Texture", ignoreCase = true) ||
            name.contains("Textured", ignoreCase = true) ||
            name.contains("Screentone", ignoreCase = true) ||
            name.contains("Hatch", ignoreCase = true) ||
            name.contains("Tangent", ignoreCase = true) || name.contains("Grid", ignoreCase = true) ||
            name.contains("Sponge", ignoreCase = true) || name.contains("Rake", ignoreCase = true) ||
            name.contains("Brush_", ignoreCase = true) -> BrushGroupIds.TEXTURE
        name.startsWith("z)") || name.contains("Stamp", ignoreCase = true) ||
            name.contains("Spray", ignoreCase = true) || name.contains("Splat", ignoreCase = true) ||
            name.contains("particles", ignoreCase = true) ||
            name.contains("Fuzzy", ignoreCase = true) ||
            name.contains("dyna_dots", ignoreCase = true) ||
            name.contains("Experimental", ignoreCase = true) -> BrushGroupIds.STAMP
        else -> BrushGroupIds.BASIC
    }

/** Ordered Krita resource stems. Resolve the extension from the installed library on each host. */
object InitialBrush {
    const val PRIMARY = "b)_Basic-5_Size_default"
    const val SECONDARY = "b)_Basic-5_Size_Opacity"
    val candidates = listOf(PRIMARY, SECONDARY)
}
